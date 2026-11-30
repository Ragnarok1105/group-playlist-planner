import java.util.*;

/** One event and its submissions. Participant names are unique ignoring case. */
public class Session {
    String id = UUID.randomUUID().toString();
    String event;
    int submissionLimit;
    List<String> participants = new ArrayList<>();
    List<Song> songs = new ArrayList<>();
    boolean votingStarted;
    PlaylistCurator.Plan curatedPlan;

    static class Song {
        String title, artist, genre, owner;
        String spotifyId, spotifyUrl, imageUrl, album, genreSource;
        Map<String, Integer> ratings = new LinkedHashMap<>();
        double average() {
            return ratings.values().stream().mapToInt(Integer::intValue).average().orElse(0);
        }
        String label() { return title + " - " + artist; }
    }

    Session(String event, int limit) {
        this.event = text(event);
        require(limit >= 1 && limit <= 10, "Choose a submission limit from 1 to 10.");
        submissionLimit = limit;
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
    static String text(String value) {
        require(value != null && !value.isBlank(), "Text cannot be empty.");
        String clean = value.strip();
        require(clean.length() <= 120 && clean.chars().noneMatch(Character::isISOControl),
                "Use at most 120 characters and no control characters.");
        return clean;
    }
    static String key(String value) { return text(value).toLowerCase(Locale.ROOT); }

    void addParticipant(String name) {
        require(!votingStarted, "Participants are locked once voting starts.");
        name = text(name);
        require(participants.size() < 20, "This version supports up to 20 people.");
        for (String existing : participants)
            require(!key(existing).equals(key(name)), "That name is already registered.");
        participants.add(name);
    }

    void addSong(String owner, String title, String artist, String genre) {
        require(!votingStarted, "Submissions are locked once voting starts.");
        require(participants.contains(owner), "Choose a registered participant.");
        require(songs.stream().filter(s -> s.owner.equals(owner)).count() < submissionLimit,
                "This participant has reached the submission limit.");
        Song song = new Song();
        song.owner = owner;
        song.title = text(title);
        song.artist = text(artist);
        song.genre = key(genre);
        for (Song existing : songs)
            require(!(key(existing.title).equals(key(song.title))
                    && key(existing.artist).equals(key(song.artist))),
                    "That song and artist are already in the session.");
        songs.add(song);
    }

    void startVoting() {
        require(participants.size() >= 2, "Register at least two participants.");
        for (String person : participants)
            require(songs.stream().anyMatch(s -> s.owner.equals(person)),
                    person + " needs to submit at least one song.");
        votingStarted = true;
    }

    void rate(String voter, int index, int rating) {
        require(votingStarted, "Start voting first.");
        require(participants.contains(voter), "Unknown participant.");
        require(index >= 0 && index < songs.size(), "Unknown song.");
        require(rating >= 1 && rating <= 5, "Ratings must be from 1 to 5.");
        Song song = songs.get(index);
        require(!song.owner.equals(voter), "You cannot rate your own song.");
        require(!song.ratings.containsKey(voter), "You already rated this song.");
        song.ratings.put(voter, rating);
    }

    int remainingVotes() {
        return songs.stream().mapToInt(s -> participants.size() - 1 - s.ratings.size()).sum();
    }

    static Comparator<Song> ranking() {
        return Comparator.comparingDouble(Song::average).reversed()
                .thenComparing(s -> key(s.title)).thenComparing(s -> key(s.artist));
    }

    List<Song> playlist(int size) {
        require(votingStarted && remainingVotes() == 0, "Everyone must finish voting first.");
        require(size >= 1 && size <= songs.size(), "Choose a size from 1 to " + songs.size() + ".");
        List<Song> ranked = new ArrayList<>(songs);
        ranked.sort(ranking());
        List<Song> selected = new ArrayList<>();
        // One top-rated song per person when the playlist has enough slots.
        if (size >= participants.size()) {
            Set<String> represented = new HashSet<>();
            for (Song song : ranked)
                if (represented.add(song.owner)) selected.add(song);
        }
        for (Song song : ranked) {
            if (selected.size() == size) break;
            if (!selected.contains(song)) selected.add(song);
        }
        selected.sort(ranking());
        return selected;
    }

    Map<String, Double> genreScores() {
        Map<String, DoubleSummaryStatistics> totals = new TreeMap<>();
        for (Song song : songs)
            if (!song.genre.equals("unclassified"))
            totals.computeIfAbsent(song.genre, g -> new DoubleSummaryStatistics()).accept(song.average());
        Map<String, Double> result = new LinkedHashMap<>();
        totals.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, DoubleSummaryStatistics>>comparingDouble(
                        e -> e.getValue().getAverage()).reversed().thenComparing(Map.Entry::getKey))
                .forEach(e -> result.put(e.getKey(), e.getValue().getAverage()));
        return result;
    }

    /** Validate loaded JSON instead of trusting its fields or stored scores. */
    void validate() {
        if (curatedPlan != null && !PlaylistCurator.safe(curatedPlan)) curatedPlan = null;
        require(id != null && id.matches("[a-f0-9-]{36}"), "Invalid session ID.");
        Session checked = new Session(event, submissionLimit);
        require(participants != null && songs != null, "Missing session data.");
        for (String p : participants) checked.addParticipant(p);
        for (Song s : songs) {
            require(s != null && s.ratings != null, "Invalid song data.");
            checked.addSong(s.owner, s.title, s.artist, s.genre);
            if (s.spotifyId != null) {
                require(s.spotifyId.matches("[A-Za-z0-9]{22}"), "Invalid Spotify track ID.");
                require(("https://open.spotify.com/track/" + s.spotifyId).equals(s.spotifyUrl),
                        "Invalid Spotify track link.");
            } else require(s.spotifyUrl == null, "Missing Spotify track ID.");
            require(s.imageUrl == null || s.imageUrl.matches("https://i\\.scdn\\.co/image/[A-Za-z0-9]+"),
                    "Invalid album artwork URL.");
        }
        if (votingStarted) checked.startVoting();
        for (int i = 0; i < songs.size(); i++)
            for (var entry : songs.get(i).ratings.entrySet()) {
                require(entry.getValue() != null, "Missing rating.");
                checked.rate(entry.getKey(), i, entry.getValue());
            }
    }
}
