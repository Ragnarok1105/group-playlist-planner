import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public class SessionStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path directory;
    SessionStore(Path directory) { this.directory = directory; }

    Path save(Session session) throws IOException {
        session.validate();
        Files.createDirectories(directory);
        Path target = directory.resolve(session.id + ".json");
        Path temporary = Files.createTempFile(directory, "session-", ".tmp");
        try {
            Files.writeString(temporary, GSON.toJson(session), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temporary); }
        return target;
    }

    List<Path> files() throws IOException {
        Files.createDirectories(directory);
        try (var paths = Files.list(directory)) {
            return paths.filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted().toList();
        }
    }

    Session load(Path file) throws IOException {
        try {
            Session session = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Session.class);
            Session.require(session != null, "Empty session file.");
            session.validate();
            return session;
        } catch (RuntimeException e) {
            throw new IOException("Cannot load session: " + e.getMessage(), e);
        }
    }

    static Path export(Session session, int size, Path directory) throws IOException {
        List<Session.Song> songs = session.playlist(size);
        Files.createDirectories(directory);
        StringBuilder output = new StringBuilder(session.event + "\nGroup Playlist Planner\n\n");
        int number = 1;
        for (Session.Song song : songs) {
            output.append(String.format(Locale.ROOT, "%d. %s | %s | %.2f/5%n",
                    number++, song.label(), song.genre, song.average()));
            if (song.spotifyUrl != null) output.append("   ").append(song.spotifyUrl).append('\n');
        }
        output.append("\nGenre scores (all submitted songs):\n");
        session.genreScores().forEach((genre, score) -> output.append(
                String.format(Locale.ROOT, "%s: %.2f/5%n", genre, score)));
        Path file = directory.resolve(session.id + "-" + size + "-tracks.txt");
        Files.writeString(file, output, StandardCharsets.UTF_8);
        return file;
    }
    static Path exportCurated(Session session, int size, Path directory) throws IOException {
        List<PlaylistCurator.Pick> picks = PlaylistCurator.select(session, session.curatedPlan, size);
        Session.require(picks.size() >= PlaylistCurator.MIN_TRACKS,
                "A curated export needs at least " + PlaylistCurator.MIN_TRACKS + " eligible tracks.");
        Files.createDirectories(directory);
        StringBuilder output = new StringBuilder(session.event + "\nGroup Playlist Planner - curated track list\n\n");
        int number = 1;
        for (PlaylistCurator.Pick pick : picks) {
            output.append(number++).append(". ").append(pick.song.label()).append('\n');
            output.append("   ").append(pick.discovery ? "Discovery" : "Rated submission").append(" - ").append(pick.reason).append('\n');
            if (pick.song.spotifyUrl != null) output.append("   ").append(pick.song.spotifyUrl).append('\n');
        }
        output.append("\nDiscovery songs have not been rated by the group.\n");
        if (!session.curatedPlan.warning.isEmpty()) output.append(session.curatedPlan.warning).append('\n');
        if (picks.size() < size) output.append("Found ").append(picks.size()).append(" of ").append(size).append(" requested tracks; no filler added.\n");
        Path file = directory.resolve(session.id + "-" + size + "-curated.txt");
        Files.writeString(file, output, StandardCharsets.UTF_8); return file;
    }
}
