import java.util.*;

/** One event and its submissions. Participant names are unique ignoring case. */
public class Session {
    String id = UUID.randomUUID().toString();
    String event;
    int submissionLimit;
    List<String> participants = new ArrayList<>();
    List<Song> songs = new ArrayList<>();

    static class Song {
        String title, artist, genre, owner;
        String spotifyId, spotifyUrl, imageUrl, album, genreSource;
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
        name = text(name);
        require(participants.size() < 20, "This version supports up to 20 people.");
        for (String existing : participants)
            require(!key(existing).equals(key(name)), "That name is already registered.");
        participants.add(name);
    }

    void addSong(String owner, String title, String artist, String genre) {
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

    /** Validate loaded JSON instead of trusting its fields or stored scores. */
    void validate() {
        require(id != null && id.matches("[a-f0-9-]{36}"), "Invalid session ID.");
        Session checked = new Session(event, submissionLimit);
        require(participants != null && songs != null, "Missing session data.");
        for (String p : participants) checked.addParticipant(p);
        for (Song s : songs) {
            require(s != null, "Invalid song data.");
            checked.addSong(s.owner, s.title, s.artist, s.genre);
            if (s.spotifyId != null) {
                require(s.spotifyId.matches("[A-Za-z0-9]{22}"), "Invalid Spotify track ID.");
                require(("https://open.spotify.com/track/" + s.spotifyId).equals(s.spotifyUrl),
                        "Invalid Spotify track link.");
            } else require(s.spotifyUrl == null, "Missing Spotify track ID.");
            require(s.imageUrl == null || s.imageUrl.matches("https://i\\.scdn\\.co/image/[A-Za-z0-9]+"),
                    "Invalid album artwork URL.");
        }
    }
}
