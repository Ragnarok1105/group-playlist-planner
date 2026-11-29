import com.google.gson.*;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.*;
import java.util.*;

/** Best-effort metadata lookup; absent or ambiguous data never becomes an invented genre. */
public class GenreLookup {
    record Match(String genre, String source, String detail, String sourceUrl) {
        Match(String genre, String source, String detail) { this(genre, source, detail, null); }
    }
    private record Cached(Match match, Instant until) {}
    private final SpotifySearch spotify;
    private final URI musicBrainz;
    private final URI itunes;
    private final RegionalArtistLookup regional;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final Map<String, Cached> cache = new LinkedHashMap<>();
    private long nextRequestNanos;
    private long nextCatalogNanos;
    private Instant retryAfter = Instant.MIN;
    private Instant catalogRetryAfter = Instant.MIN;
    private static final Match UNKNOWN = new Match("unclassified", "unclassified", "No reliable genre found");

    GenreLookup(SpotifySearch spotify) {
        this(spotify, URI.create("https://musicbrainz.org/ws/2/"), URI.create("https://itunes.apple.com/search"),
                URI.create("https://en.wikipedia.org/api/rest_v1/page/summary/"));
    }
    GenreLookup(SpotifySearch spotify, URI musicBrainz) { this(spotify, musicBrainz, null); }
    GenreLookup(SpotifySearch spotify, URI musicBrainz, URI itunes) {
        this(spotify, musicBrainz, itunes, null);
    }
    GenreLookup(SpotifySearch spotify, URI musicBrainz, URI itunes, URI artistSummary) {
        this.spotify = spotify; this.musicBrainz = musicBrainz; this.itunes = itunes;
        regional = new RegionalArtistLookup(artistSummary);
    }

    synchronized Match resolve(SpotifySearch.Track track) {
        Cached previous = cache.get(track.id());
        if (previous != null && Instant.now().isBefore(previous.until())) return previous.match();
        Match match = UNKNOWN;
        // Artist tags are an estimate of a track's style, so their origin stays visible.
        for (String id : track.artistIds().stream().limit(2).toList()) {
            String genre = choose(spotify.artistGenres(id));
            if (genre != null) { match = new Match(genre, "spotify-artist", "Based on Spotify artist genres"); break; }
        }
        if (match == UNKNOWN && Instant.now().isAfter(retryAfter)) {
            try { match = recordingGenre(track); }
            catch (IOException | RuntimeException e) { match = UNKNOWN; }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); match = UNKNOWN; }
        }
        if (match == UNKNOWN && itunes != null && Instant.now().isAfter(catalogRetryAfter)) {
            try { match = catalogGenre(track); }
            catch (IOException | RuntimeException e) { match = UNKNOWN; }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); match = UNKNOWN; }
        }
        if (match == UNKNOWN && Instant.now().isAfter(retryAfter)) {
            try { match = artistGenre(track); }
            catch (IOException | RuntimeException e) { match = UNKNOWN; }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        if (Set.of("unclassified", "pop", "hip-hop", "indian", "world", "soundtrack").contains(match.genre())) {
            for (String artist : MusicIdentity.artists(track.artist()).stream().limit(2).toList()) {
                Match estimate = regional.resolve(artist);
                if (estimate != null) { match = estimate; break; }
            }
        }
        cache.put(track.id(), new Cached(match, Instant.now().plusSeconds(match == UNKNOWN ? 300 : 86400)));
        while (cache.size() > 500) cache.remove(cache.keySet().iterator().next());
        return match;
    }
    private Match catalogGenre(SpotifySearch.Track track) throws IOException, InterruptedException {
        // Indian storefront first: regional releases and film credits are better represented here.
        for (String country : List.of("IN", "US")) {
            Match match = catalogRequest(track, country);
            if (match != UNKNOWN) return match;
            if (Instant.now().isBefore(catalogRetryAfter)) break;
        }
        return UNKNOWN;
    }
    private Match catalogRequest(SpotifySearch.Track track, String country) throws IOException, InterruptedException {
        long delay = nextCatalogNanos - System.nanoTime();
        if (delay > 0) Thread.sleep(Duration.ofNanos(delay));
        // Apple's public search service is limited to approximately twenty calls per minute.
        nextCatalogNanos = System.nanoTime() + 3_100_000_000L;
        URI uri = URI.create(itunes + "?entity=song&limit=25&country=" + country + "&term="
                + URLEncoder.encode(MusicIdentity.title(track.title()) + " " + track.primaryArtist(), StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5))
                .header("User-Agent", "GroupPlaylistPlanner/1.1 (https://github.com/Ragnarok1105/group-playlist-planner)")
                .GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 429 || response.statusCode() == 503) {
            long seconds = 60;
            try { seconds = Long.parseLong(response.headers().firstValue("Retry-After").orElse("60")); }
            catch (NumberFormatException ignored) {}
            catalogRetryAfter = Instant.now().plusSeconds(Math.max(1, Math.min(86400, seconds))); return UNKNOWN;
        }
        if (response.statusCode() != 200) return UNKNOWN;
        return catalogMatch(JsonParser.parseString(response.body()).getAsJsonObject(), track);
    }
    static Match catalogMatch(JsonObject data, SpotifySearch.Track track) {
        if (!data.has("results") || !data.get("results").isJsonArray()) return UNKNOWN;
        for (JsonElement element : data.getAsJsonArray("results")) {
            if (!element.isJsonObject()) continue;
            JsonObject song = element.getAsJsonObject();
            if (!str(song, "kind").equals("song") || !MusicIdentity.recording(str(song, "trackName"),
                    str(song, "artistName"), song.has("trackTimeMillis") ? song.get("trackTimeMillis").getAsLong() : 0, track)) continue;
            String genre = choose(List.of(str(song, "primaryGenreName")));
            if (genre == null) continue;
            String url = str(song, "trackViewUrl");
            try {
                URI link = URI.create(url);
                if (!"https".equals(link.getScheme()) || link.getHost() == null
                        || !Set.of("music.apple.com", "itunes.apple.com").contains(link.getHost())) url = null;
            } catch (IllegalArgumentException e) { url = null; }
            return new Match(genre, "itunes-catalog", "Genre from a matching iTunes catalog entry", url);
        }
        return UNKNOWN;
    }
    private final Map<String, Match> artistFallbackCache = new LinkedHashMap<>();
    private Match artistGenre(SpotifySearch.Track track) throws IOException, InterruptedException {
        String key = MusicIdentity.normalized(track.primaryArtist());
        if (artistFallbackCache.containsKey(key)) return artistFallbackCache.get(key);
        JsonObject search = fetch("artist/?query=" + URLEncoder.encode("artist:\"" + quote(track.primaryArtist()) + "\"", StandardCharsets.UTF_8) + "&limit=3&fmt=json");
        if (search == null || !search.has("artists")) return UNKNOWN;
        for (JsonElement item : search.getAsJsonArray("artists")) {
            JsonObject artist = item.getAsJsonObject();
            if (!same(str(artist, "name"), track.primaryArtist()) || !str(artist, "id").matches("[a-f0-9-]{36}")) continue;
            JsonObject data = fetch("artist/" + str(artist, "id") + "?inc=genres&fmt=json");
            String genre = data == null ? null : choose(genres(data));
            if (genre != null) {
                Match match = new Match(genre, "musicbrainz-artist", "Estimated from the matching artist on MusicBrainz",
                        "https://musicbrainz.org/artist/" + str(artist, "id"));
                artistFallbackCache.put(key, match);
                while (artistFallbackCache.size() > 200) artistFallbackCache.remove(artistFallbackCache.keySet().iterator().next());
                return match;
            }
        }
        return UNKNOWN;
    }
    private Match recordingGenre(SpotifySearch.Track track) throws IOException, InterruptedException {
        if (track.isrc() != null && track.isrc().matches("[A-Za-z]{2}[A-Za-z0-9]{3}[0-9]{7}")) {
            JsonObject data = fetch("isrc/" + track.isrc() + "?inc=genres+artist-credits&fmt=json");
            if (data != null && data.has("recordings")) {
                List<String> genres = new ArrayList<>();
                for (JsonElement recording : data.getAsJsonArray("recordings"))
                    genres.addAll(genres(recording.getAsJsonObject()));
                String genre = choose(genres);
                if (genre != null) return new Match(genre, "musicbrainz-recording", "Recording matched by ISRC on MusicBrainz");
            }
        }
        String query = "recording:\"" + quote(track.title()) + "\" AND artist:\"" + quote(track.primaryArtist()) + "\"";
        JsonObject search = fetch("recording/?query=" + URLEncoder.encode(query, StandardCharsets.UTF_8) + "&limit=5&fmt=json");
        if (search == null || !search.has("recordings")) return UNKNOWN;
        for (JsonElement element : search.getAsJsonArray("recordings")) {
            JsonObject recording = element.getAsJsonObject();
            if (!MusicIdentity.sameTitle(str(recording, "title"), track.title()) || !artistMatches(recording, track.artist())) continue;
            String id = str(recording, "id");
            if (!id.matches("[a-f0-9-]{36}")) continue;
            JsonObject data = fetch("recording/" + id + "?inc=genres&fmt=json");
            String genre = data == null ? null : choose(genres(data));
            if (genre != null) return new Match(genre, "musicbrainz-recording", "Matching song and artist on MusicBrainz");
            // One exact recording lookup keeps the latency and request count bounded.
            break;
        }
        return UNKNOWN;
    }
    private JsonObject fetch(String relative) throws IOException, InterruptedException {
        if (Instant.now().isBefore(retryAfter)) return null;
        long delay = nextRequestNanos - System.nanoTime();
        if (delay > 0) Thread.sleep(Duration.ofNanos(delay));
        nextRequestNanos = System.nanoTime() + 1_100_000_000L;
        HttpRequest request = HttpRequest.newBuilder(musicBrainz.resolve(relative)).timeout(Duration.ofSeconds(4))
                .header("User-Agent", "GroupPlaylistPlanner/1.1 (https://github.com/Ragnarok1105/group-playlist-planner)")
                .header("Accept", "application/json").GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 429 || response.statusCode() == 503) {
            long seconds = 60;
            try { seconds = Long.parseLong(response.headers().firstValue("Retry-After").orElse("60")); }
            catch (NumberFormatException ignored) {}
            retryAfter = Instant.now().plusSeconds(Math.max(1, Math.min(86400, seconds))); return null;
        }
        if (response.statusCode() != 200) return null;
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }
    private static List<String> genres(JsonObject data) {
        List<String> result = new ArrayList<>();
        if (data.has("genres") && data.get("genres").isJsonArray()) {
            List<JsonObject> ordered = new ArrayList<>();
            for (JsonElement element : data.getAsJsonArray("genres")) if (element.isJsonObject()) ordered.add(element.getAsJsonObject());
            ordered.sort(Comparator.<JsonObject>comparingInt(g -> g.has("count") ? g.get("count").getAsInt() : 0).reversed()
                    .thenComparing(g -> str(g, "name")));
            for (JsonObject genre : ordered) {
                if (genre.has("count") && genre.get("count").getAsInt() <= 0) continue;
                result.add(str(genre, "name"));
            }
        }
        return result;
    }
    static String choose(List<String> genres) {
        for (String genre : genres) {
            if (genre == null || genre.isBlank() || genre.length() > 80 || genre.chars().anyMatch(Character::isISOControl)) continue;
            String value = genre.strip().toLowerCase(Locale.ROOT);
            if (Set.of("unknown", "other", "unclassified", "music").contains(value)) continue;
            return category(value);
        }
        return null;
    }
    static String category(String value) {
        if (value.contains("punjabi") || value.contains("panjabi") || value.contains("bhangra")) return "punjabi";
        if (value.contains("bollywood") || value.contains("filmi")) return "bollywood";
        if (value.contains("desi hip") || value.contains("indian hip") || value.contains("hindi rap")) return "desi hip-hop";
        if (value.contains("indian pop") || value.contains("hindi pop") || value.contains("indipop")) return "indian pop";
        if (value.contains("tamil")) return "tamil";
        if (value.contains("telugu")) return "telugu";
        if (value.contains("sufi") || value.contains("qawwali")) return "sufi";
        if (value.contains("hip hop") || value.contains("hip-hop") || value.contains("rap") || value.contains("drill") || value.contains("trap")) return "hip-hop";
        if (value.contains("r&b") || value.contains("rnb") || value.contains("rhythm and blues") || value.contains("soul")) return "r&b";
        if (value.contains("metal")) return "metal";
        if (value.contains("latin") || value.contains("reggaeton")) return "latin";
        if (value.contains("reggae") || value.contains("dancehall")) return "reggae";
        if (value.contains("rock") || value.contains("punk") || value.contains("grunge") || value.contains("shoegaze")) return "rock";
        if (value.contains("electro") || value.contains("synth") || value.contains("house") || value.contains("techno")
                || value.contains("dance") || value.contains("trance") || value.contains("tronica") || value.contains("ambient")
                || value.contains("dubstep") || value.contains("drum and bass") || value.equals("edm")) return "electronic";
        if (value.contains("jazz")) return "jazz";
        if (value.contains("classical") || value.contains("orchestral")) return "classical";
        if (value.contains("country")) return "country";
        if (value.contains("folk")) return "folk";
        if (value.contains("pop")) return "pop";
        if (value.contains("indie")) return "indie";
        return value;
    }
    private static boolean artistMatches(JsonObject recording, String artist) {
        if (!recording.has("artist-credit")) return false;
        for (JsonElement element : recording.getAsJsonArray("artist-credit")) {
            if (!element.isJsonObject()) continue;
            JsonObject credit = element.getAsJsonObject();
            if (MusicIdentity.artistOverlap(str(credit, "name"), artist)) return true;
            if (credit.has("artist") && MusicIdentity.artistOverlap(str(credit.getAsJsonObject("artist"), "name"), artist)) return true;
        }
        return false;
    }
    private static boolean same(String a, String b) { return normalized(a).equals(normalized(b)); }
    private static String normalized(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }
    private static String str(JsonObject object, String field) {
        return object.has(field) && object.get(field).isJsonPrimitive() ? object.get(field).getAsString() : "";
    }
    private static String quote(String s) { return s.replace("\\", "\\\\").replace("\"", "\\\""); }
}
