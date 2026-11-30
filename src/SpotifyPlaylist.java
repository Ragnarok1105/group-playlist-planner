import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.Desktop;
import java.io.IOException;
import java.io.PrintStream;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** A one-time user sign-in for publishing a reviewed playlist. */
final class SpotifyPlaylist {
    private static final String CALLBACK = "/callback";
    private static final int CALLBACK_PORT = 8088;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SpotifySearch catalog;
    private final Consumer<URI> openSignIn;
    private final URI authorizeEndpoint, tokenEndpoint, apiBase;
    private final int callbackPort;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final Gson gson = new Gson();

    SpotifyPlaylist(SpotifySearch catalog, PrintStream output) {
        this(catalog, url -> {
            output.println("Sign in to Spotify and approve playlist access within two minutes.");
            output.println("If your browser doesn't open, visit: " + url);
            try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE))
                    Desktop.getDesktop().browse(url);
            } catch (IOException | UnsupportedOperationException e) {
                output.println("Open the link above in your browser.");
            }
        }, URI.create("https://accounts.spotify.com/authorize"), URI.create("https://accounts.spotify.com/api/token"),
                URI.create("https://api.spotify.com/v1/"), CALLBACK_PORT);
    }

    SpotifyPlaylist(SpotifySearch catalog, Consumer<URI> openSignIn, URI authorizeEndpoint, URI tokenEndpoint,
                    URI apiBase, int callbackPort) {
        this.catalog = catalog;
        this.openSignIn = openSignIn;
        this.authorizeEndpoint = authorizeEndpoint;
        this.tokenEndpoint = tokenEndpoint;
        this.apiBase = apiBase;
        this.callbackPort = callbackPort;
    }

    URI create(String name, List<PlaylistCurator.Pick> picks) throws IOException {
        Session.require(picks.size() >= PlaylistCurator.MIN_TRACKS && picks.size() <= PlaylistCurator.MAX_TRACKS,
                "Choose a valid curated playlist before publishing.");
        List<String> uris = new ArrayList<>();
        for (var pick : picks) uris.add("spotify:track:" + resolveId(pick.song));
        String token = authorize();
        JsonObject playlist;
        try {
            playlist = json(send(apiRequest("me/playlists", token, Map.of("name", name, "public", false))));
        } catch (IOException e) {
            throw new IOException(e.getMessage() + " Check Your Library before trying again.", e);
        }
        String id = field(playlist, "id");
        if (!validId(id)) throw new IOException("Spotify returned no usable playlist link. Check Your Library before trying again.");
        URI link = URI.create("https://open.spotify.com/playlist/" + id);
        try {
            send(apiRequest("playlists/" + id + "/items", token, Map.of("uris", uris)));
        } catch (IOException e) {
            throw new IOException("Spotify created the playlist but didn't confirm the tracks. Check " + link
                    + " before trying again. " + e.getMessage(), e);
        }
        return link;
    }

    private String resolveId(Session.Song song) throws IOException {
        if (validId(song.spotifyId)) return song.spotifyId;
        String term = MusicIdentity.query(song.title + " " + song.artist);
        if (term.length() > 200) term = term.substring(0, 200).strip();
        if (term.length() >= 2) {
            Set<String> ids = new LinkedHashSet<>();
            for (var track : catalog.search(term, 0).tracks()) {
                if (validId(track.id()) && MusicIdentity.sameTitle(song.title, track.title())
                        && MusicIdentity.artistOverlap(song.artist, track.artist())) ids.add(track.id());
            }
            if (ids.size() == 1) return ids.iterator().next();
        }
        throw new IOException("Couldn't find a single Spotify match for " + song.label()
                + ". You can still export the complete track list.");
    }

    private String authorize() throws IOException {
        String state = randomValue();
        String verifier = randomValue();
        String challenge;
        try {
            challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        HttpServer listener;
        try {
            listener = HttpServer.create(new InetSocketAddress("127.0.0.1", callbackPort), 0);
        } catch (BindException e) {
            throw new IOException("Spotify sign-in needs port " + callbackPort
                    + ". Close the app using it and try again.", e);
        }
        String redirect = "http://127.0.0.1:" + listener.getAddress().getPort() + CALLBACK;
        var authorization = new CompletableFuture<String>();
        listener.createContext(CALLBACK, exchange -> receiveCode(exchange, state, authorization));
        listener.start();
        String code;
        try {
            openSignIn.accept(URI.create(authorizeEndpoint + "?" + form(Map.of(
                    "client_id", catalog.clientId(), "response_type", "code", "redirect_uri", redirect,
                    "scope", "playlist-modify-private", "state", state,
                    "code_challenge_method", "S256", "code_challenge", challenge))));
            code = authorization.get(2, TimeUnit.MINUTES);
        } catch (TimeoutException e) {
            throw new IOException("Spotify sign-in timed out. Check the redirect URI in your developer dashboard.", e);
        } catch (ExecutionException e) {
            throw new IOException("Spotify sign-in was declined or did not return an authorization code.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Spotify sign-in was interrupted.", e);
        } finally {
            listener.stop(0);
        }
        String body = form(Map.of("grant_type", "authorization_code", "client_id", catalog.clientId(),
                "redirect_uri", redirect, "code", code, "code_verifier", verifier));
        var request = HttpRequest.newBuilder(tokenEndpoint).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        String token = field(json(send(request)), "access_token");
        if (token.isBlank()) throw new IOException("Spotify did not return a user access token.");
        return token;
    }

    private static void receiveCode(HttpExchange exchange, String state, CompletableFuture<String> authorization)
            throws IOException {
        try (exchange) {
            Map<String, String> params;
            try {
                params = parseQuery(exchange.getRequestURI().getRawQuery());
            } catch (IllegalArgumentException e) {
                params = Map.of();
            }
            boolean valid = exchange.getRequestMethod().equals("GET") && exchange.getRequestURI().getPath().equals(CALLBACK)
                    && state.equals(params.get("state")) && !authorization.isDone();
            String code = params.getOrDefault("code", "");
            boolean approved = valid && !params.containsKey("error") && !code.isBlank();
            String message = approved ? "Spotify approved access. Return to the terminal for the result."
                    : "Spotify sign-in did not complete. Return to the terminal.";
            byte[] body = message.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
            try {
                exchange.sendResponseHeaders(valid ? 200 : 400, body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            } finally {
                if (approved) authorization.complete(code);
                else if (valid) authorization.completeExceptionally(new IOException("Spotify sign-in declined."));
            }
        }
    }

    private HttpRequest apiRequest(String path, String token, Map<String, ?> body) {
        return HttpRequest.newBuilder(apiBase.resolve(path)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(body))).build();
    }

    private String send(HttpRequest request) throws IOException {
        HttpResponse<String> response;
        try { response = http.send(request, HttpResponse.BodyHandlers.ofString()); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Spotify request interrupted.", e); }
        catch (IOException e) { throw new IOException("Couldn't reach Spotify or confirm the request.", e); }
        int status = response.statusCode();
        if (status == 403) throw new IOException("Spotify denied playlist access. Check the app's allowed users and playlist permission.");
        if (status == 429) throw new IOException("Spotify is limiting requests. Try again later.");
        if (status < 200 || status >= 300) throw new IOException("Spotify rejected the request (HTTP " + status + ").");
        return response.body();
    }

    private JsonObject json(String body) throws IOException {
        try { return gson.fromJson(body, JsonObject.class); }
        catch (JsonParseException e) { throw new IOException("Spotify returned an unreadable response.", e); }
    }

    private static String field(JsonObject data, String key) {
        return data != null && data.has(key) && data.get(key).isJsonPrimitive() ? data.get(key).getAsString() : "";
    }
    private static boolean validId(String id) { return id != null && id.matches("[A-Za-z0-9]{22}"); }
    private static String randomValue() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private static String form(Map<String, String> values) {
        return values.entrySet().stream().map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8)
                + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
    }
    private static Map<String, String> parseQuery(String query) {
        Map<String, String> params = new HashMap<>();
        if (query != null) for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            if (parts.length == 2 && params.putIfAbsent(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(parts[1], StandardCharsets.UTF_8)) != null)
                throw new IllegalArgumentException("Duplicate callback parameter.");
        }
        return params;
    }
}
