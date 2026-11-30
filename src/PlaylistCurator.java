import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** Transparent content-based curation using room ratings and Spotify catalog retrieval. */
public class PlaylistCurator {
    static final int MIN_TRACKS = 10;
    static final int MAX_TRACKS = 50;
    record Preference(String name, double score, int songs) {}
    static class Pick {
        Session.Song song;
        boolean discovery;
        String reason, matchedGenre;
        double relevance;
        Pick(Session.Song song, boolean discovery, String reason, String matchedGenre, double relevance) {
            this.song = song; this.discovery = discovery; this.reason = reason;
            this.matchedGenre = matchedGenre; this.relevance = relevance;
        }
    }
    static class Plan {
        String fingerprint, warning = "";
        List<Pick> pool = new ArrayList<>();
        List<Preference> artists = new ArrayList<>(), genres = new ArrayList<>();
    }
    private final SpotifySearch spotify;
    PlaylistCurator(SpotifySearch spotify) { this.spotify = spotify; }

    static String fingerprint(Session session) {
        try {
            byte[] bytes = ("curator-v2:" + new Gson().toJson(session.songs)).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    static double confidence(Session.Song song) {
        // Two neutral prior votes stop a single enthusiastic vote dominating the room.
        return (song.ratings.values().stream().mapToInt(Integer::intValue).sum() + 6.0) / (song.ratings.size() + 2);
    }
    static List<Preference> preferences(Session session, boolean byArtist) {
        Map<String, List<Double>> scores = new LinkedHashMap<>();
        Map<String, String> names = new HashMap<>();
        for (Session.Song song : session.songs) {
            List<String> labels = byArtist ? MusicIdentity.artists(song.artist) : List.of(song.genre);
            for (String name : labels) {
                if (name.equals("unclassified")) continue;
                String key = MusicIdentity.normalized(name);
                names.putIfAbsent(key, name);
                scores.computeIfAbsent(key, k -> new ArrayList<>()).add(confidence(song));
            }
        }
        return scores.entrySet().stream().map(e -> new Preference(names.get(e.getKey()),
                        e.getValue().stream().mapToDouble(Double::doubleValue).average().orElse(3), e.getValue().size()))
                .filter(p -> p.score() > 3.0)
                .sorted(Comparator.comparingDouble(Preference::score).reversed()
                        .thenComparing(Comparator.comparingInt(Preference::songs).reversed()).thenComparing(Preference::name))
                .toList();
    }
    Plan build(Session session) {
        Session.require(session.votingStarted && session.remainingVotes() == 0, "Everyone must finish voting first.");
        String fingerprint = fingerprint(session);
        if (session.curatedPlan != null && fingerprint.equals(session.curatedPlan.fingerprint)) return session.curatedPlan;
        Plan plan = new Plan(); plan.fingerprint = fingerprint;
        plan.artists = preferences(session, true); plan.genres = preferences(session, false);
        for (Session.Song song : session.songs) if (song.average() >= 3)
            plan.pool.add(new Pick(song, false, "Group pick · " + String.format(Locale.ROOT, "%.2f/5", song.average()), song.genre, confidence(song) / 5));
        if (!spotify.configured()) { plan.warning = "Spotify is not connected. Only rated submissions are available."; return plan; }
        if (plan.artists.isEmpty()) { plan.warning = "No artist received a positive group rating. Add more positively rated submissions to guide discovery."; return plan; }
        Map<String, Pick> candidates = new LinkedHashMap<>();
        Set<String> blockedArtists = new HashSet<>();
        for (Session.Song song : session.songs) if (song.average() < 3)
            for (String artist : MusicIdentity.artists(song.artist))
                if (plan.artists.stream().noneMatch(p -> MusicIdentity.normalized(p.name()).equals(MusicIdentity.normalized(artist))))
                    blockedArtists.add(MusicIdentity.normalized(artist));
        try {
            // Bounded catalog budget: six artist queries and three genre queries, ten tracks each.
            for (Preference artist : plan.artists.stream().limit(6).toList()) {
                SpotifySearch.Page page = spotify.search("artist:\"" + MusicIdentity.query(artist.name()) + "\"", 0);
                for (int rank = 0; rank < page.tracks().size(); rank++) {
                    SpotifySearch.Track track = page.tracks().get(rank);
                    if (!MusicIdentity.artistOverlap(track.artist(), artist.name())) continue;
                    addCandidate(session, plan, candidates, blockedArtists, track, artist, null, rank);
                }
            }
            for (Preference genre : plan.genres.stream().limit(3).toList()) {
                String term = switch (genre.name()) { case "desi hip-hop" -> "desi hip hop"; default -> genre.name(); };
                SpotifySearch.Page page = spotify.search("genre:\"" + MusicIdentity.query(term) + "\"", 0);
                for (int rank = 0; rank < page.tracks().size(); rank++)
                    addCandidate(session, plan, candidates, blockedArtists, page.tracks().get(rank), null, genre, rank);
            }
        } catch (IOException e) {
            plan.warning = "Discovery stopped before all catalog searches completed. " + e.getMessage();
        }
        plan.pool.addAll(candidates.values());
        if (candidates.isEmpty() && plan.warning.isEmpty()) plan.warning = "No additional matching songs were returned. This list contains rated submissions only.";
        return plan;
    }
    static boolean safe(Plan plan) {
        if (plan.pool == null || plan.pool.size() > 300 || plan.artists == null || plan.genres == null || plan.warning == null) return false;
        for (Pick pick : plan.pool) {
            if (pick == null || pick.song == null || pick.reason == null || !Double.isFinite(pick.relevance)) return false;
            Session.Song song = pick.song;
            if (song.title == null || song.artist == null || song.genre == null || song.ratings == null) return false;
            if (song.spotifyId != null && (!song.spotifyId.matches("[A-Za-z0-9]{22}")
                    || !("https://open.spotify.com/track/" + song.spotifyId).equals(song.spotifyUrl))) return false;
            if (song.spotifyId == null && song.spotifyUrl != null) return false;
            if (song.imageUrl != null && !song.imageUrl.matches("https://i\\.scdn\\.co/image/[A-Za-z0-9]+")) return false;
        }
        return true;
    }
    private void addCandidate(Session session, Plan plan, Map<String, Pick> found, Set<String> blocked,
                              SpotifySearch.Track track, Preference artist, Preference genre, int rank) {
        if (session.songs.stream().anyMatch(s -> track.id().equals(s.spotifyId)
                || MusicIdentity.sameTitle(s.title, track.title()) && MusicIdentity.artistOverlap(s.artist, track.artist()))) return;
        if (MusicIdentity.artists(track.artist()).stream().anyMatch(a -> blocked.contains(MusicIdentity.normalized(a)))) return;
        // Avoid using alternate covers, karaoke, or transformed versions as discovery filler.
        String version = track.title().toLowerCase(Locale.ROOT);
        if (version.matches(".*\\b(karaoke|tribute|sped up|slowed|reverb|instrumental|cover version)\\b.*")) return;
        Session.Song song = new Session.Song();
        song.title = track.title(); song.artist = track.artist(); song.album = track.album();
        song.spotifyId = track.id(); song.spotifyUrl = track.url(); song.imageUrl = track.imageUrl();
        song.genre = "unclassified"; song.genreSource = "unclassified";
        // Search affinity is evidence for selection, never a claimed recording genre or a fake vote.
        double artistFit = plan.artists.stream().filter(p -> MusicIdentity.artistOverlap(p.name(), track.artist()))
                .mapToDouble(p -> p.score() / 5).max().orElse(0);
        double genreFit = genre == null ? 0 : genre.score() / 5;
        double relevance = .65 * artistFit + .30 * genreFit + .05 / (1 + rank);
        String reason = artist != null ? "More from " + artist.name() + ", rated highly by your group"
                : "Discovered through " + genre.name() + ", one of your group’s top genres";
        Pick pick = new Pick(song, true, reason, genre == null ? null : genre.name(), relevance);
        String key = MusicIdentity.normalized(MusicIdentity.title(song.title)) + "|" + MusicIdentity.normalized(track.primaryArtist());
        Pick previous = found.get(key);
        if (previous == null) found.put(key, pick);
        else {
            if (genre != null) { previous.matchedGenre = genre.name(); previous.relevance = Math.max(previous.relevance, .65 * artistFit + .30 * genreFit + .05 / (1 + rank)); }
            if (artist != null && !previous.reason.startsWith("More from")) { previous.reason = reason; previous.relevance = Math.max(previous.relevance, relevance); }
        }
    }
    static List<Pick> select(Session session, Plan plan, int size) {
        Session.require(size >= MIN_TRACKS && size <= MAX_TRACKS,
                "Choose a playlist length from " + MIN_TRACKS + " to " + MAX_TRACKS + ".");
        List<Pick> selected = new ArrayList<>();
        Set<String> represented = new HashSet<>();
        int favoriteSlots = Math.max(1, (int) Math.ceil(size * .30));
        for (Pick pick : plan.pool.stream().filter(p -> !p.discovery).sorted(
                Comparator.comparingDouble((Pick p) -> confidence(p.song)).reversed().thenComparing(p -> p.song.title)).toList()) {
            if (selected.size() >= favoriteSlots) break;
            if (represented.add(pick.song.owner)) selected.add(pick);
        }
        Map<String, Integer> artistCounts = new HashMap<>(), albumCounts = new HashMap<>();
        for (Pick pick : selected) count(pick, artistCounts, albumCounts);
        int perArtist = Math.max(2, (int) Math.ceil(size * .20));
        while (selected.size() < size) {
            Pick best = null; double bestScore = -Double.MAX_VALUE;
            for (Pick candidate : plan.pool) {
                if (selected.contains(candidate) || !candidate.discovery) continue;
                String artist = primary(candidate), album = albumKey(candidate);
                if (artistCounts.getOrDefault(artist, 0) >= perArtist || albumCounts.getOrDefault(album, 0) >= 2) continue;
                double value = candidate.relevance - .18 * artistCounts.getOrDefault(artist, 0)
                        - .08 * albumCounts.getOrDefault(album, 0);
                if (!selected.isEmpty() && primary(selected.get(selected.size() - 1)).equals(artist)) value -= .25;
                if (value > bestScore || value == bestScore && (best == null || candidate.song.label().compareTo(best.song.label()) < 0)) {
                    best = candidate; bestScore = value;
                }
            }
            if (best == null) break;
            selected.add(best); count(best, artistCounts, albumCounts);
        }
        return selected;
    }
    private static String primary(Pick p) { return MusicIdentity.normalized(MusicIdentity.artists(p.song.artist).stream().findFirst().orElse(p.song.artist)); }
    private static String albumKey(Pick p) { return primary(p) + ":" + (p.song.album == null || p.song.album.isBlank() ? p.song.spotifyId : MusicIdentity.normalized(p.song.album)); }
    private static void count(Pick p, Map<String, Integer> artists, Map<String, Integer> albums) {
        artists.merge(primary(p), 1, Integer::sum); albums.merge(albumKey(p), 1, Integer::sum);
    }
}
