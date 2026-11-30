import java.text.Normalizer;
import java.util.*;

/** Conservative catalog identity matching: film credits can differ, recordings cannot. */
final class MusicIdentity {
    static String normalized(String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }
    static String title(String value) {
        return value.replaceAll("(?i)\\s*[\\[(]\\s*(?:from|original motion picture soundtrack|original soundtrack)\\b[^\\])]*[\\])]", "")
                .replaceAll("(?i)\\s*[-–:]\\s*from\\s+[\"“].*$", "").strip();
    }
    static boolean sameTitle(String left, String right) {
        String a = normalized(title(left)), b = normalized(title(right));
        return !a.isEmpty() && a.equals(b);
    }
    static List<String> artists(String value) {
        return Arrays.stream(value.split("(?i)\\s*(?:,|&|;|\\bfeat\\.?\\s|\\bfeaturing\\s|\\bwith\\s|\\band\\s)\\s*"))
                .map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
    }
    static boolean artistOverlap(String left, String right) {
        for (String a : artists(left)) for (String b : artists(right))
            if (!normalized(a).isEmpty() && normalized(a).equals(normalized(b))) return true;
        return false;
    }
    static boolean recording(String title, String artists, long duration, SpotifySearch.Track track) {
        return sameTitle(title, track.title()) && artistOverlap(artists, track.artist())
                && (duration <= 0 || track.durationMs() <= 0 || Math.abs(duration - track.durationMs()) <= 15000);
    }
    static String query(String value) { return value.replace("\\", " ").replace("\"", " ").strip(); }
}
