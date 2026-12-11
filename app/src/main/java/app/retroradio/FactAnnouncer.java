package app.retroradio;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Handler;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import androidx.core.content.ContextCompat;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Plans one interlude against the actual next media item. Playback never waits for the network. */
@UnstableApi
final class FactAnnouncer implements Player.Listener {
    private final Context context;
    private final Player player;
    private final Handler main;
    private final Runnable changed;
    private final ExecutorService worker = new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1),new ThreadPoolExecutor.DiscardOldestPolicy());
    private final LinkedHashMap<String,List<GameFacts.Fact>> cache = new LinkedHashMap<>(16,.75f,true);
    private final LinkedHashSet<String> heard = new LinkedHashSet<>();
    private final SharedPreferences prefs;
    private final AudioManager audio;
    private TextToSpeech voice;
    private String language, counted = "", status = "", utterance = "";
    private MediaItem target;
    private GameFacts.Fact fact, fallback;
    private long planVersion, engineVersion;
    private boolean enabled, ready, initializing, focused, receiverRegistered, closed;
    private int tracksUntilFact = interval();
    private final Runnable timeout = () -> cancel(true);
    private final AudioManager.OnAudioFocusChangeListener focus = change -> {
        if (change < 0) cancel(false);
    };
    private final BroadcastReceiver unplug = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { cancel(false); }
    };

    FactAnnouncer(Context context, Player player, Handler main, Runnable changed) {
        this.context = context;
        this.player = player;
        this.main = main;
        this.changed = changed;
        audio = context.getSystemService(AudioManager.class);
        prefs = context.getSharedPreferences("radio-facts", Context.MODE_PRIVATE);
        try {
            JSONArray rows = new JSONArray(prefs.getString("heard","[]"));
            for (int i=0; i<rows.length(); i++) heard.add(rows.getString(i));
        } catch (JSONException ignored) {}
    }

    private static int interval() { return ThreadLocalRandom.current().nextInt(3,5); }
    boolean active() { return !utterance.isEmpty(); }

    Object entry() throws JSONException {
        if (target == null) return JSONObject.NULL;
        int slot = active() ? player.getCurrentMediaItemIndex() : player.getNextMediaItemIndex();
        if (slot == C.INDEX_UNSET || !target.equals(player.getMediaItemAt(slot))) return JSONObject.NULL;
        String state = fact != null && !ready && !initializing ? "voiceUnavailable" : status;
        return new JSONObject().put("slot",slot).put("trackId",target.mediaId).put("status",state)
                .put("text",fact == null ? "" : fact.text()).put("active",active());
    }

    void configure(boolean on, String lang) {
        if (on == enabled && lang.equals(language) && (!on || ready || initializing)) return;
        boolean newSettings = on != enabled || !lang.equals(language);
        enabled = on;
        language = lang;
        ready = false;
        if (newSettings) {
            cancel(true);
            clearPlan();
            counted = "";
            tracksUntilFact = interval();
        }
        initializing = on;
        if (voice != null) { voice.shutdown(); voice = null; }
        long epoch = ++engineVersion;
        if (!on) return;
        voice = new TextToSpeech(context, result -> main.post(() -> {
            if (closed || epoch != engineVersion || voice == null) return;
            initializing = false;
            if (result == TextToSpeech.SUCCESS) {
                ready = voice.setLanguage(Locale.forLanguageTag(lang)) >= TextToSpeech.LANG_AVAILABLE;
                voice.setAudioAttributes(new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());
                voice.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { main.post(() -> started(id)); }
                    @Override public void onDone(String id) { main.post(() -> finished(id)); }
                    @Override public void onError(String id) { main.post(() -> finished(id)); }
                });
            }
            Log.i("RetroRadioFacts", "System voice ready for " + lang + ": " + ready);
            update();
            changed.run();
        }));
    }

    private void started(String id) {
        if (!id.equals(utterance) || fact == null) return;
        tracksUntilFact = interval() - 1;
        heard.add(fact.key());
        if (heard.size() > 128) heard.remove(heard.iterator().next());
        prefs.edit().putString("heard",new JSONArray(heard).toString()).apply();
        Log.i("RetroRadioFacts","Speaking intro for track " + target.mediaId);
        changed.run();
    }

    private void finished(String id) {
        if (id.equals(utterance)) cancel(true);
    }

    private void clearPlan() {
        planVersion++;
        target = null;
        fact = null;
        fallback = null;
        status = "";
    }

    @SuppressWarnings("deprecation")
    void cancel(boolean resume) {
        if (!active()) return;
        utterance = "";
        clearPlan();
        main.removeCallbacks(timeout);
        if (voice != null) voice.stop();
        if (focused) { focused = false; audio.abandonAudioFocus(focus); }
        if (receiverRegistered) { context.unregisterReceiver(unplug); receiverRegistered = false; }
        if (resume && !closed) player.play();
        changed.run();
    }

    private void select(List<GameFacts.Fact> facts) {
        if (fact != null) return;
        var choices = new ArrayList<>(facts);
        choices.removeIf(f -> heard.contains(f.key()));
        if (!choices.isEmpty()) fact = choices.get(ThreadLocalRandom.current().nextInt(choices.size()));
        status = fact == null ? "missing" : "ready";
    }

    private void plan(MediaItem next) {
        if (java.util.Objects.equals(next,target)) return;
        clearPlan();
        VizzedCatalog.Track track = RadioService.trackOf(next);
        if (!GameFacts.supported(track)) return;
        target = next;
        String lang = language, key = lang + "|" + track.gameKey();
        List<GameFacts.Fact> cached = cache.get(key);
        if (cached != null) { select(cached); return; }
        status = "loading";
        long version = planVersion;
        worker.execute(() -> {
            List<GameFacts.Fact> result;
            try {
                result = GameFacts.lookup(track,lang,basic -> main.post(() -> {
                    if (!closed && version == planVersion && !heard.contains(basic.key())) {
                        fallback = basic;
                    }
                }));
            } catch (Exception e) {
                Log.w("RetroRadioFacts","Lookup failed for " + track.game(),e);
                result = null;
            }
            List<GameFacts.Fact> rows = result;
            main.post(() -> {
                if (closed) return;
                if (rows != null) {
                    cache.put(key,rows);
                    if (cache.size()>16) cache.remove(cache.keySet().iterator().next());
                }
                if (version != planVersion) return;
                if (rows != null) select(rows);
                else if (fallback != null) select(List.of(fallback));
                else if (fact == null) status = "network";
                changed.run();
            });
        });
    }

    @SuppressWarnings("deprecation")
    private void speak() {
        utterance = "fact-" + planVersion;
        status = "speaking";
        player.pause();
        focused = audio.requestAudioFocus(focus,AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if (!focused) { cancel(true); return; }
        ContextCompat.registerReceiver(context,unplug,new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED);
        receiverRegistered = true;
        main.postDelayed(timeout,20000);
        if (voice.speak(fact.text(),TextToSpeech.QUEUE_FLUSH,null,utterance) == TextToSpeech.ERROR) cancel(true);
        else changed.run();
    }

    @Override public void onMediaItemTransition(MediaItem item, int reason) {
        if (active()) cancel(item != null);
    }

    @Override public void onEvents(Player p, Player.Events events) { update(); }

    private void update() {
        if (!enabled || closed || active()) return;
        MediaItem current = player.getCurrentMediaItem();
        if (current == null) { counted = ""; clearPlan(); return; }
        if (!current.mediaId.equals(counted)) {
            if (!player.getPlayWhenReady() || player.getPlaybackState() == Player.STATE_ENDED) {
                if (!current.equals(target)) clearPlan();
                return;
            }
            counted = current.mediaId;
            if (current.equals(target) && fact == null) fact = fallback;
            if (current.equals(target) && ready && fact != null && player.getCurrentPosition() < 1000) {
                speak();
                return;
            }
            if (tracksUntilFact > 0) tracksUntilFact--;
        }
        int next = player.getNextMediaItemIndex();
        plan(tracksUntilFact == 0 && next != C.INDEX_UNSET && next != player.getCurrentMediaItemIndex()
                ? player.getMediaItemAt(next) : null);
    }

    void close() {
        closed = true;
        cancel(false);
        clearPlan();
        if (voice != null) voice.shutdown();
        worker.shutdownNow();
    }
}
