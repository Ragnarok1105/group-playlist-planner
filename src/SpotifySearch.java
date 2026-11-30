import com.google.gson.*;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** Spotify catalog access with cached tokens and rate limit handling. */
public class SpotifySearch {
    record Track(String id, String title, String artist, String album,
                 String imageUrl, String url, int durationMs, boolean explicit,
                 List<String> artistIds, String primaryArtist, String isrc) {}
    record Page(List<Track> tracks, boolean more, int offset) {}
    static class Failure extends IOException {
        final int status;
        Failure(int status, String message) { super(message); this.status = status; }
    }
    private final String clientId, secret, market;
    private final URI tokenEndpoint, apiEndpoint;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private String accessToken;
    private Instant expires = Instant.MIN, retryAfter = Instant.MIN;
    private final Map<String, Track> seen = new LinkedHashMap<>();
    private final Map<String, List<String>> artistCache = new LinkedHashMap<>();

    SpotifySearch(String clientId, String secret, String market) {
        this(clientId, secret, market, URI.create("https://accounts.spotify.com/api/token"),
                URI.create("https://api.spotify.com/v1/search"));
    }
    SpotifySearch(String clientId, String secret, String market, URI token, URI api) {
        this.clientId = clientId; this.secret = secret;
        this.market = market.matches("[A-Z]{2}") ? market : "US";
        tokenEndpoint = token; apiEndpoint = api;
    }
    boolean configured() { return !clientId.isBlank() && !secret.isBlank(); }
    String clientId() { return clientId; }
    synchronized Track selected(String id) {
        Session.require(seen.containsKey(id), "Search for this track again before adding it.");
        return seen.get(id);
    }
    synchronized Track lookup(String id) throws IOException {
        Session.require(id != null && id.matches("[A-Za-z0-9]{22}"), "Invalid track ID.");
        if (seen.containsKey(id)) return seen.get(id);
        if (Instant.now().isBefore(retryAfter)) throw new Failure(429, "Spotify is asking us to wait. Please try later.");
        authorize();
        var response = send(searchRequest(apiEndpoint.resolve("tracks/" + id + "?market=" + market)));
        if (response.statusCode() == 401) { accessToken = null; authorize(); response = send(searchRequest(apiEndpoint.resolve("tracks/" + id + "?market=" + market))); }
        check(response);
        try {
            Track track = parseTrack(JsonParser.parseString(response.body()).getAsJsonObject());
            Session.require(track != null, "Spotify returned an invalid track.");
            seen.put(id, track); return track;
        } catch (JsonParseException | IllegalStateException | NullPointerException e) {
            throw new Failure(502, "Spotify returned an unreadable track.");
        }
    }
    private HttpResponse<String> send(HttpRequest request) throws IOException {
        try { return http.send(request, HttpResponse.BodyHandlers.ofString()); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Search interrupted."); }
        catch (IOException e) { throw new Failure(502, "Cannot reach Spotify. Check your connection and try again."); }
    }
    private void check(HttpResponse<String> response) throws Failure {
        int code = response.statusCode();
        if (code == 429) {
            long seconds = 30;
            try { seconds = Long.parseLong(response.headers().firstValue("Retry-After").orElse("30")); }
            catch (NumberFormatException ignored) {}
            seconds = Math.max(1, Math.min(seconds, 86400));
            retryAfter = Instant.now().plusSeconds(seconds);
            throw new Failure(429, response.body().contains("QUOTA_EXCEEDED")
                    ? "Spotify's development quota has been reached. Please try again later."
                    : "Spotify is receiving too many requests. Try again in " + seconds + " seconds.");
        }
        if (code == 401 || code == 400)
            throw new Failure(502, "Spotify rejected the app credentials. Check your local .env file and restart.");
        if (code == 403)
            throw new Failure(502, "Spotify denied access. Check your developer app's access and account requirements.");
        if (code < 200 || code >= 300)
            throw new Failure(502, "Spotify search is temporarily unavailable. Please try again.");
    }
    private void authorize() throws IOException {
        if (accessToken != null && Instant.now().isBefore(expires)) return;
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        var response = send(HttpRequest.newBuilder(tokenEndpoint).timeout(Duration.ofSeconds(12))
                .header("Authorization", "Basic " + basic).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials")).build());
        check(response);
        JsonObject data = JsonParser.parseString(response.body()).getAsJsonObject();
        accessToken = data.get("access_token").getAsString();
        expires = Instant.now().plusSeconds(Math.max(1, data.get("expires_in").getAsInt() - 60));
    }
    synchronized Page search(String query, int offset) throws IOException {
        if (!configured()) throw new Failure(503, "Spotify search needs a Client ID and Client Secret. See the setup instructions in README.md.");
        Session.require(query != null && query.strip().length() >= 2 && query.length() <= 200,
                "Enter between 2 and 200 characters to search.");
        Session.require(offset >= 0 && offset <= 1000, "Invalid search page.");
        if (Instant.now().isBefore(retryAfter)) throw new Failure(429, "Spotify is asking us to wait. Please try later.");
        try {
            authorize();
            URI url = URI.create(apiEndpoint + "?type=track&limit=10&market=" + market + "&offset=" + offset
                    + "&q=" + URLEncoder.encode(query.strip(), StandardCharsets.UTF_8));
            var response = send(searchRequest(url));
            if (response.statusCode() == 401) {
                accessToken = null; authorize(); response = send(searchRequest(url));
            }
            check(response);
            JsonObject tracks = JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonObject("tracks");
            List<Track> found = new ArrayList<>();
            for (JsonElement element : tracks.getAsJsonArray("items")) {
                if (element.isJsonNull()) continue;
                Track track = parseTrack(element.getAsJsonObject());
                if (track != null) { found.add(track); seen.put(track.id(), track); }
            }
            while (seen.size() > 1000) seen.remove(seen.keySet().iterator().next());
            return new Page(found, tracks.has("next") && !tracks.get("next").isJsonNull() && offset < 1000, offset);
        } catch (JsonParseException | IllegalStateException | NullPointerException e) {
            throw new Failure(502, "Spotify returned an unreadable response. Please try again.");
        }
    }
    private Track parseTrack(JsonObject t) {
                JsonObject album = t.getAsJsonObject("album");
                String id = str(t, "id"), image = null;
                if (!id.matches("[A-Za-z0-9]{22}")) return null;
                if (album.has("images") && !album.getAsJsonArray("images").isEmpty()) {
                    String candidate = str(album.getAsJsonArray("images").get(0).getAsJsonObject(), "url");
                    if (candidate.matches("https://i\\.scdn\\.co/image/[A-Za-z0-9]+")) image = candidate;
                }
                List<String> artists = new ArrayList<>(), artistIds = new ArrayList<>();
                for (JsonElement a : t.getAsJsonArray("artists")) {
                    artists.add(str(a.getAsJsonObject(), "name"));
                    String artistId = str(a.getAsJsonObject(), "id");
                    if (artistId.matches("[A-Za-z0-9]{22}")) artistIds.add(artistId);
                }
                String isrc = t.has("external_ids") && t.get("external_ids").isJsonObject()
                        ? str(t.getAsJsonObject("external_ids"), "isrc") : "";
                return new Track(id, str(t, "name"), String.join(", ", artists), str(album, "name"),
                        image, "https://open.spotify.com/track/" + id,
                        t.has("duration_ms") ? t.get("duration_ms").getAsInt() : 0,
                        t.has("explicit") && t.get("explicit").getAsBoolean(),
                        List.copyOf(artistIds), artists.isEmpty() ? "" : artists.get(0), isrc);
    }
    private HttpRequest searchRequest(URI uri) {
        return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(12))
                .header("Authorization", "Bearer " + accessToken).GET().build();
    }
    synchronized List<String> artistGenres(String id) {
        if (artistCache.containsKey(id)) return artistCache.get(id);
        if (!configured() || !id.matches("[A-Za-z0-9]{22}") || Instant.now().isBefore(retryAfter)) return List.of();
        try {
            authorize();
            URI uri = apiEndpoint.resolve("artists/" + id);
            var response = send(searchRequest(uri));
            if (response.statusCode() == 401) {
                accessToken = null; authorize(); response = send(searchRequest(uri));
            }
            check(response);
            JsonObject data = JsonParser.parseString(response.body()).getAsJsonObject();
            List<String> genres = new ArrayList<>();
            if (data.has("genres") && data.get("genres").isJsonArray())
                for (JsonElement g : data.getAsJsonArray("genres"))
                    if (g.isJsonPrimitive() && g.getAsJsonPrimitive().isString()) genres.add(g.getAsString());
            artistCache.put(id, List.copyOf(genres));
            while (artistCache.size() > 500) artistCache.remove(artistCache.keySet().iterator().next());
            return genres;
        } catch (IOException | RuntimeException e) { return List.of(); }
    }
    private static String str(JsonObject object, String field) {
        return object.has(field) && !object.get(field).isJsonNull() ? object.get(field).getAsString() : "";
    }
}
