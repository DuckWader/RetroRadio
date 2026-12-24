package app.retroradio;

import android.content.Context;
import android.net.Uri;
import androidx.media3.common.util.UnstableApi;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Immutable sound index shared by the browser feed and the background playback service.
 *
 * The index stores one 68-number sound profile per track, quantised to int16 and
 * L2-normalised, so the app can rank tracks by cosine similarity directly. This keeps
 * the file proportional to the catalogue size instead of storing neighbour lists for
 * every pair of platforms.
 */
@UnstableApi
final class BetaRadio {
    private static BetaRadio instance;
    static synchronized BetaRadio load(Context context) throws IOException {
        if (instance == null) {
            File cached = BetaIndexStore.bin(context);
            if (cached != null) {
                try (var in = new DataInputStream(new BufferedInputStream(new FileInputStream(cached)))) {
                    instance = new BetaRadio(in);
                } catch (IOException error) {
                    BetaIndexStore.discard(context);
                }
            }
            if (instance == null) {
                try (var in = new DataInputStream(new BufferedInputStream(context.getAssets().open("beta-radio.bin")))) {
                    instance = new BetaRadio(in);
                }
            }
        }
        return instance;
    }

    static synchronized void invalidate() {
        instance = null;
    }

    /** Platforms covered by this index. Anything else plays through the live catalogue. */
    Set<String> platforms() {
        var result = new HashSet<String>();
        for (Game game : games) result.add(game.platform);
        return result;
    }

    private record Game(String name, String platform, String key) {}
    private record Song(String id, String title, int game, int seconds, String path) {}
    private record Candidate(int index, int freshness, double priority) {}
    private final Game[] games;
    private final Song[] songs;
    private final String[] gameLower;
    private final int[] firstSong;
    private final Map<String,Integer> byId = new HashMap<>();
    private final short[] gameFeatures, songFeatures;
    private final int dims, scale;

    BetaRadio(DataInputStream in) throws IOException {
        if (in.readInt() != 2) throw new IOException("Unknown beta catalogue format");
        games = new Game[in.readInt()];
        songs = new Song[in.readInt()];
        dims = in.readInt();
        scale = in.readInt();
        if (dims <= 0 || dims > 512 || scale <= 0 || scale > 16000) {
            throw new IOException("Invalid beta catalogue format");
        }
        gameLower = new String[games.length];
        firstSong = new int[games.length];
        Arrays.fill(firstSong, -1);
        for (int i=0; i<games.length; i++) {
            String name=string(in), platform=string(in);
            games[i]=new Game(name, platform, platform+"|"+name.trim().toLowerCase(Locale.ROOT));
            gameLower[i]=name.toLowerCase(Locale.ROOT);
        }
        for (int i=0; i<songs.length; i++) {
            songs[i]=new Song(string(in),string(in),in.readInt(),in.readInt(),string(in));
            byId.put(songs[i].id,i);
            if (firstSong[songs[i].game] < 0) firstSong[songs[i].game]=i;
        }
        gameFeatures=shorts(in,games.length*dims);
        songFeatures=shorts(in,songs.length*dims);
    }
    private static short[] shorts(DataInputStream in,int count) throws IOException {
        short[] result=new short[count];
        byte[] raw=new byte[Math.min(count*2,1<<16)];
        ByteBuffer bytes=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int done=0;
        while(done<count) {
            int batch=Math.min(count-done,raw.length/2);
            in.readFully(raw,0,batch*2);
            bytes.clear();
            ShortBuffer values=bytes.asShortBuffer();
            values.get(result,done,batch);
            done+=batch;
        }
        return result;
    }
    private static String string(DataInputStream in) throws IOException {
        byte[] text=new byte[in.readInt()];
        in.readFully(text);
        return new String(text,StandardCharsets.UTF_8);
    }

    /** Adds a stored profile to the running query with the given weight. */
    private void add(double[] query,short[] source,int offset,double weight) {
        if (weight==0) return;
        double factor=weight/scale;
        for(int i=0;i<dims;i++) query[i]+=factor*source[offset+i];
    }

    /** Turns a weighted profile sum into a compact unit-length query. */
    private int[] query(double[] values) {
        double norm=0;
        for(double value:values) norm+=value*value;
        norm=Math.sqrt(norm);
        int[] result=new int[dims];
        if(norm<1e-9) return result;
        for(int i=0;i<dims;i++) {
            double value=values[i]/norm;
            result[i]=(int)Math.round(Math.max(-1,Math.min(1,value))*scale);
        }
        return result;
    }
    private int[] query(int song) {
        int[] result=new int[dims];
        int offset=song*dims;
        for(int i=0;i<dims;i++) result[i]=songFeatures[offset+i];
        return result;
    }
    /** Cosine similarity scaled by {@code scale²}. */
    private int score(int[] query,int song) {
        int offset=song*dims, total=0;
        for(int i=0;i<dims;i++) total+=query[i]*songFeatures[offset+i];
        return total;
    }

    List<VizzedCatalog.Track> batch(RadioService.RadioFilters filters,List<Integer> seeds,
            Map<String,Double> signals,Set<String> recent,Set<String> recentGames,Set<String> queued,
            String seedTrack) {
        boolean[] allowed=new boolean[games.length];
        for(int i=0;i<games.length;i++) allowed[i]=filters.platforms().contains(games[i].platform);
        double[] values=new double[dims];

        // Game seeds are useful for the first launch, but they must not drown out
        // the tracks the listener actually likes after a while.
        double seedScale=1.0/Math.sqrt(Math.max(1,seeds.size()));
        for(int seed:seeds) if(seed>=0 && seed<games.length) add(values,gameFeatures,seed*dims,seedScale);

        // Implicit signals are capped by total mass. Otherwise a long session adds
        // hundreds of votes and the next batch becomes a copy of the previous one.
        var entries=new ArrayList<Map.Entry<String,Double>>(signals.entrySet());
        entries.removeIf(entry -> !byId.containsKey(entry.getKey()) || !Double.isFinite(entry.getValue()));
        entries.sort(Comparator.comparingDouble((Map.Entry<String,Double> entry) ->
                Math.abs(entry.getValue())).reversed());
        if(entries.size()>60) entries=new ArrayList<>(entries.subList(0,60));
        double signalMass=0;
        for(var entry:entries) signalMass+=Math.abs(entry.getValue());
        double signalScale=3.0/Math.max(3.0,signalMass);
        for(var entry:entries) {
            add(values,songFeatures,byId.get(entry.getKey())*dims,entry.getValue()*signalScale);
        }

        // Explicit likes and dislikes always get a stable budget.
        var likes=new ArrayList<>(filters.taste().likedIds());
        double likeScale=4.0/Math.max(4.0,4.0*likes.size());
        for(String id:likes) {
            Integer track=byId.get(id);
            if(track!=null) add(values,songFeatures,track*dims,4.0*likeScale);
        }
        var rejects=new ArrayList<>(filters.rejected());
        double rejectScale=6.0/Math.max(6.0,4.0*rejects.size());
        for(String id:rejects) {
            Integer track=byId.get(id);
            if(track!=null) add(values,songFeatures,track*dims,-4.0*rejectScale);
        }

        // The current track is a temporary seed: "play more like this" should work
        // even before the listener presses like.
        Integer current=byId.get(seedTrack);
        if(current!=null) add(values,songFeatures,current*dims,1.2);

        int[] query=query(values);
        double unit=(double)scale*scale;
        var candidates=new ArrayList<Candidate>();
        var rng=ThreadLocalRandom.current();
        for(int i=0;i<songs.length;i++) {
            Song s=songs[i];
            Game g=games[s.game];
            if(!allowed[s.game] || queued.contains(s.id) || s.seconds<filters.minSeconds()
                    || filters.rejectedGames().contains(g.key) || filters.rejected().contains(s.id)
                    || filters.taste().likedIds().contains(s.id)) continue;
            int freshness=recent.contains(s.id) ? 2 : recentGames.contains(g.key) ? 1 : 0;
            double repeatPenalty=freshness==2 ? .28 : freshness==1 ? .06 : 0;
            double affinity=score(query,i)/unit;
            // A small jitter only breaks ties.
            double priority=affinity-repeatPenalty+rng.nextGaussian()*.02;
            candidates.add(new Candidate(i,freshness,priority));
        }
        candidates.sort(Comparator.comparingDouble(Candidate::priority).reversed());
        var leaders=new LinkedHashSet<Integer>();
        var systems=new HashSet<String>();
        int leaderLimit=Math.min(filters.platforms().size(),4);
        for(var c:candidates) {
            if(systems.add(games[songs[c.index].game].platform)) leaders.add(c.index);
            if(systems.size()==leaderLimit) break;
        }
        var result=new ArrayList<VizzedCatalog.Track>(40);
        int[] counts=new int[games.length];
        for(int i:leaders) append(i,result,counts);
        for(var c:candidates) {
            if(!leaders.contains(c.index) && counts[songs[c.index].game]<2) append(c.index,result,counts);
            if(result.size()>=40) break;
        }
        return result;
    }

    /** Tracks that sound closest to the given track, strongest first. */
    List<VizzedCatalog.Track> similar(String trackId, RadioService.RadioFilters filters, int limit) {
        Integer seed=byId.get(trackId);
        if(seed==null || limit<=0) return List.of();
        boolean[] allowed=new boolean[games.length];
        for(int i=0;i<games.length;i++) allowed[i]=filters.platforms().contains(games[i].platform);
        int[] query=query(seed);
        double unit=(double)scale*scale;
        var candidates=new ArrayList<Candidate>();
        for(int i=0;i<songs.length;i++) {
            Song s=songs[i];
            if(i==seed || !allowed[s.game] || s.seconds<filters.minSeconds()
                    || filters.rejectedGames().contains(games[s.game].key)
                    || filters.rejected().contains(s.id)) continue;
            double score=score(query,i)/unit;
            if(score<=0) continue;
            candidates.add(new Candidate(i,0,score));
        }
        candidates.sort(Comparator.comparingDouble(Candidate::priority).reversed());
        var result=new ArrayList<VizzedCatalog.Track>(limit);
        var added=new HashSet<Integer>();
        int[] counts=new int[games.length];
        for(var candidate:candidates) {
            if(result.size()>=limit) break;
            if(counts[songs[candidate.index].game]>=3) continue;
            append(candidate.index,result,counts);
            added.add(candidate.index);
        }
        for(var candidate:candidates) {
            if(result.size()>=limit) break;
            if(!added.contains(candidate.index)) append(candidate.index,result,counts);
        }
        return result;
    }
    private void append(int index,List<VizzedCatalog.Track> rows,int[] counts) {
        rows.add(track(index));
        counts[songs[index].game]++;
    }

    private VizzedCatalog.Track track(int index) {
        Song s=songs[index];
        Game g=games[s.game];
        String base=VizzedCatalog.HOST+"/videogames/"+g.platform+"/";
        return new VizzedCatalog.Track(s.id,s.title,g.name,"",g.platform,"",s.seconds,
                base+"music/"+s.path,base+"screenshot/"+Uri.encode(g.name)+"-1.png","");
    }

    /** Searches the downloaded catalogue locally, so browsing does not depend on Vizzed latency. */
    VizzedCatalog.Page search(String query, String platform, String exactGame, int page,
                              boolean gamesOnly) {
        if (page > 1) return new VizzedCatalog.Page(List.of(), 1);
        String selectedPlatform=platform == null ? "" : platform.trim();
        String exact=exactGame == null ? "" : exactGame.trim().toLowerCase(Locale.ROOT);
        String text=query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (exact.isEmpty() && text.isEmpty()) return new VizzedCatalog.Page(List.of(), 1);
        String[] tokens=text.isEmpty() ? new String[0] : text.split("\\s+");
        final int limit=120;
        var result=new ArrayList<VizzedCatalog.Track>(Math.min(limit,40));
        if (!exact.isEmpty()) {
            for (int i=0; i<songs.length && result.size()<limit; i++) {
                String g=gameLower[songs[i].game];
                if (!g.equals(exact)) continue;
                if (!selectedPlatform.isEmpty() && !selectedPlatform.equals(games[songs[i].game].platform)) continue;
                result.add(track(i));
            }
            return new VizzedCatalog.Page(result, 1);
        }
        if (gamesOnly) {
            for (int gi=0; gi<games.length && result.size()<limit; gi++) {
                if (!selectedPlatform.isEmpty() && !selectedPlatform.equals(games[gi].platform)) continue;
                if (firstSong[gi] < 0 || !matches(gameLower[gi], tokens)) continue;
                result.add(track(firstSong[gi]));
            }
            return new VizzedCatalog.Page(result, 1);
        }
        boolean[] used=new boolean[songs.length];
        for (int i=0; i<songs.length && result.size()<limit; i++) {
            Song s=songs[i];
            if (!selectedPlatform.isEmpty() && !selectedPlatform.equals(games[s.game].platform)) continue;
            if (!matchesIgnoreCase(s.title, tokens)) continue;
            used[i]=true;
            result.add(track(i));
        }
        for (int i=0; i<songs.length && result.size()<limit; i++) {
            if (used[i]) continue;
            Song s=songs[i];
            if (!selectedPlatform.isEmpty() && !selectedPlatform.equals(games[s.game].platform)) continue;
            if (!matches(gameLower[s.game], tokens)) continue;
            used[i]=true;
            result.add(track(i));
        }
        return new VizzedCatalog.Page(result, 1);
    }

    private static boolean matches(String lower, String[] tokens) {
        for (String token : tokens) if (!lower.contains(token)) return false;
        return true;
    }

    private static boolean matchesIgnoreCase(String value, String[] tokens) {
        for (String token : tokens) if (!containsIgnoreCase(value, token)) return false;
        return true;
    }

    private static boolean containsIgnoreCase(String value, String lowerNeedle) {
        int length=lowerNeedle.length();
        if (length==0) return true;
        outer:
        for (int i=0; i+length<=value.length(); i++) {
            for (int j=0; j<length; j++) {
                char actual=value.charAt(i+j);
                char expected=lowerNeedle.charAt(j);
                if (actual!=expected && Character.toLowerCase(actual)!=expected) continue outer;
            }
            return true;
        }
        return false;
    }
}
