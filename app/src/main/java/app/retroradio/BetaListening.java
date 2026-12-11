package app.retroradio;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import org.json.JSONException;
import org.json.JSONObject;

/** Observes audible playback in the service, including while the screen is off. */
@UnstableApi
final class BetaListening implements Player.Listener {
    private static final double HALF_LIFE_DAYS = 30;
    private final Player player;
    private final SharedPreferences store;
    private final JSONObject scores = new JSONObject();
    private int revision;
    private String id = "", manual = "";
    private long elapsed, since = -1;
    private boolean invalid, recorded, automaticRepeat;

    BetaListening(Context context, Player player) {
        this.player = player;
        store = context.getSharedPreferences("mega-listening", Context.MODE_PRIVATE);
        for (String key : store.getAll().keySet()) {
            if (!key.startsWith("late:") && !key.startsWith("last:")) updateScore(key);
        }
    }

    JSONObject scores() { return scores; }
    int revision() { return revision; }

    void selected(String id) { manual = id; }

    void manualSkip() {
        if (recorded || invalid || !id.matches("[0-9]{1,12}")) return;
        recorded = true;
        long played = listened();
        long duration = player.getDuration();
        // Pressing next near the end is not a rejection of the track.
        if (duration > 0 && played >= .8 * duration) return;
        long early = duration > 0 ? Math.min(20_000, (long) (.25 * duration)) : 20_000;
        if (played < early) {
            record(0);
        } else {
            String key = "late:" + id;
            store.edit().putInt(key, Math.min(65535, store.getInt(key, 0) + 1))
                    .putLong("last:" + id, System.currentTimeMillis()).apply();
            updateScore(id);
        }
    }

    void explicitDislike() { recorded = true; }

    private void record(int field) {
        if (!id.matches("[0-9]{1,12}")) return;
        long packed = store.getLong(id, 0);
        int shift = field * 16;
        if (((packed >>> shift) & 65535) < 65535) {
            store.edit().putLong(id, packed + (1L << shift))
                    .putLong("last:" + id, System.currentTimeMillis()).apply();
            updateScore(id);
        }
    }

    // Per-track counts: early skips, completions, intentional replays, audible starts.
    private void updateScore(String key) {
        long value = store.getLong(key, 0);
        double weight = Math.min(1.4, .55 * Math.log1p((value >>> 16) & 65535))
                + Math.min(.8, .4 * Math.log1p((value >>> 32) & 65535))
                - Math.min(2, .9 * Math.log1p(value & 65535))
                - Math.min(.6, .25 * Math.log1p(store.getInt("late:" + key, 0)));
        // Tastes change. Counts are cumulative, so apply a decay based on the last
        // time this track was touched. Old preferences fade instead of living forever.
        long last = store.getLong("last:" + key, 0);
        if (last > 0) {
            double days = Math.max(0, (System.currentTimeMillis() - last) / 86_400_000.0);
            weight *= Math.exp(-.6931471805599453 * days / HALF_LIFE_DAYS);
        }
        try {
            if (scores.optDouble(key, 0) != weight) revision++;
            scores.put(key, weight == 0 ? null : Double.valueOf(weight));
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    private long listened() {
        return elapsed + (since < 0 ? 0 : SystemClock.elapsedRealtime() - since);
    }

    private void syncClock() {
        if (player.isPlaying() && since < 0 && !id.isEmpty()) {
            if (elapsed == 0 && !started) {
                started = true;
                if (id.equals(manual) && store.contains(id)) record(2);
                manual = "";
                record(3);
            }
            since = SystemClock.elapsedRealtime();
        } else if (!player.isPlaying() && since >= 0) {
            elapsed = listened();
            since = -1;
        }
    }
    private boolean started;
    @Override public void onIsPlayingChanged(boolean playing) { syncClock(); }

    @Override public void onMediaItemTransition(MediaItem item, int reason) {
        VizzedCatalog.Track track = RadioService.trackOf(item);
        id = track != null && VizzedCatalog.SYSTEMS.contains(track.platform()) ? track.id() : "";
        elapsed = 0;
        since = -1;
        started = false;
        recorded = false;
        automaticRepeat = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT;
        invalid = false;
        syncClock();
    }

    private void complete(long duration) {
        if (!recorded && !invalid && !automaticRepeat && duration > 0 && listened() >= .85 * duration) record(1);
        recorded = true;
    }

    @Override public void onPositionDiscontinuity(Player.PositionInfo old, Player.PositionInfo next, int reason) {
        if (old.mediaItem == null || !id.equals(old.mediaItem.mediaId)) return;
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) complete(old.positionMs);
        if (reason == Player.DISCONTINUITY_REASON_SEEK && old.mediaItemIndex != next.mediaItemIndex && started) manualSkip();
    }

    @Override public void onPlayerError(PlaybackException error) { invalid = true; }
    @Override public void onPlaybackStateChanged(int state) {
        if (state == Player.STATE_ENDED) complete(player.getDuration());
    }
}
