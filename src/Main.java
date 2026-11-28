import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Terminal interface. Domain rules live in Session; file handling in SessionStore. */
public class Main {
    private final Scanner input = new Scanner(System.in);
    private final SessionStore store = new SessionStore(Path.of("data"));
    private Session session;

    public static void main(String[] args) { new Main().run(); }

    private void run() {
        System.out.println("\nGROUP PLAYLIST PLANNER\nSongs from everyone. One playlist for the occasion.");
        try {
            boolean running = true;
            while (running) {
                System.out.println("\n1. Create event\n2. Load event\n3. Current event\n0. Exit");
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
                    System.out.println("Could not complete that action: " + e.getMessage());
                }
            }
        } catch (NoSuchElementException e) {
            System.out.println("\nInput ended. Saved changes are in data/.");
        }
        System.out.println("Goodbye!");
    }

    private String read(String prompt) {
        System.out.print(prompt);
        return input.nextLine().strip();
    }
    private String text(String prompt) {
        while (true) {
            try { return Session.text(read(prompt)); }
            catch (IllegalArgumentException e) { System.out.println(e.getMessage()); }
        }
    }
    private int number(String prompt, int min, int max) {
        while (true) {
            try {
                int value = Integer.parseInt(read(prompt));
                if (value >= min && value <= max) return value;
            } catch (NumberFormatException ignored) { }
            System.out.println("Enter a whole number from " + min + " to " + max + ".");
        }
    }

    private void create() throws IOException {
        Session draft = new Session(text("Event name: "), number("Songs per person (1-10): ", 1, 10));
        int count = number("Number of friends (2-20): ", 2, 20);
        while (draft.participants.size() < count) {
            try { draft.addParticipant(text("Friend " + (draft.participants.size() + 1) + ": ")); }
            catch (IllegalArgumentException e) { System.out.println(e.getMessage()); }
        }
        store.save(draft);
        session = draft;
        System.out.println("Event created and saved.");
        eventMenu();
    }

    private void load() throws IOException {
        List<Path> files = store.files();
        if (files.isEmpty()) { System.out.println("No saved events yet."); return; }
        for (int i = 0; i < files.size(); i++) {
            String label;
            try { label = store.load(files.get(i)).event; }
            catch (IOException e) { label = "[unreadable file]"; }
            System.out.println((i + 1) + ". " + label + " (" + files.get(i).getFileName() + ")");
        }
        int choice = number("Choose event (0 to cancel): ", 0, files.size());
        if (choice == 0) return;
        session = store.load(files.get(choice - 1));
        eventMenu();
    }

    private void eventMenu() throws IOException {
        while (true) {
            System.out.println("\n" + session.event + " | " + session.participants.size()
                    + " friends | " + session.songs.size() + " songs");
            System.out.println(session.votingStarted ? "Voting started. Submissions are locked."
                    : "Collecting songs. Voting will lock submissions.");
            System.out.println("1. Submit a song\n2. Submission progress\n3. Rate songs\n4. Results and export\n5. Save\n0. Main menu");
            try {
                switch (number("Choice: ", 0, 5)) {
                    case 1 -> submit();
                    case 2 -> progress();
                    case 3 -> vote();
                    case 4 -> results();
                    case 5 -> System.out.println("Saved: " + store.save(session));
                    case 0 -> { return; }
                }
            } catch (IllegalArgumentException | IOException e) {
                System.out.println("Could not complete that action: " + e.getMessage());
            }
        }
    }

    private String person() {
        for (int i = 0; i < session.participants.size(); i++)
            System.out.println((i + 1) + ". " + session.participants.get(i));
        int choice = number("Your name (0 to cancel): ", 0, session.participants.size());
        return choice == 0 ? null : session.participants.get(choice - 1);
    }

    private void submit() throws IOException {
        Session.require(!session.votingStarted, "Voting has started; submissions are locked.");
        String owner = person();
        if (owner == null) return;
        session.addSong(owner, text("Song title: "), text("Artist: "), text("Genre: "));
        System.out.println("Song added. Saved: " + store.save(session));
    }

    private void progress() {
        for (String name : session.participants)
            System.out.println(name + ": " + session.songs.stream().filter(s -> s.owner.equals(name)).count()
                    + "/" + session.submissionLimit + " songs submitted");
        if (session.votingStarted) System.out.println("Remaining ratings: " + session.remainingVotes());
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
            store.save(session);
        }
        String voter = person();
        if (voter == null) return;
        read("Pass the keyboard to " + voter + ". Other friends should look away. Press Enter when ready.");
        System.out.print("\n".repeat(45));
        List<Integer> pending = new ArrayList<>();
        for (int i = 0; i < session.songs.size(); i++) {
            Session.Song song = session.songs.get(i);
            if (!song.owner.equals(voter) && !song.ratings.containsKey(voter)) pending.add(i);
        }
        Collections.shuffle(pending);
        if (pending.isEmpty()) System.out.println("You have no ratings left.");
        for (int index : pending) {
            Session.Song song = session.songs.get(index);
            System.out.println("\n" + song.label() + " | " + song.genre);
            int rating = number("Rate 1 (not for me) to 5 (love it), or 0 to pause: ", 0, 5);
            if (rating == 0) break;
            session.rate(voter, index, rating);
            store.save(session);
            System.out.print("\n".repeat(45));
        }
        System.out.println("Ratings saved. Pass the keyboard back.");
    }

    private void results() throws IOException {
        Session.require(session.votingStarted && session.remainingVotes() == 0,
                "Everyone must finish rating other people's songs first.");
        System.out.println("\nGenre averages across all submissions:");
        session.genreScores().forEach((genre, score) -> System.out.printf(Locale.ROOT,
                "%s: %.2f/5%n", genre, score));
        int count = number("Playlist size (1-" + session.songs.size() + "): ", 1, session.songs.size());
        if (count < session.participants.size())
            System.out.println("Fewer slots than people: using the highest-rated tracks overall.");
        int n = 1;
        for (Session.Song song : session.playlist(count))
            System.out.printf(Locale.ROOT, "%d. %s | %.2f/5%n", n++, song.label(), song.average());
        if (read("Export this track list? (yes/no): ").equalsIgnoreCase("yes"))
            System.out.println("Exported: " + SessionStore.export(session, count, Path.of("exports")));
    }
}
