package app.retroradio;

import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheEvictor;
import androidx.media3.datasource.cache.CacheSpan;

import java.util.Comparator;
import java.util.TreeSet;

@UnstableApi
final class RadioCache implements CacheEvictor {
    private static final long MAX_BYTES = 300_000_000L;
    private final TreeSet<CacheSpan> oldestFirst = new TreeSet<>(Comparator
            .comparingLong((CacheSpan span) -> span.lastTouchTimestamp)
            .thenComparing(span -> span.key).thenComparingLong(span -> span.position));
    private long size;
    volatile String playingKey = "";

    @Override public boolean requiresCacheSpanTouches() { return false; }
    @Override public void onCacheInitialized() {}

    @Override public void onStartFile(Cache cache, String key, long position, long length) {
        if (length != C.LENGTH_UNSET) evict(cache, length, key);
    }

    @Override public void onSpanAdded(Cache cache, CacheSpan span) {
        if (oldestFirst.add(span)) size += span.length;
        evict(cache, 0, "");
    }

    @Override public void onSpanRemoved(Cache cache, CacheSpan span) {
        if (oldestFirst.remove(span)) size -= span.length;
    }

    @Override public void onSpanTouched(Cache cache, CacheSpan previous, CacheSpan updated) {
        onSpanRemoved(cache, previous);
        onSpanAdded(cache, updated);
    }

    private void evict(Cache cache, long incoming, String writingKey) {
        while (size + incoming > MAX_BYTES) {
            CacheSpan candidate = null;
            for (CacheSpan span : oldestFirst) {
                if (!span.key.equals(playingKey) && !span.key.equals(writingKey)) {
                    candidate = span;
                    break;
                }
            }
            if (candidate == null) return;
            cache.removeResource(candidate.key);
        }
    }
}
