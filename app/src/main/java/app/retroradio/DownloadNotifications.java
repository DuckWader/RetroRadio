package app.retroradio;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;
import androidx.media3.common.util.UnstableApi;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@UnstableApi
final class DownloadNotifications {
    private static final int ID = 1302;
    private static final String CHANNEL = "track-downloads";
    private static final Locale RUSSIAN = Locale.forLanguageTag("ru-RU");
    private final Context context;
    private final NotificationManager manager;
    private final PendingIntent openApp;
    private final Map<String, String> queued = new LinkedHashMap<>();
    private String activeId = "";
    private String lastTitle = "";
    private long written;
    private long total;
    private long startedAt;
    private int completed;
    private int failed;

    DownloadNotifications(Context context) {
        this.context = context;
        manager = context.getSystemService(NotificationManager.class);
        updateChannel();
        openApp = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    void enqueue(String id, String title) {
        if (queued.isEmpty()) {
            completed = 0;
            failed = 0;
        }
        queued.put(id, title);
        refresh();
    }

    void update(String id, long written, long total) {
        if (!queued.containsKey(id)) return;
        if (!id.equals(activeId)) {
            activeId = id;
            startedAt = SystemClock.elapsedRealtime();
        } else if (this.written == 0 && written == 0 && total > 0) {
            startedAt = SystemClock.elapsedRealtime();
        }
        this.written = written;
        this.total = total;
        refresh();
    }

    void finish(String id, boolean success) {
        String title = queued.remove(id);
        if (title == null) return;
        lastTitle = title;
        if (success) completed++;
        else failed++;
        if (id.equals(activeId)) activeId = "";
        refresh();
    }

    void refresh() {
        updateChannel();
        if (!manager.areNotificationsEnabled() || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) return;
        if (queued.isEmpty() && completed == 0 && failed == 0) return;
        NotificationCompat.Builder notification = new NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_download).setContentIntent(openApp)
                .setOnlyAlertOnce(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPriority(NotificationCompat.PRIORITY_LOW);
        if (queued.isEmpty()) {
            String title = failed == 0 ? text("Загрузка завершена", "Download complete") : completed == 0
                    ? text("Не удалось скачать", "Download failed")
                    : text("Загрузки завершены с ошибками", "Downloads completed with errors");
            String details = completed + failed == 1 ? lastTitle
                    : text("Скачано ", "Downloaded ") + completed
                    + (failed == 0 ? "" : text(" · Ошибок ", " · Failed ") + failed);
            notification.setContentTitle(title).setContentText(details).setAutoCancel(true);
        } else {
            boolean downloading = !activeId.isEmpty();
            String title = downloading ? queued.get(activeId) : queued.values().iterator().next();
            int waiting = queued.size() - (downloading ? 1 : 0);
            int percent = downloading && total > 0 ? (int) Math.min(100, written * 100d / total) : 0;
            String status = downloading ? progressLabel() : text("Подключение к Vizzed…", "Connecting to Vizzed…");
            if (waiting > 0) status += text(" · В очереди ", " · In queue ") + waiting;
            notification.setContentTitle(text("Загрузки RetroRadio", "RetroRadio downloads") + " · " + queued.size())
                    .setContentText(status).setOngoing(true)
                    .setProgress(100, percent, !downloading || total <= 0)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(title + "\n" + status));
        }
        manager.notify(ID, notification.build());
    }

    void stop() {
        if (!queued.isEmpty()) manager.cancel(ID);
    }

    private String progressLabel() {
        if (written == 0 && total <= 0) return text("Подключение к Vizzed…", "Connecting to Vizzed…");
        if (total > 0 && written >= total) return text("Сохраняем MP3…", "Saving MP3…");
        String label = total > 0 ? megabytes(written) + " / " + megabytes(total) : megabytes(written);
        long elapsed = SystemClock.elapsedRealtime() - startedAt;
        if (total > written && written > 0 && elapsed >= 700) {
            long seconds = Math.max(1, (long) Math.ceil((total - written) * (elapsed / 1000d) / written));
            String unit = text(" с", " s");
            label += " · ≈ " + (seconds < 60 ? seconds + unit : seconds / 60 + text(" мин ", " min ") + seconds % 60 + unit);
        }
        return label;
    }

    private String megabytes(long bytes) {
        boolean russian = "ru".equals(AppText.language(context));
        return String.format(russian ? RUSSIAN : Locale.US, russian ? "%.1f МБ" : "%.1f MB", bytes / 1_000_000d);
    }

    private void updateChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        String name = text("Загрузки RetroRadio", "RetroRadio downloads");
        NotificationChannel current = manager.getNotificationChannel(CHANNEL);
        if (current == null || !name.contentEquals(current.getName())) {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW));
        }
    }

    private String text(String russian, String english) { return AppText.text(context, russian, english); }
}
