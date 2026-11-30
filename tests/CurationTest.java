import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public class CurationTest {
    static int checks;
    static void check(boolean yes, String message) { checks++; if (!yes) throw new AssertionError(message); }
    static class Catalog extends SpotifySearch {
        int calls; boolean fail;
        List<String> queries = new ArrayList<>();
        Catalog() { super("fixture", "fixture", "US"); }
        @Override synchronized Page search(String query, int offset) throws IOException {
            calls++; queries.add(query);
            if (fail) throw new Failure(429, "Fixture rate limit.");
            List<Track> tracks = new ArrayList<>();
            String artist = query.contains("Top Artist") ? "Top Artist" : query.contains("Second Artist") ? "Second Artist" : "Discovery Artist";
            int prefix = artist.equals("Top Artist") ? 100 : artist.equals("Second Artist") ? 200 : 300;
            for (int i = 0; i < 10; i++) {
                String id = String.format("%022d", prefix + i);
                tracks.add(new Track(id, "Discovery " + prefix + "-" + i,
                        artist.equals("Discovery Artist") ? artist + " " + i : artist, "Album " + i / 2,
                        null, "https://open.spotify.com/track/" + id, 180000, false, List.of(), artist, ""));
            }
            tracks.add(new Track("1111111111111111111111", "Favorite", "Top Artist", "Old album", null, "https://open.spotify.com/track/1111111111111111111111", 180000, false, List.of(), "Top Artist", ""));
            return new Page(tracks, false, 0);
        }
    }
    static Session ready() {
        Session s = new Session("Regional room", 2);
        s.addParticipant("A"); s.addParticipant("B"); s.addParticipant("C");
        s.addSong("A", "Favorite", "Top Artist", "punjabi");
        s.addSong("B", "Film favorite", "Second Artist", "bollywood");
        s.addSong("C", "Disliked song", "Disliked Artist", "metal");
        s.songs.get(0).spotifyId="1111111111111111111111";
        s.songs.get(0).spotifyUrl="https://open.spotify.com/track/1111111111111111111111";
        s.startVoting();
        for(int i=0;i<3;i++) for(String person:s.participants)
            if(!s.songs.get(i).owner.equals(person)) s.rate(person,i,i==0?5:i==1?4:1);
        return s;
    }
    static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
    public static void main(String[] args) throws Exception {
        var regional = new SpotifySearch.Track("1111111111111111111111", "Badtameez Dil", "Pritam, Benny Dayal, Shefali Alvares", "Yeh Jawaani Hai Deewani", null, null, 252760, false, List.of(), "Pritam", "");
        check(MusicIdentity.recording("Badtameez Dil (From \"Yeh Jawaani Hai Deewani\")", "Benny Dayal & Shefali Alvares", 253000, regional), "Film suffix and alternate singer credits match");
        check(!MusicIdentity.recording("Badtameez Dil (Remix)", "Benny Dayal",253000,regional), "Remix not conflated");
        check(!MusicIdentity.recording("Badtameez Dil", "Cover Artist",253000,regional), "Cover artist rejected");
        check(!MusicIdentity.recording("Badtameez Dil", "Benny Dayal",120000,regional), "Wrong duration rejected");
        check(GenreLookup.category("punjabi pop").equals("punjabi"), "Punjabi preserved before generic pop");
        check(GenreLookup.category("bhangra hip hop").equals("punjabi"), "Bhangra regional family");
        check(GenreLookup.category("bollywood pop").equals("bollywood"), "Bollywood preserved");
        check(GenreLookup.category("desi hip hop").equals("desi hip-hop"), "Desi style preserved");
        var profile=json("{\"title\":\"Karan Aujla\",\"extract\":\"Karan Aujla is a singer primarily associated with Punjabi music. More biography.\"}");
        var match=RegionalArtistLookup.match(profile,"Karan Aujla");
        check(match!=null && match.genre().equals("punjabi") && match.detail().contains("estimated"), "Regional artist estimate attributed");
        check(RegionalArtistLookup.match(profile,"Another Artist")==null,"Wrong profile rejected");
        profile.addProperty("type","disambiguation"); check(RegionalArtistLookup.match(profile,"Karan Aujla")==null,"Ambiguous profile rejected");
        profile.remove("type"); profile.addProperty("extract","Karan Aujla is an Indian singer. He toured Punjab.");
        check(RegionalArtistLookup.match(profile,"Karan Aujla")==null,"Country and touring location never infer genre");
        Session s=ready(); Catalog catalog=new Catalog(); var curator=new PlaylistCurator(catalog);
        var plan=curator.build(s); s.curatedPlan=plan;
        check(plan.artists.get(0).name().equals("Top Artist"),"Ratings rank artists");
        check(plan.genres.get(0).name().equals("punjabi"),"Ratings rank regional genres");
        check(catalog.queries.stream().noneMatch(q->q.contains("Disliked Artist")||q.contains("metal")),"Disliked preferences not used as seeds");
        var selected=PlaylistCurator.select(s,plan,10);
        check(selected.size()==10,"Discovery expands beyond submission count");
        check(selected.stream().filter(p->p.discovery).count()>=7,"Most picks are new discoveries");
        check(selected.stream().filter(p->!p.discovery).allMatch(p->p.song.average()>=3),"Disliked submissions excluded");
        check(selected.stream().noneMatch(p->p.discovery&&"1111111111111111111111".equals(p.song.spotifyId)),"Submitted Spotify IDs excluded from discovery");
        check(selected.stream().filter(p->p.discovery).allMatch(p->p.song.ratings.isEmpty()&&p.song.owner==null),"Discoveries have no fabricated votes or submitter");
        check(selected.stream().filter(p->p.discovery).allMatch(p->!p.reason.isBlank()),"Discovery reasons present");
        check(selected.stream().filter(p->p.song.artist.equals("Top Artist")).count()<=2,"Artist repetition capped");
        int calls=catalog.calls; curator.build(s); check(catalog.calls==calls,"Revisiting results reuses catalog pool");
        check(PlaylistCurator.select(s,plan,12).size()==12 && catalog.calls==calls,"Playlist can be resized without new catalog calls");
        try { PlaylistCurator.select(s,plan,9); throw new AssertionError("Invalid length"); } catch(IllegalArgumentException expected){checks++;}
        try { PlaylistCurator.select(s,plan,51); throw new AssertionError("Invalid length"); } catch(IllegalArgumentException expected){checks++;}
        Path temp=Files.createTempDirectory("curation-test-");
        try {
            var store=new SessionStore(temp.resolve("data")); Path file=store.save(s);
            Session restored=store.load(file); calls=catalog.calls;
            curator.build(restored); check(catalog.calls==calls,"Discovery pool survives reload");
            String text=Files.readString(SessionStore.exportCurated(restored,10,temp.resolve("exports")));
            check(text.contains("Discovery")&&text.contains("https://open.spotify.com/track/"),"Curated export contains new songs and links");
            check(text.contains("have not been rated"),"Export distinguishes predictions from ratings");
            restored.curatedPlan.pool.removeIf(pick -> pick.discovery);
            try {
                SessionStore.exportCurated(restored,10,temp.resolve("short-export"));
                throw new AssertionError("Exported fewer than ten tracks");
            } catch(IllegalArgumentException expected) { checks++; }
            restored=store.load(file);
            Session malicious=store.load(file); malicious.curatedPlan.pool.get(0).song.imageUrl="javascript:alert(1)"; malicious.validate();
            check(malicious.curatedPlan==null,"Invalid cached links discarded while retaining session");
        } finally { try(var files=Files.walk(temp)){ for(Path p:files.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); } }
        Session limited=ready(); Catalog failing=new Catalog(); failing.fail=true;
        var partial=new PlaylistCurator(failing).build(limited);
        check(partial.warning.contains("rate limit"),"Discovery outage explained");
        check(PlaylistCurator.select(limited,partial,20).size()<20,"Outage never backfills with arbitrary songs");
        Session incomplete=ready(); incomplete.songs.get(0).ratings.clear();
        try {curator.build(incomplete);throw new AssertionError("Incomplete votes");} catch(IllegalArgumentException expected){checks++;}
        System.out.println("Passed "+checks+" regional matching and curation checks.");
    }
}
