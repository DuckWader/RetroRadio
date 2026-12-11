package app.retroradio;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import androidx.media3.common.util.BitmapLoader;
import androidx.media3.common.util.UnstableApi;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;

import java.io.IOException;

@UnstableApi
final class NotificationArtwork implements BitmapLoader {
    private static final String SCHEME = "retroradio-artwork";
    private final Library library;
    private final ListeningExecutorService worker;

    NotificationArtwork(Library library, ListeningExecutorService worker) {
        this.library = library;
        this.worker = worker;
    }

    static Uri localUri(VizzedCatalog.Track track) {
        return new Uri.Builder().scheme(SCHEME).authority("offline").appendPath(track.id())
                .appendQueryParameter("cover", track.artwork()).build();
    }

    @Override public boolean supportsMimeType(String mimeType) { return mimeType.startsWith("image/"); }

    @Override public ListenableFuture<Bitmap> decodeBitmap(byte[] data) {
        return worker.submit(() -> blur(data));
    }

    @Override public ListenableFuture<Bitmap> loadBitmap(Uri uri) {
        return worker.submit(() -> {
            boolean offline = SCHEME.equals(uri.getScheme());
            byte[] picture = offline ? library.artwork(uri.getLastPathSegment()) : null;
            if (picture == null) {
                String cover = offline ? uri.getQueryParameter("cover") : uri.toString();
                if (cover != null) picture = OfflineMetadata.fetchCover(cover, 384);
            }
            return blur(picture);
        });
    }

    private static Bitmap blur(byte[] picture) throws IOException {
        if (picture == null) throw new IOException("No album artwork");
        var options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(picture, 0, picture.length, options);
        int longest = Math.max(options.outWidth, options.outHeight);
        if (longest <= 0) throw new IOException("Invalid album artwork");
        options.inJustDecodeBounds = false;
        options.inSampleSize = Math.max(1, Integer.highestOneBit(longest / 256));
        Bitmap original = BitmapFactory.decodeByteArray(picture, 0, picture.length, options);
        if (original == null) throw new IOException("Invalid album artwork");
        float scale = 24f / Math.max(original.getWidth(), original.getHeight());
        Bitmap small = Bitmap.createScaledBitmap(original, Math.max(1, Math.round(original.getWidth() * scale)),
                Math.max(1, Math.round(original.getHeight() * scale)), true);
        Bitmap background = Bitmap.createScaledBitmap(small, small.getWidth() * 10, small.getHeight() * 10, true);
        if (small != original) original.recycle();
        small.recycle();
        return background;
    }
}
