import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.file.*;
import java.util.*;

/** Terminal interface. Domain rules live in Session; file handling in SessionStore. */
public class Main {
    @FunctionalInterface
    interface PlaylistPublisher {
        URI create(String name, List<PlaylistCurator.Pick> picks) throws IOException;
    }

    private final Scanner input;
    private final PrintStream output;
    private final SessionStore store;
    private final Path exports;
    private final SpotifySearch spotify;
    private final GenreLookup genres;
    private final PlaylistCurator curator;
    private final PlaylistPublisher publisher;
    private Session session;

    Main(Scanner input, PrintStream output, Path directory, SpotifySearch spotify, GenreLookup genres) {
        this(input, output, directory, spotify, genres, null);
    }

    Main(Scanner input, PrintStream output, Path directory, SpotifySearch spotify, GenreLookup genres,
         PlaylistPublisher publisher) {
        this.input = input;
        this.output = output;
        this.spotify = spotify;
        this.genres = genres;
        this.publisher = publisher;
        store = new SessionStore(directory.resolve("data"));
        exports = directory.resolve("exports");
        curator = new PlaylistCurator(spotify);
    }

    public static void main(String[] args) {
        try {
            SpotifySearch spotify = SpotifyConfig.load(args);
            PlaylistPublisher publisher = spotify.configured() ? new SpotifyPlaylist(spotify, System.out)::create : null;
            new Main(new Scanner(System.in), System.out, Path.of(""), spotify, new GenreLookup(spotify), publisher).run();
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
            output.println(session.votingStarted ? "Voting started. Submissions are locked."
                    : "Collecting songs. Voting will lock submissions.");
            output.println("1. Submit a song\n2. Submission progress\n3. Rate songs\n4. Results and export\n5. Save\n0. Main menu");
            try {
                switch (number("Choice: ", 0, 5)) {
                    case 1 -> submit();
                    case 2 -> progress();
                    case 3 -> vote();
                    case 4 -> results();
                    case 5 -> output.println("Saved: " + store.save(session));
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
        Session.require(!session.votingStarted, "Voting has started; submissions are locked.");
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
        if (session.votingStarted) output.println("Remaining ratings: " + session.remainingVotes());
    }

    private void vote() throws IOException {
        if (!session.votingStarted) {
            // Validate first, then get explicit confirmation before locking submissions.
            Session.require(session.participants.size() >= 2, "At least two people are needed.");
            for (String p : session.participants)
                Session.require(session.songs.stream().anyMatch(s -> s.owner.equals(p)),
                        p + " needs at least one submission.");
            if (!read("Lock submissions and start voting? (yes/no): ").equalsIgnoreCase("yes")) return;
            session.startVoting();
            try { store.save(session); }
            catch (IOException e) { session.votingStarted = false; throw e; }
        }
        String voter = person();
        if (voter == null) return;
        read("Pass the keyboard to " + voter + ". Other friends should look away. Press Enter when ready.");
        output.print("\n".repeat(45));
        List<Integer> pending = new ArrayList<>();
        for (int i = 0; i < session.songs.size(); i++) {
            Session.Song song = session.songs.get(i);
            if (!song.owner.equals(voter) && !song.ratings.containsKey(voter)) pending.add(i);
        }
        Collections.shuffle(pending);
        if (pending.isEmpty()) output.println("You have no ratings left.");
        for (int index : pending) {
            Session.Song song = session.songs.get(index);
            output.println("\n" + song.label() + " | " + song.genre);
            int rating = number("Rate 1 (not for me) to 5 (love it), or 0 to pause: ", 0, 5);
            if (rating == 0) break;
            session.rate(voter, index, rating);
            try { store.save(session); }
            catch (IOException e) { song.ratings.remove(voter); throw e; }
            output.print("\n".repeat(45));
        }
        output.println("Ratings saved. Pass the keyboard back.");
    }

    private void results() throws IOException {
        Session.require(session.votingStarted && session.remainingVotes() == 0,
                "Everyone must finish rating other people's songs first.");
        output.println("\nGenre averages across all submissions:");
        if (session.genreScores().isEmpty()) output.println("No genres identified.");
        session.genreScores().forEach((genre, score) -> output.printf(Locale.ROOT,
                "%s: %.2f/5%n", genre, score));
        output.println("\n1. Curate with Spotify discoveries\n2. Rank submitted songs\n0. Back");
        switch (number("Choice: ", 0, 2)) {
            case 1 -> curatedResults();
            case 2 -> submittedResults();
        }
    }

    private void submittedResults() throws IOException {
        int count = number("Playlist size (1-" + session.songs.size() + ", 0 to cancel): ", 0, session.songs.size());
        if (count == 0) return;
        if (count < session.participants.size())
            output.println("Fewer slots than people: using the highest-rated tracks overall.");
        int n = 1;
        for (Session.Song song : session.playlist(count))
            output.printf(Locale.ROOT, "%d. %s | %.2f/5%n", n++, song.label(), song.average());
        if (read("Export this track list? (yes/no): ").equalsIgnoreCase("yes"))
            output.println("Exported: " + SessionStore.export(session, count, exports));
    }

    private void curatedResults() throws IOException {
        PlaylistCurator.Plan savedPlan = session.curatedPlan;
        boolean cached = savedPlan != null && PlaylistCurator.fingerprint(session).equals(savedPlan.fingerprint);
        if (!spotify.configured() && !cached) {
            output.println("Set up Spotify to discover new songs. Use Rank submitted songs for offline results.");
            return;
        }
        int minimum = PlaylistCurator.MIN_TRACKS;
        int maximum = PlaylistCurator.MAX_TRACKS;
        int count;
        do {
            count = number("Playlist size (" + minimum + "-" + maximum + ", 0 to cancel): ", 0, maximum);
            if (count > 0 && count < minimum) output.println("Choose at least " + minimum + " tracks.");
        } while (count > 0 && count < minimum);
        if (count == 0) return;
        boolean refresh = cached && spotify.configured()
                && read("Search for new suggestions? (yes to search, Enter to reuse): ").equalsIgnoreCase("yes");
        if (!cached || refresh) {
            output.println("Finding tracks from the group's top artists and genres...");
            try {
                if (refresh) session.curatedPlan = null;
                session.curatedPlan = curator.build(session);
                store.save(session);
            } catch (IOException | RuntimeException e) {
                session.curatedPlan = savedPlan;
                throw e;
            }
        }
        PlaylistCurator.Plan plan = session.curatedPlan;
        printPreferences("Top artists", plan.artists);
        printPreferences("Top genres", plan.genres);
        List<PlaylistCurator.Pick> picks = PlaylistCurator.select(session, plan, count);
        if (picks.size() < minimum) {
            if (!plan.warning.isBlank()) output.println(plan.warning);
            output.printf("Only %d eligible tracks found. A curated playlist needs at least %d.%n",
                    picks.size(), minimum);
            output.println("Try searching for new suggestions or use Rank submitted songs.");
            return;
        }
        output.printf("%nCurated playlist (%d of %d tracks)%n", picks.size(), count);
        for (int i = 0; i < picks.size(); i++) {
            PlaylistCurator.Pick pick = picks.get(i);
            output.printf("%d. %s [%s]%n   %s%n", i + 1, pick.song.label(),
                    pick.discovery ? "Discovery, unrated" : "Rated submission", pick.reason);
            if (pick.song.spotifyUrl != null) output.println("   " + pick.song.spotifyUrl);
        }
        if (!plan.warning.isBlank()) output.println(plan.warning);
        if (picks.size() < count) output.println("The available matches ran out under the current selection rules.");
        if (publisher != null) {
            String choice;
            do {
                choice = read("Create this playlist in Spotify? (yes/no): ");
                if (choice.isEmpty() || choice.equalsIgnoreCase("no") || choice.equalsIgnoreCase("n")) {
                    output.println("Skipped Spotify. You can export the track list below.");
                    break;
                }
                if (choice.equalsIgnoreCase("yes") || choice.equalsIgnoreCase("y")) {
                    try {
                        URI link = publisher.create(session.event, picks);
                        output.println("Playlist saved to the signed-in account.");
                        output.println("Open in Spotify: " + link);
                    } catch (IOException e) {
                        output.println(e.getMessage());
                    }
                    break;
                }
                output.println("Enter yes or no.");
            } while (true);
        }
        if (read("Export this track list? (yes/no): ").equalsIgnoreCase("yes")) {
            output.println("Exported: " + SessionStore.exportCurated(session, count, exports));
        }
    }

    private void printPreferences(String heading, List<PlaylistCurator.Preference> preferences) {
        List<String> top = preferences.stream().limit(3).map(PlaylistCurator.Preference::name).toList();
        output.println(heading + ": " + (top.isEmpty() ? "None above neutral" : String.join(", ", top)));
    }
}
