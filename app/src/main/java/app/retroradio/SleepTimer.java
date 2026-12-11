package app.retroradio;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.SystemClock;

import androidx.media3.common.Player;

final class SleepTimer implements SensorEventListener {
    private static final long FADE_MILLIS = 30_000;
    private static final long MOTION_COOLDOWN_MILLIS = 1_500;
    private static final float MOTION_THRESHOLD = 1.5f;
    private final Handler handler;
    private final Player player;
    private final SensorManager sensors;
    private final Sensor accelerometer;
    private final Runnable expired;
    private final Runnable reset;
    private final Runnable tick = this::update;
    private final float[] baseline = new float[3];
    private boolean hasBaseline;
    private boolean listening;
    private boolean resetOnMotion;
    private long lastMotion;
    private long expiresAt;
    private int minutes;
    private float volumeBeforeFade = -1;

    SleepTimer(Context context, Handler handler, Player player, boolean resetOnMotion, Runnable expired, Runnable reset) {
        this.handler = handler;
        this.player = player;
        this.resetOnMotion = resetOnMotion;
        this.expired = expired;
        this.reset = reset;
        sensors = context.getSystemService(SensorManager.class);
        accelerometer = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
    }

    int minutes() { return minutes; }

    long deadline() {
        return minutes == 0 ? 0 : System.currentTimeMillis() + Math.max(0, expiresAt - SystemClock.elapsedRealtime());
    }

    void start(int minutes) {
        this.minutes = minutes;
        expiresAt = SystemClock.elapsedRealtime() + minutes * 60_000L;
        hasBaseline = false;
        restoreVolume();
        updateSensor();
        schedule();
    }

    void setResetOnMotion(boolean enabled) {
        resetOnMotion = enabled;
        if (!enabled) restoreVolume();
        updateSensor();
        schedule();
    }

    private void updateSensor() {
        boolean needed = minutes > 0 && resetOnMotion && accelerometer != null;
        if (needed && !listening) {
            hasBaseline = false;
            lastMotion = SystemClock.elapsedRealtime() - MOTION_COOLDOWN_MILLIS;
            listening = sensors.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI, handler);
        } else if (!needed && listening) {
            sensors.unregisterListener(this);
            listening = false;
        }
    }

    private void schedule() {
        handler.removeCallbacks(tick);
        if (minutes == 0) return;
        long remaining = expiresAt - SystemClock.elapsedRealtime();
        long delay = resetOnMotion && remaining > FADE_MILLIS ? remaining - FADE_MILLIS
                : resetOnMotion ? Math.min(200, remaining) : remaining;
        handler.postDelayed(tick, Math.max(0, delay));
    }

    private void update() {
        if (minutes == 0) return;
        long remaining = expiresAt - SystemClock.elapsedRealtime();
        if (remaining <= 0) {
            player.pause();
            start(0);
            expired.run();
            return;
        }
        if (resetOnMotion && remaining <= FADE_MILLIS) {
            if (volumeBeforeFade < 0) volumeBeforeFade = player.getVolume();
            player.setVolume(volumeBeforeFade * remaining / FADE_MILLIS);
        }
        schedule();
    }

    private void restoreVolume() {
        if (volumeBeforeFade < 0) return;
        float original = volumeBeforeFade;
        volumeBeforeFade = -1;
        player.setVolume(original);
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!listening || minutes == 0) return;
        long now = SystemClock.elapsedRealtime();
        if (now >= expiresAt) return;
        if (!hasBaseline) {
            System.arraycopy(event.values, 0, baseline, 0, baseline.length);
            hasBaseline = true;
            return;
        }
        float distance = 0;
        for (int axis = 0; axis < baseline.length; axis++) {
            float delta = event.values[axis] - baseline[axis];
            distance += delta * delta;
        }
        if (distance < MOTION_THRESHOLD * MOTION_THRESHOLD || now - lastMotion < MOTION_COOLDOWN_MILLIS) return;
        lastMotion = now;
        start(minutes);
        System.arraycopy(event.values, 0, baseline, 0, baseline.length);
        hasBaseline = true;
        reset.run();
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
