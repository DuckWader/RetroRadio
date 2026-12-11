package app.retroradio;

import android.net.Uri;
import android.os.Handler;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheWriter;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Warms the same disk cache that playback reads, one upcoming MP3 at a time. */
@UnstableApi
final class BetaPreloader {
    private final ExecutorService worker = new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1),new ThreadPoolExecutor.DiscardOldestPolicy());
    private final CacheDataSource.Factory source;
    private final Handler main;
    private final Runnable changed;
    private CacheWriter writer;
    private MediaItem next;
    private String status = "";

    BetaPreloader(CacheDataSource.Factory source, Handler main, Runnable changed) {
        this.source = source;
        this.main = main;
        this.changed = changed;
    }

    String status(MediaItem item) { return item != null && item.equals(next) ? status : ""; }

    void prepare(MediaItem item) {
        if (java.util.Objects.equals(next,item)) return;
        if (writer != null) writer.cancel();
        writer = null;
        next = item;
        status = "";
        if (item == null || item.localConfiguration == null) return;
        Uri uri = item.localConfiguration.uri;
        if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) {
            status = "ready";
            return;
        }
        status = "loading";
        CacheWriter task = new CacheWriter(source.createDataSourceForDownloading(),
                new DataSpec(uri),null,null);
        writer = task;
        worker.execute(() -> {
            boolean ok;
            try { task.cache(); ok = true; }
            catch (IOException e) { ok = false; }
            String outcome = ok ? "ready" : "failed";
            main.post(() -> {
                if (writer != task) return;
                status = outcome;
                changed.run();
            });
        });
    }

    void close() { prepare(null); worker.shutdownNow(); }
}
