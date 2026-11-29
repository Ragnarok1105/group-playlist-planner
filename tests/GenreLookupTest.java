import com.sun.net.httpserver.*;
import com.google.gson.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class GenreLookupTest {
    static int checks;
    static final String ARTIST = "9999999999999999999999";
    static final String RECORDING = "12345678-1234-1234-1234-123456789012";
    static void check(boolean condition, String message) {
        checks++; if (!condition) throw new AssertionError(message);
    }
    static SpotifySearch.Track track(String id, String title, List<String> artists, String isrc) {
        return new SpotifySearch.Track(id, title, "Artist", "Album", null,
                "https://open.spotify.com/track/" + id, 1000, false, artists, "Artist", isrc);
    }
    static void reply(HttpExchange x, int status, String body) throws java.io.IOException {
        byte[] data = body.getBytes(StandardCharsets.UTF_8); x.sendResponseHeaders(status, data.length);
        x.getResponseBody().write(data); x.close();
    }
    public static void main(String[] args) throws Exception {
        HttpServer mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger artistCalls = new AtomicInteger(), mbCalls = new AtomicInteger();
        AtomicInteger catalogCalls = new AtomicInteger();
        List<Long> starts = new ArrayList<>();
        mock.createContext("/token", x -> reply(x, 200, "{\"access_token\":\"fixture\",\"expires_in\":3600}"));
        mock.createContext("/artists/", x -> {
            artistCalls.incrementAndGet(); reply(x, 200, "{\"genres\":[\"synthpop\"]}");
        });
        mock.createContext("/mb/", x -> {
            mbCalls.incrementAndGet(); starts.add(System.nanoTime());
            String query = Optional.ofNullable(x.getRequestURI().getQuery()).orElse("");
            if (query.contains("Limited")) {
                x.getResponseHeaders().set("Retry-After", "10"); reply(x, 429, "{}"); return;
            }
            if (query.contains("Broken")) {reply(x, 200, "[invalid"); return;}
            if (query.contains("Wrong Artist")) {
                reply(x, 200, "{\"recordings\":[{\"id\":\"" + RECORDING + "\",\"title\":\"Wrong Artist\",\"artist-credit\":[{\"name\":\"Someone Else\"}]}]}"); return;
            }
            if (x.getRequestURI().getPath().contains("/isrc/")) {
                reply(x, 200, "{\"recordings\":[{\"genres\":[{\"name\":\"indie rock\",\"count\":3}]}]}"); return;
            }
            if (x.getRequestURI().getPath().endsWith(RECORDING)) {
                reply(x, 200, "{\"genres\":[{\"name\":\"pop\",\"count\":1},{\"name\":\"synth-pop\",\"count\":8},{\"name\":\"metal\",\"count\":-1}]}"); return;
            }
            reply(x, 200, "{\"recordings\":[{\"id\":\"" + RECORDING + "\",\"title\":\"Cafe Song\",\"artist-credit\":[{\"artist\":{\"name\":\"Artist\"}}]}]}");
        });
        mock.createContext("/mb-empty/", x -> reply(x, 200, "{\"recordings\":[]}"));
        mock.createContext("/itunes", x -> {
            catalogCalls.incrementAndGet();
            if (x.getRequestHeaders().containsKey("Authorization")) {
                reply(x, 400, "{\"error\":\"Unexpected credentials\"}"); return;
            }
            if (x.getRequestURI().getQuery().contains("RateLimit")) {
                x.getResponseHeaders().set("Retry-After", "60"); reply(x, 429, "{}"); return;
            }
            reply(x, 200, "{\"results\":[{\"kind\":\"song\",\"trackName\":\"Fallback Song\",\"artistName\":\"Artist\",\"primaryGenreName\":\"Alternative\",\"trackTimeMillis\":1000,\"trackViewUrl\":\"https://music.apple.com/us/album/test/123\"}]}");
        });
        mock.start();
        try {
            String base = "http://127.0.0.1:" + mock.getAddress().getPort();
            SpotifySearch spotify = new SpotifySearch("client", "secret", "US", URI.create(base + "/token"), URI.create(base + "/search"));
            GenreLookup genres = new GenreLookup(spotify, URI.create(base + "/mb/"));
            var first = track("1111111111111111111111", "Song", List.of(ARTIST), "");
            var result = genres.resolve(first);
            check(result.genre().equals("electronic"), "Artist genre normalized");
            check(result.source().equals("spotify-artist"), "Artist estimate attributed");
            check(mbCalls.get() == 0, "No fallback when Spotify supplies genres");
            check(genres.resolve(first).equals(result) && artistCalls.get() == 1, "Track result cached");
            genres.resolve(track("2222222222222222222222", "Another", List.of(ARTIST), ""));
            check(artistCalls.get() == 1, "Artist result shared across tracks");
            result = genres.resolve(track("3333333333333333333333", "Exact Recording", List.of(), "USABC1234567"));
            check(result.genre().equals("rock") && result.source().equals("musicbrainz-recording"), "ISRC fallback works");
            result = genres.resolve(track("4444444444444444444444", "Café Song", List.of(), ""));
            check(result.genre().equals("electronic"), "Exact title and artist fallback; highest vote genre used");
            int calls = mbCalls.get();
            result = genres.resolve(track("5555555555555555555555", "Wrong Artist", List.of(), ""));
            check(result.genre().equals("unclassified"), "Unrelated artists rejected");
            check(mbCalls.get() == calls + 2, "Wrong recording rejected; artist fallback searches separately");
            result = genres.resolve(track("6666666666666666666666", "Unknown Title", List.of(), ""));
            check(result.genre().equals("unclassified"), "Unrelated titles rejected");
            result = genres.resolve(track("7777777777777777777777", "Broken", List.of(), ""));
            check(result.genre().equals("unclassified"), "Malformed provider response is nonfatal");
            result = genres.resolve(track("8888888888888888888888", "Limited", List.of(), ""));
            check(result.genre().equals("unclassified"), "Rate limit does not prevent submission");
            calls = mbCalls.get(); genres.resolve(track("0000000000000000000000", "Another Title", List.of(), ""));
            check(calls == mbCalls.get(), "Provider cooldown respected");
            for (int i = 1; i < starts.size(); i++) check(starts.get(i) - starts.get(i-1) > 1_000_000_000L, "MusicBrainz requests spaced at least one second apart");
            check(GenreLookup.choose(Arrays.asList(null, "", "unknown")) == null, "No genre invented");
            GenreLookup withCatalog = new GenreLookup(spotify, URI.create(base + "/mb-empty/"), URI.create(base + "/itunes"));
            var catalogTrack = track("aaaaaaaaaaaaaaaaaaaaaa", "Fallback Song", List.of(), "");
            result = withCatalog.resolve(catalogTrack);
            check(result.genre().equals("alternative") && result.source().equals("itunes-catalog"), "Catalog fallback finds matching song");
            check(result.sourceUrl().startsWith("https://music.apple.com/"), "Catalog source links to the matching song");
            int catalogBefore = catalogCalls.get();
            withCatalog.resolve(catalogTrack);
            check(catalogBefore == catalogCalls.get(), "Catalog fallback cached");
            result = withCatalog.resolve(track("bbbbbbbbbbbbbbbbbbbbbb", "RateLimit", List.of(), ""));
            check(result.genre().equals("unclassified"), "Catalog rate limit is nonfatal");
            catalogBefore = catalogCalls.get();
            withCatalog.resolve(track("cccccccccccccccccccccc", "Anything", List.of(), ""));
            check(catalogBefore == catalogCalls.get(), "Catalog cooldown respected");
            JsonObject catalogData = JsonParser.parseString("{\"results\":[{\"kind\":\"song\",\"trackName\":\"Fallback Song\",\"artistName\":\"Artist\",\"primaryGenreName\":\"Alternative\",\"trackTimeMillis\":1000,\"trackViewUrl\":\"https://music.apple.com/us/album/test/123\"}]}").getAsJsonObject();
            JsonObject candidate = catalogData.getAsJsonArray("results").get(0).getAsJsonObject();
            candidate.addProperty("artistName", "Cover Artist");
            check(GenreLookup.catalogMatch(catalogData, catalogTrack).genre().equals("unclassified"), "Covers by different artists rejected");
            candidate.addProperty("artistName", "Artist"); candidate.addProperty("trackName", "Fallback Song Remix");
            check(GenreLookup.catalogMatch(catalogData, catalogTrack).genre().equals("unclassified"), "Different versions rejected");
            candidate.addProperty("trackName", "Fallback Song"); candidate.addProperty("trackTimeMillis", 500000);
            check(GenreLookup.catalogMatch(catalogData, catalogTrack).genre().equals("unclassified"), "Duration mismatch rejected");
            candidate.addProperty("trackTimeMillis", 1000); candidate.addProperty("primaryGenreName", "Music");
            check(GenreLookup.catalogMatch(catalogData, catalogTrack).genre().equals("unclassified"), "Generic category not treated as genre");
            candidate.addProperty("primaryGenreName", "Rock"); candidate.addProperty("trackViewUrl", "javascript:alert(1)");
            check(GenreLookup.catalogMatch(catalogData, catalogTrack).sourceUrl() == null, "Unsafe provider links dropped");
        } finally { mock.stop(0); }
        check(GenreLookup.category("dancehall").equals("reggae"), "Genre family order handles dancehall");
        check(GenreLookup.category("heavy metal").equals("metal"), "Metal family");
        System.out.println("Passed " + checks + " automatic genre checks.");
    }
}
