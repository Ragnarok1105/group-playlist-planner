import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Scanner;

/** Drives the terminal menus with a small, deterministic catalog. */
public class TerminalFlowTest {
    static class Catalog extends SpotifySearch {
        Catalog() { super("fixture", "fixture", "US"); }

        @Override synchronized Page search(String query, int offset) {
            Track river = track(1, "River", "Test Artist A");
            Track sky = track(2, "Sky", "Test Artist B");
            Track forest = track(3, "Forest", "Test Artist A");
            Track cloud = track(4, "Cloud", "Test Artist B");
            if (query.equals("river")) return new Page(List.of(river), false, offset);
            if (query.equals("sky") && offset == 0) return new Page(List.of(river), true, offset);
            if (query.equals("sky")) return new Page(List.of(sky), false, offset);
            if (query.startsWith("genre:")) return new Page(List.of(
                    river, sky, forest, cloud,
                    track(5, "Rain", "Test Artist C"), track(6, "Snow", "Test Artist D"),
                    track(7, "Lake", "Test Artist E"), track(8, "Ocean", "Test Artist F"),
                    track(9, "Hills", "Test Artist G"), track(10, "Fields", "Test Artist H")
            ), false, offset);
            return new Page(List.of(river, sky, forest, cloud), false, offset);
        }

        private Track track(int id, String name, String artist) {
            String spotifyId = String.format("%022d", id);
            return new Track(spotifyId, name, artist, name + " album", null,
                    "https://open.spotify.com/track/" + spotifyId, 180000, false, List.of(), artist, "");
        }
    }

    private static String run(Path directory, SpotifySearch spotify, String... lines) {
        return run(directory, spotify, null, lines);
    }

    private static String run(Path directory, SpotifySearch spotify, Main.PlaylistPublisher publisher, String... lines) {
        var bytes = new ByteArrayOutputStream();
        try (var output = new PrintStream(bytes, true, StandardCharsets.UTF_8);
                var input = new Scanner(String.join("\n", lines) + "\n")) {
            GenreLookup genre = new GenreLookup(spotify) {
                @Override synchronized Match resolve(SpotifySearch.Track track) {
                    return new Match("punjabi", "fixture", "Catalog test data");
                }
            };
            new Main(input, output, directory, spotify, genre, publisher).run();
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Path temp = Files.createTempDirectory("playlist-cli-test-");
        try {
            Path online = temp.resolve("online");
            String result = run(online, new Catalog(),
                    "1", "Friday", "1", "2", "A", "B",
                    "1", "1", "1", "river", "2", "1",
                    "1", "2", "1", "sky", "2", "1",
                    "4",
                    "3", "yes", "1", "", "5",
                    "3", "2", "", "4",
                    "4", "1", "4", "10", "yes", "0", "0");
            require(result.contains("Everyone must finish rating"), "Results opened before voting");
            require(result.contains("Spotify results, page 2"), "Search pagination missing");
            require(result.contains("Genre: punjabi"), "Automatic genre missing");
            require(result.contains("Choose at least 10 tracks."), "CLI accepted a curated length below ten");
            require(result.contains("Curated playlist (10 of 10 tracks)"), "CLI did not expand the playlist");
            require(result.contains("Forest - Test Artist A [Discovery, unrated]"), "Discovery missing from output");
            SessionStore store = new SessionStore(online.resolve("data"));
            Session saved = store.load(store.files().getFirst());
            require(saved.songs.size() == 2 && saved.remainingVotes() == 0, "Saved votes or submissions differ");
            Path file = online.resolve("exports").resolve(saved.id + "-10-curated.txt");
            String exported = Files.readString(file);
            require(exported.contains("Forest - Test Artist A") && exported.contains("https://open.spotify.com/track/"),
                    "Export is missing a suggested track or link");

            SpotifySearch offline = new SpotifySearch("", "", "US");
            String reload = run(online, offline, "2", "1", "4", "1", "10", "yes", "0", "0");
            require(reload.contains("Curated playlist (10 of 10 tracks)"), "Saved discoveries unavailable offline");
            require(Files.readString(file).equals(exported), "Reload changed the exported playlist");

            var calls = new java.util.concurrent.atomic.AtomicInteger();
            Main.PlaylistPublisher publisher = (name, picks) -> {
                calls.incrementAndGet();
                require(name.equals("Friday") && picks.size() == 10, "Published a different list than shown");
                return java.net.URI.create("https://open.spotify.com/playlist/0000000000000000000011");
            };
            String declined = run(online, new Catalog(), publisher, "2", "1", "4", "1", "10", "", "no", "yes", "0", "0");
            require(calls.get() == 0 && declined.contains("Skipped Spotify") && declined.contains("Exported:"),
                    "Declining must skip Spotify and still allow the text export");
            String approved = run(online, new Catalog(), publisher, "2", "1", "4", "1", "10", "", "yes", "no", "0", "0");
            require(calls.get() == 1 && approved.contains("Open in Spotify:"), "Approval did not publish exactly once");
            require(approved.contains("10. ") && approved.indexOf("10. ") < approved.indexOf("Create this playlist in Spotify?"),
                    "Show all tracks before asking to publish");

            Path manual = temp.resolve("manual");
            String ranking = run(manual, offline,
                    "1", "Offline evening", "1", "2", "A", "B",
                    "1", "1", "One", "First Artist", "Pop",
                    "1", "2", "Two", "Second Artist", "Rock",
                    "3", "yes", "1", "", "5",
                    "3", "2", "", "4",
                    "4", "1", "4", "2", "2", "yes", "0", "0");
            require(ranking.contains("Use Rank submitted songs for offline results"), "Offline next step missing");
            require(ranking.contains("1. Two - Second Artist | 5.00/5")
                    && ranking.contains("2. One - First Artist | 4.00/5"), "Offline ranking differs");
            require(ranking.contains("Exported:"), "Offline export missing");
        } finally {
            try (var paths = Files.walk(temp)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Terminal flows passed: Spotify search, voting, discovery, export, reload, and offline ranking.");
    }
}
