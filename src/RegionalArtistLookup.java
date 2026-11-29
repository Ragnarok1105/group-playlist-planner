import com.google.gson.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** Artist-context fallback. This is explicitly an estimate, never a song-language claim. */
final class RegionalArtistLookup {
    private record Cached(GenreLookup.Match match, Instant until) {}
    private final URI endpoint;
    private final Map<String, Cached> cache = new LinkedHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private Instant retryAfter = Instant.MIN;
    RegionalArtistLookup(URI endpoint) { this.endpoint = endpoint; }
    synchronized GenreLookup.Match resolve(String artist) {
        String key = MusicIdentity.normalized(artist);
        Cached previous = cache.get(key);
        if (previous != null && Instant.now().isBefore(previous.until())) return previous.match();
        if (endpoint == null || Instant.now().isBefore(retryAfter)) return null;
        GenreLookup.Match result = null;
        try {
            URI uri = URI.create(endpoint + URLEncoder.encode(artist.replace(' ', '_'), StandardCharsets.UTF_8));
            var response = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(4))
                    .header("User-Agent", "GroupPlaylistPlanner/1.3 (https://github.com/Ragnarok1105/group-playlist-planner)")
                    .header("Accept", "application/json").GET().build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 429 || response.statusCode() == 503) retryAfter = Instant.now().plusSeconds(60);
            if (response.statusCode() == 200) result = match(JsonParser.parseString(response.body()).getAsJsonObject(), artist);
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        catch (Exception ignored) { }
        cache.put(key, new Cached(result, Instant.now().plusSeconds(result == null ? 300 : 86400)));
        while (cache.size() > 300) cache.remove(cache.keySet().iterator().next());
        return result;
    }
    static GenreLookup.Match match(JsonObject data, String artist) {
        if (!data.has("title") || !data.has("extract") || data.has("type") && data.get("type").getAsString().equals("disambiguation")) return null;
        String title = data.get("title").getAsString().replaceFirst(" \\((?:singer|musician|rapper|band)\\)$", "");
        if (!MusicIdentity.normalized(title).equals(MusicIdentity.normalized(artist))) return null;
        String intro = data.get("extract").getAsString().split("\\.\\s", 2)[0].toLowerCase(Locale.ROOT);
        if (!intro.matches(".*\\b(singer|rapper|musician|songwriter|band|producer)\\b.*")) return null;
        String genre = intro.matches(".*(?:associated with|known for|works in|performs|primarily in|sings in).*\\bpunjabi (?:music|songs|language).*"
                + "|.*\\bpunjabi(?:-language)? (?:singer|rapper|musician|music|songs)\\b.*") ? "punjabi"
                : intro.matches(".*\\b(?:bollywood|hindi film music|hindi-language film music)\\b.*") ? "bollywood" : null;
        if (genre == null) return null;
        String url = "https://en.wikipedia.org/wiki/" + URLEncoder.encode(data.get("title").getAsString().replace(' ', '_'), StandardCharsets.UTF_8);
        return new GenreLookup.Match(genre, "wikipedia-artist", "Regional style estimated from " + artist + "’s artist profile; song-level genre unavailable", url);
    }
}
