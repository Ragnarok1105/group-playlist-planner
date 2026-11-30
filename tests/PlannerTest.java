import java.nio.file.*;
import java.util.*;

/** Plain Java regression checks; run with java -ea. */
public class PlannerTest {
    private static int checks;
    private static void check(boolean pass) {
        checks++;
        if (!pass) throw new AssertionError("Check " + checks + " failed");
    }
    private static void rejects(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException e) { checks++; return; }
        throw new AssertionError("Expected rejection");
    }
    public static void main(String[] args) throws Exception {
        rejects(() -> new Session(" ", 3));
        rejects(() -> new Session("Party", 0));
        Session s = new Session("Friday Hangout", 2);
        s.addParticipant("Manit"); s.addParticipant("Alex"); s.addParticipant("Sam");
        rejects(() -> s.addParticipant(" manit "));
        rejects(s::startVoting);
        s.addSong("Manit", "A", "Artist", "Pop");
        s.addSong("Manit", "B", "Artist", "POP");
        rejects(() -> s.addSong("Manit", "C", "Artist", "Pop"));
        rejects(() -> s.addSong("Alex", "a", "artist", "Pop"));
        s.addSong("Alex", "C", "Artist", "Rock");
        s.addSong("Sam", "D", "Artist", "Jazz");
        s.startVoting();
        rejects(() -> s.addParticipant("Taylor"));
        rejects(() -> s.addSong("Alex", "E", "Artist", "Rock"));
        rejects(() -> s.rate("Manit", 0, 5));
        rejects(() -> s.rate("Alex", 0, 6));
        rejects(() -> s.playlist(3));
        s.rate("Alex", 0, 5);
        rejects(() -> s.rate("Alex", 0, 2));
        check(s.remainingVotes() == 7);
        Path temp = Files.createTempDirectory("playlist-test-");
        SessionStore store = new SessionStore(temp.resolve("data"));
        Path saved = store.save(s);
        Session loaded = store.load(saved);
        check(loaded.songs.get(0).ratings.get("Alex") == 5);
        check(loaded.remainingVotes() == 7);
        for (int i = 0; i < s.songs.size(); i++) {
            Session.Song song = s.songs.get(i);
            for (String p : s.participants)
                if (!song.owner.equals(p) && !song.ratings.containsKey(p))
                    s.rate(p, i, i < 2 ? 5 : i == 2 ? 3 : 1);
        }
        check(s.remainingVotes() == 0);
        check(s.playlist(2).stream().allMatch(t -> t.owner.equals("Manit")));
        check(new HashSet<>(s.playlist(3).stream().map(t -> t.owner).toList()).size() == 3);
        check(s.playlist(3).get(0).title.equals("A"));
        check(s.playlist(4).size() == 4);
        check(s.genreScores().get("pop") == 5);
        check(s.genreScores().keySet().iterator().next().equals("pop"));
        rejects(() -> s.playlist(5));
        Path output = SessionStore.export(s, 3, temp.resolve("exports"));
        check(Files.readString(output).contains("Friday Hangout"));
        check(Files.readString(output).contains("D - Artist"));
        store.save(s);
        check(store.load(saved).playlist(3).size() == 3);
        Files.writeString(saved, "{not json}");
        try { store.load(saved); throw new AssertionError("Accepted malformed JSON"); }
        catch (java.io.IOException expected) { checks++; }
        Files.writeString(saved, "{\"id\":\"../../not-a-session\"}");
        try { store.load(saved); throw new AssertionError("Accepted invalid session"); }
        catch (java.io.IOException expected) { checks++; }
        // Only remove this test's own temporary directory after checking containment.
        try (var paths = Files.walk(temp)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                if (!p.normalize().startsWith(temp.normalize())) throw new AssertionError("Outside temp");
                Files.delete(p);
            }
        }
        System.out.println("Passed " + checks + " checks.");
    }
}
