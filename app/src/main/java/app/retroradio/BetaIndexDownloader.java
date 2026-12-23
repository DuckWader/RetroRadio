package app.retroradio;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.media3.common.util.UnstableApi;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Downloads the recommendation index on demand. Shows progress in the notification
 * shade and broadcasts status to the WebView so the home and settings screens can
 * draw the same progress bar.
 */
@UnstableApi
final class BetaIndexDownloader {
    private static final String TAG = "RetroRadio";
    private static final int NOTIFICATION_ID = 1303;
    private static final String CHANNEL = "recommendation-index";
    private static final Locale RUSSIAN = Locale.forLanguageTag("ru-RU");
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final List<Listener> listeners = new ArrayList<>();
    private static boolean downloading;
    private static int progress;
    private static long downloadedBytes;
    private static long totalBytes = -1;
    private static String error = "";

    interface Listener { void onIndexStatus(JSONObject status); }

    private BetaIndexDownloader() {}

    static boolean ready(Context context) {
        return BetaIndexStore.version(context) > 0 && BetaIndexStore.bin(context) != null;
    }

    static boolean downloading() { return downloading; }

    static int progress() { return progress; }

    static void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    static void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    static JSONObject status(Context context) throws JSONException {
        JSONObject result = new JSONObject();
        result.put("ready", ready(context));
        result.put("downloading", downloading);
        result.put("progress", progress);
        result.put("downloaded", downloadedBytes);
        result.put("total", totalBytes);
        result.put("error", error);
        return result;
    }

    static void start(Context context) {
        if (downloading) return;
        Context app = context.getApplicationContext();
        downloading = true;
        progress = 0;
        downloadedBytes = 0;
        totalBytes = -1;
        error = "";
        updateChannel(app);
        if (!BetaIndexUpdater.configured()) {
            broadcast(app);
            finish(app, false);
            return;
        }
        broadcast(app);
        showProgress(app);
        Thread worker = new Thread(() -> run(app), "BetaIndexDownloader");
        worker.setDaemon(true);
        worker.start();
    }

    static void refreshNotification(Context context) {
        if (!downloading) return;
        showProgress(context.getApplicationContext());
    }

    private static void run(Context app) {
        try {
            long[] lastReport = {0, -1};
            int[] lastPercent = {-1};
            BetaIndexUpdater.Progress callback = (downloaded, total) -> {
                int percent = total > 0 ? (int) Math.min(99, Math.max(0, downloaded * 100 / total)) : 0;
                long now = SystemClock.elapsedRealtime();
                boolean changed = percent != lastPercent[0] || total != lastReport[1];
                if (!changed && now - lastReport[0] < 500) return;
                lastPercent[0] = percent;
                lastReport[0] = now;
                lastReport[1] = total;
                long capturedDownloaded = downloaded;
                long capturedTotal = total;
                main.post(() -> onProgress(app, capturedDownloaded, capturedTotal, percent));
            };
            BetaIndexUpdater.update(app, callback);
            main.post(() -> finish(app, true));
        } catch (Throwable failure) {
            Log.w(TAG, "Recommendation index download failed", failure);
            main.post(() -> finish(app, false));
        }
    }

    private static void onProgress(Context app, long downloaded, long total, int percent) {
        if (!downloading) return;
        downloadedBytes = downloaded;
        totalBytes = total;
        progress = Math.max(0, Math.min(99, percent));
        updateChannel(app);
        showProgress(app);
        broadcast(app);
    }

    private static void finish(Context app, boolean success) {
        if (!downloading) return;
        downloading = false;
        if (success) {
            progress = 100;
            if (totalBytes > 0) downloadedBytes = totalBytes;
            error = "";
        } else {
            error = "failed";
        }
        updateChannel(app);
        showFinal(app, success);
        broadcast(app);
    }

    private static void broadcast(Context app) {
        JSONObject status;
        try {
            status = status(app);
        } catch (JSONException impossible) {
            return;
        }
        for (Listener listener : new ArrayList<>(listeners)) listener.onIndexStatus(status);
    }

    private static void updateChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        String name = text(context, "База рекомендаций", "Recommendation index");
        NotificationChannel current = manager.getNotificationChannel(CHANNEL);
        if (current == null || !name.contentEquals(current.getName())) {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW));
        }
    }

    private static boolean canNotify(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private static NotificationCompat.Builder base(Context context) {
        PendingIntent openApp = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_download).setContentIntent(openApp)
                .setOnlyAlertOnce(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPriority(NotificationCompat.PRIORITY_LOW);
    }

    private static void showProgress(Context context) {
        if (!canNotify(context)) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        boolean known = totalBytes > 0;
        String detail = known
                ? megabytes(context, downloadedBytes) + " / " + megabytes(context, totalBytes) + " · " + progress + "%"
                : progress > 0 ? progress + "%" : text(context, "Подключение…", "Connecting…");
        NotificationCompat.Builder notification = base(context)
                .setContentTitle(text(context, "Загрузка базы рекомендаций", "Downloading recommendation index"))
                .setContentText(detail).setOngoing(true).setAutoCancel(false)
                .setProgress(100, progress, !known)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(detail));
        manager.notify(NOTIFICATION_ID, notification.build());
    }

    private static void showFinal(Context context, boolean success) {
        if (!canNotify(context)) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        String title = success
                ? text(context, "База рекомендаций загружена", "Recommendation index downloaded")
                : text(context, "Не удалось загрузить базу рекомендаций", "Could not download the recommendation index");
        String detail = success
                ? text(context, "Радио теперь подбирает музыку под слушателя", "Radio now picks music for you")
                : text(context, "Проверьте соединение и попробуйте снова", "Check your connection and try again");
        NotificationCompat.Builder notification = base(context)
                .setContentTitle(title).setContentText(detail).setAutoCancel(true);
        manager.notify(NOTIFICATION_ID, notification.build());
    }

    private static String megabytes(Context context, long bytes) {
        boolean russian = "ru".equals(AppText.language(context));
        return String.format(russian ? RUSSIAN : Locale.US, russian ? "%.1f МБ" : "%.1f MB", bytes / 1_000_000d);
    }

    private static String text(Context context, String russian, String english) {
        return AppText.text(context, russian, english);
    }
}
