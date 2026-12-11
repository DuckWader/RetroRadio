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
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Immutable sound index shared by the browser feed and the background playback service. */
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
    private final Map<String,Integer> byId = new HashMap<>();
    private final ByteBuffer gameMatches, neighbors;
    private final int gameWidth, trackWidth, stride;

    BetaRadio(DataInputStream in) throws IOException {
        if (in.readInt() != 1) throw new IOException("Unknown beta catalogue format");
        games = new Game[in.readInt()];
        songs = new Song[in.readInt()];
        gameWidth = in.readInt();
        trackWidth = in.readInt();
        stride = in.readInt();
        for (int i=0; i<games.length; i++) {
            String name=string(in), platform=string(in);
            games[i]=new Game(name, platform, platform+"|"+name.trim().toLowerCase(Locale.ROOT));
        }
        for (int i=0; i<songs.length; i++) {
            songs[i]=new Song(string(in),string(in),in.readInt(),in.readInt(),string(in));
            byId.put(songs[i].id,i);
        }
        gameMatches=buffer(in,games.length*gameWidth*stride);
        neighbors=buffer(in,songs.length*trackWidth*stride);
    }
    private static ByteBuffer buffer(DataInputStream in,int bytes) throws IOException {
        byte[] raw=new byte[bytes];
        in.readFully(raw);
        return ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
    }
    private static String string(DataInputStream in) throws IOException {
        byte[] text=new byte[in.readInt()];
        in.readFully(text);
        return new String(text,StandardCharsets.UTF_8);
    }
    private int index(ByteBuffer source,int offset) {
        return stride==2 ? source.getShort(offset*2)&0xffff : source.getInt(offset*4);
    }

    /**
     * Adds an item-to-item vote. The track that produced the vote is skipped: a liked
     * track should pull its neighbours, not itself. Already liked tracks are filtered
     * from the candidate list later, but signals may also come from implicit playback.
     */
    private void vote(double[] scores,boolean[] allowed,ByteBuffer table,int row,int width,double weight,int source) {
        int start=row*width, count=0, rank=0;
        for(int i=start;i<start+width;i++) {
            int track=index(table,i);
            if(track!=source && allowed[songs[track].game]) count++;
        }
        if(count==0) return;
        for(int i=start;i<start+width;i++) {
            int track=index(table,i);
            if(track==source || !allowed[songs[track].game]) continue;
            scores[track]+=weight*(1.0-(double)rank++/count);
        }
    }

    List<VizzedCatalog.Track> batch(RadioService.RadioFilters filters,List<Integer> seeds,
            Map<String,Double> signals,Set<String> recent,Set<String> recentGames,Set<String> queued,
            String seedTrack) {
        boolean[] allowed=new boolean[games.length];
        for(int i=0;i<games.length;i++) allowed[i]=filters.platforms().contains(games[i].platform);
        double[] scores=new double[songs.length];

        // Game seeds are useful for the first launch, but they must not drown out
        // the tracks the listener actually likes after a while.
        double seedScale=1.0/Math.sqrt(Math.max(1,seeds.size()));
        for(int seed:seeds) if(seed>=0 && seed<games.length) {
            vote(scores,allowed,gameMatches,seed,gameWidth,seedScale,-1);
        }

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
            int track=byId.get(entry.getKey());
            vote(scores,allowed,neighbors,track,trackWidth,entry.getValue()*signalScale,track);
        }

        // Explicit likes and dislikes always get a stable budget.
        var likes=new ArrayList<>(filters.taste().likedIds());
        double likeScale=4.0/Math.max(4.0,4.0*likes.size());
        for(String id:likes) {
            Integer track=byId.get(id);
            if(track!=null) vote(scores,allowed,neighbors,track,trackWidth,4.0*likeScale,track);
        }
        var rejects=new ArrayList<>(filters.rejected());
        double rejectScale=6.0/Math.max(6.0,4.0*rejects.size());
        for(String id:rejects) {
            Integer track=byId.get(id);
            if(track!=null) vote(scores,allowed,neighbors,track,trackWidth,-4.0*rejectScale,track);
        }

        // The current track is a temporary seed: "play more like this" should work
        // even before the listener presses like.
        Integer current=byId.get(seedTrack);
        if(current!=null) {
            vote(scores,allowed,neighbors,current,trackWidth,1.2,current);
        }

        var candidates=new ArrayList<Candidate>();
        var rng=ThreadLocalRandom.current();
        for(int i=0;i<songs.length;i++) {
            Song s=songs[i];
            Game g=games[s.game];
            if(!allowed[s.game] || queued.contains(s.id) || s.seconds<filters.minSeconds()
                    || filters.rejectedGames().contains(g.key) || filters.rejected().contains(s.id)
                    || filters.taste().likedIds().contains(s.id)) continue;
            int freshness=recent.contains(s.id) ? 2 : recentGames.contains(g.key) ? 1 : 0;
            double repeatPenalty=freshness==2 ? .75 : freshness==1 ? .15 : 0;
            double affinity=Math.copySign(Math.log1p(Math.abs(scores[i])),scores[i]);
            // A small jitter only breaks ties. The old 0..1.4 noise was larger than
            // most affinity values and made the whole batch effectively random.
            double priority=affinity-repeatPenalty+rng.nextGaussian()*.08;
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
        double[] scores=new double[songs.length];
        vote(scores,allowed,neighbors,seed,trackWidth,1.0,seed);
        var candidates=new ArrayList<Candidate>();
        for(int i=0;i<songs.length;i++) {
            Song s=songs[i];
            if(i==seed || !allowed[s.game] || s.seconds<filters.minSeconds()
                    || filters.rejectedGames().contains(games[s.game].key)
                    || filters.rejected().contains(s.id)) continue;
            double score=scores[i];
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
        Song s=songs[index];
        Game g=games[s.game];
        String base=VizzedCatalog.HOST+"/videogames/"+g.platform+"/";
        rows.add(new VizzedCatalog.Track(s.id,s.title,g.name,"",g.platform,"",s.seconds,
                base+"music/"+s.path,base+"screenshot/"+Uri.encode(g.name)+"-1.png",""));
        counts[s.game]++;
    }
}
