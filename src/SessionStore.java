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

}
