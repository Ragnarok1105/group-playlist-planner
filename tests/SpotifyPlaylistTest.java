import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public class SpotifyPlaylistTest {
    private static final String ID = "0000000000000000000042";
    private static final String LINK = "https://open.spotify.com/playlist/" + ID;

    private static void require(boolean condition, String failure) {
        if (!condition) throw new AssertionError(failure);
    }

    private static Map<String, String> form(String body) {
        Map<String, String> result = new HashMap<>();
        for (String part : body.split("&")) {
            String[] pair = part.split("=", 2);
            result.put(pair[0], URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
        }
        return result;
    }

    private static String id(int n) { return String.format("%022d", n); }

    public static void main(String[] args) throws Exception {
        var mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var auth = new AtomicReference<Map<String, String>>();
        List<List<String>> requests = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean failAdd = new AtomicBoolean();
        mock.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                requests.add(List.of(exchange.getRequestMethod(), path,
                        Optional.ofNullable(exchange.getRequestHeaders().getFirst("Authorization")).orElse(""), body));
                int status = 201;
                String reply = "{}";
                if (path.equals("/token")) { status = 200; reply = "{\"access_token\":\"test-user-token\"}"; }
                else if (path.equals("/v1/me/playlists")) reply = "{\"id\":\"" + ID + "\"}";
                else if (failAdd.get()) status = 503;
                byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        mock.start();
        try {
            URI base = URI.create("http://127.0.0.1:" + mock.getAddress().getPort());
            HttpClient browser = HttpClient.newHttpClient();
            AtomicBoolean decline = new AtomicBoolean();
            Consumer<URI> approve = url -> {
                var params = form(url.getRawQuery());
                auth.set(params);
                String redirect = params.get("redirect_uri");
                require(URI.create(redirect).getPath().equals("/callback"), "Wrong redirect path");
                try {
                    var invalid = HttpRequest.newBuilder(URI.create(redirect + "?state=wrong&code=wrong"))
                            .timeout(Duration.ofSeconds(3)).build();
                    require(browser.send(invalid, HttpResponse.BodyHandlers.discarding()).statusCode() == 400,
                            "OAuth callback accepted incorrect state");
                    String answer = decline.get() ? "error=access_denied" : "code=approved";
                    var valid = HttpRequest.newBuilder(URI.create(redirect + "?state=" + params.get("state") + "&" + answer))
                            .timeout(Duration.ofSeconds(3)).build();
                    require(browser.send(valid, HttpResponse.BodyHandlers.discarding()).statusCode() == 200,
                            "Valid callback response was not acknowledged");
                } catch (IOException | InterruptedException e) { throw new AssertionError(e); }
            };
            var catalog = new SpotifySearch("fixture", "unused-secret", "US") {
                @Override synchronized Page search(String query, int offset) {
                    return new Page(List.of(new Track(id(10), "Manual Song", "Match Artist", "Album",
                            null, null, 180000, false, List.of(), "Match Artist", "")), false, offset);
                }
            };
            var publisher = new SpotifyPlaylist(catalog, approve, base.resolve("/authorize"),
                    base.resolve("/token"), base.resolve("/v1/"), 0);
            List<PlaylistCurator.Pick> picks = new ArrayList<>();
            for (int i = 1; i <= 10; i++) {
                var song = new Session.Song();
                song.spotifyId = i == 10 ? null : id(i);
                song.title = "Manual Song";
                song.artist = "Match Artist";
                picks.add(new PlaylistCurator.Pick(song, false, "", "", 0));
            }
            require(publisher.create("Friday & Friends", picks).toString().equals(LINK), "Wrong playlist link");
            require(requests.size() == 3, "Expected one exchange, one create, and one add");
            require(requests.get(0).subList(0, 3).equals(List.of("POST", "/token", "")), "Wrong token request");
            Map<String, String> tokenForm = form(requests.get(0).get(3));
            require(tokenForm.get("code").equals("approved") && tokenForm.get("redirect_uri").equals(auth.get().get("redirect_uri")),
                    "Wrong code or callback URI");
            String proof = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(tokenForm.get("code_verifier").getBytes(StandardCharsets.US_ASCII)));
            require(proof.equals(auth.get().get("code_challenge")) && auth.get().get("scope").equals("playlist-modify-private"),
                    "Wrong PKCE proof or playlist permission");
            require(requests.get(1).subList(0, 3).equals(List.of("POST", "/v1/me/playlists", "Bearer test-user-token")),
                    "Wrong create request");
            var create = JsonParser.parseString(requests.get(1).get(3)).getAsJsonObject();
            require(!create.get("public").getAsBoolean() && create.get("name").getAsString().equals("Friday & Friends"),
                    "Playlist name or visibility differs");
            require(requests.get(2).subList(0, 3).equals(List.of("POST", "/v1/playlists/" + ID + "/items", "Bearer test-user-token")),
                    "Wrong add request");
            var added = JsonParser.parseString(requests.get(2).get(3)).getAsJsonObject().getAsJsonArray("uris");
            require(added.size() == 10, "Not all ten tracks were sent");
            for (int i = 0; i < 10; i++)
                require(added.get(i).getAsString().equals("spotify:track:" + id(i + 1)), "Track order changed");

            decline.set(true);
            try { publisher.create("Declined", picks); throw new AssertionError("Declined sign-in published"); }
            catch (IOException e) { require(e.getMessage().contains("declined") && requests.size() == 3, "Decline contacted the API"); }
            decline.set(false);
            failAdd.set(true);
            try { publisher.create("Partial", picks); throw new AssertionError("Add failure looked successful"); }
            catch (IOException e) { require(e.getMessage().contains(LINK) && requests.size() == 6, "Partial playlist link lost or request retried"); }

            picks.getLast().song.title = "No Match";
            try { publisher.create("Unmatched", picks); throw new AssertionError("Unmatched track was skipped"); }
            catch (IOException e) { require(e.getMessage().contains("No Match") && requests.size() == 6, "Missing track published an incomplete list"); }
        } finally {
            mock.stop(0);
        }
        System.out.println("Spotify publishing passed: PKCE, private playlist, track order, decline, and error recovery.");
    }
}
