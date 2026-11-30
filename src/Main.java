import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.*;
import java.util.*;

/** Terminal interface. Domain rules live in Session; file handling in SessionStore. */
public class Main {
    private final Scanner input;
    private final PrintStream output;
    private final SessionStore store;
    private final SpotifySearch spotify;
    private final GenreLookup genres;
    private Session session;

    Main(Scanner input, PrintStream output, Path directory, SpotifySearch spotify, GenreLookup genres) {
        this.input = input;
        this.output = output;
        this.spotify = spotify;
        this.genres = genres;
        store = new SessionStore(directory.resolve("data"));
    }

    public static void main(String[] args) {
        try {
            SpotifySearch spotify = SpotifyConfig.load(args);
            new Main(new Scanner(System.in), System.out, Path.of(""), spotify, new GenreLookup(spotify)).run();
        } catch (IOException | IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }

    void run() {
        output.println("\nGROUP PLAYLIST CURATOR");
        output.println(spotify.configured() ? "Spotify settings loaded."
                : "Offline mode. Enter songs manually, or configure Spotify using .env.example.");
        try {
            boolean running = true;
            while (running) {
                output.println("\n1. Create event\n2. Load event\n3. Current event\n0. Exit");
                try {
                    switch (number("Choice: ", 0, 3)) {
                        case 1 -> create();
                        case 2 -> load();
                        case 3 -> {
                            Session.require(session != null, "Create or load an event first.");
                            eventMenu();
                        }
                        case 0 -> running = false;
                    }
                } catch (IllegalArgumentException | IOException e) {
                    output.println("Could not complete that action: " + e.getMessage());
                }
            }
        } catch (NoSuchElementException e) {
            output.println("\nInput ended. Saved changes are in data/.");
        }
        output.println("Goodbye!");
    }

    private String read(String prompt) {
        output.print(prompt);
        return input.nextLine().strip();
    }
    private String text(String prompt) {
        while (true) {
            try { return Session.text(read(prompt)); }
            catch (IllegalArgumentException e) { output.println(e.getMessage()); }
        }
    }
    private int number(String prompt, int min, int max) {
        while (true) {
            try {
                int value = Integer.parseInt(read(prompt));
                if (value >= min && value <= max) return value;
            } catch (NumberFormatException ignored) { }
            output.println("Enter a whole number from " + min + " to " + max + ".");
        }
    }

    private void create() throws IOException {
        Session draft = new Session(text("Event name: "), number("Songs per person (1-10): ", 1, 10));
        int count = number("Number of friends (2-20): ", 2, 20);
        while (draft.participants.size() < count) {
            try { draft.addParticipant(text("Friend " + (draft.participants.size() + 1) + ": ")); }
            catch (IllegalArgumentException e) { output.println(e.getMessage()); }
        }
        store.save(draft);
        session = draft;
        output.println("Event created and saved.");
        eventMenu();
    }

    private void load() throws IOException {
        List<Path> files = store.files();
        if (files.isEmpty()) { output.println("No saved events yet."); return; }
        for (int i = 0; i < files.size(); i++) {
            String label;
            try { label = store.load(files.get(i)).event; }
            catch (IOException e) { label = "[unreadable file]"; }
            output.println((i + 1) + ". " + label + " (" + files.get(i).getFileName() + ")");
        }
        int choice = number("Choose event (0 to cancel): ", 0, files.size());
        if (choice == 0) return;
        session = store.load(files.get(choice - 1));
        eventMenu();
    }

    private void eventMenu() throws IOException {
        while (true) {
            output.println("\n" + session.event + " | " + session.participants.size()
                    + " friends | " + session.songs.size() + " songs");
            output.println("1. Submit a song\n2. Submission progress\n0. Main menu");
            try {
                switch (number("Choice: ", 0, 2)) {
                    case 1 -> submit();
                    case 2 -> progress();
                    case 0 -> { return; }
                }
            } catch (IllegalArgumentException | IOException e) {
                output.println("Could not complete that action: " + e.getMessage());
            }
        }
    }

    private String person() {
        for (int i = 0; i < session.participants.size(); i++)
            output.println((i + 1) + ". " + session.participants.get(i));
        int choice = number("Your name (0 to cancel): ", 0, session.participants.size());
        return choice == 0 ? null : session.participants.get(choice - 1);
    }

    private void submit() throws IOException {
        String owner = person();
        if (owner == null) return;
        long count = session.songs.stream().filter(song -> song.owner.equals(owner)).count();
        Session.require(count < session.submissionLimit, "This participant has reached the submission limit.");
        if (spotify.configured()) {
            output.println("1. Search Spotify\n2. Enter manually\n0. Cancel");
            int method = number("Choice: ", 0, 2);
            if (method == 0) return;
            if (method == 1) {
                submitSpotify(owner);
                return;
            }
        }
        session.addSong(owner, text("Song title: "), text("Artist: "), text("Genre: "));
        saveNewSong();
    }

    private void submitSpotify(String owner) throws IOException {
        String query = read("Search by song or artist (Enter to cancel): ");
        if (query.isEmpty()) return;
        for (int offset = 0; ; offset += 10) {
            SpotifySearch.Page page = spotify.search(query, offset);
            if (page.tracks().isEmpty()) {
                output.println("No matches on this page. Try another title or artist.");
                return;
            }
            output.println("\nSpotify results, page " + (offset / 10 + 1));
            for (int i = 0; i < page.tracks().size(); i++) {
                SpotifySearch.Track track = page.tracks().get(i);
                output.printf("%d. %s - %s [%s]%n", i + 1, track.title(), track.artist(), track.album());
            }
            int next = page.tracks().size() + 1;
            if (page.more()) output.println(next + ". Next page");
            int choice = number("Pick a track (0 to cancel): ", 0, page.more() ? next : next - 1);
            if (choice == 0) return;
            if (choice == next) continue;
            SpotifySearch.Track track = page.tracks().get(choice - 1);
            Session.require(session.songs.stream().noneMatch(song -> track.id().equals(song.spotifyId)),
                    "This Spotify track has already been submitted.");
            output.println("Checking genre...");
            GenreLookup.Match match = genres.resolve(track);
            session.addSong(owner, track.title(), track.artist(), match.genre());
            Session.Song song = session.songs.get(session.songs.size() - 1);
            song.spotifyId = track.id();
            song.spotifyUrl = track.url();
            song.album = track.album();
            song.genreSource = match.source();
            output.printf("Genre: %s (%s)%n", match.genre(), match.detail());
            saveNewSong();
            return;
        }
    }

    private void saveNewSong() throws IOException {
        try {
            output.println("Song added. Saved: " + store.save(session));
        } catch (IOException e) {
            session.songs.removeLast();
            throw e;
        }
    }

    private void progress() {
        for (String name : session.participants)
            output.println(name + ": " + session.songs.stream().filter(s -> s.owner.equals(name)).count()
                    + "/" + session.submissionLimit + " songs submitted");
    }

}
