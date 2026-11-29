import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

final class SpotifyConfig {
    static SpotifySearch load(String[] args) throws IOException {
        if (args.length > 1) throw new IllegalArgumentException("Provide one path to a Spotify settings file.");
        Path file = Path.of(args.length == 0 ? ".env" : args[0]);
        if (args.length == 1 && !Files.isRegularFile(file)) {
            throw new IOException("Spotify settings file not found: " + file);
        }

        Map<String, String> values = new HashMap<>();
        if (Files.exists(file)) {
            for (String entry : Files.readAllLines(file)) {
                String line = entry.replaceFirst("^\uFEFF", "").strip();
                int equals = line.indexOf('=');
                if (line.startsWith("#") || equals < 1) continue;
                String key = line.substring(0, equals).strip();
                String value = line.substring(equals + 1).strip();
                if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                        || (value.startsWith("'") && value.endsWith("'")))) {
                    value = value.substring(1, value.length() - 1);
                }
                values.put(key, value);
            }
        }
        return new SpotifySearch(
                setting(values, "SPOTIFY_CLIENT_ID", ""),
                setting(values, "SPOTIFY_CLIENT_SECRET", ""),
                setting(values, "SPOTIFY_MARKET", "US"));
    }

    private static String setting(Map<String, String> values, String key, String fallback) {
        return System.getenv().getOrDefault(key, values.getOrDefault(key, fallback));
    }
}
