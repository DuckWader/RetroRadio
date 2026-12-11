package app.retroradio;

import android.content.Context;
import android.util.Log;

import androidx.media3.common.util.UnstableApi;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Downloads a newer recommendation index from a GitHub release. It only replaces
 * the current index after both the binary and its catalogue pass a SHA-256 check.
 * Call only from a background thread.
 */
@UnstableApi
final class BetaIndexUpdater {
    private static final String TAG = "RetroRadio";
    private static final long MAX_INDEX_BYTES = 160L * 1024 * 1024;
    private static final int MAX_MANIFEST_BYTES = 128 * 1024;

    private BetaIndexUpdater() {}

    static boolean configured() {
        String url = BuildConfig.BETA_INDEX_URL;
        return url != null && url.startsWith("https://") && !url.contains("OWNER/REPO");
    }

    static boolean update(Context context) {
        if (!configured()) return false;
        try {
            URL manifestUrl = new URL(BuildConfig.BETA_INDEX_URL);
            JSONObject manifest = new JSONObject(readText(context, manifestUrl, MAX_MANIFEST_BYTES));
            int version = manifest.getInt("version");
            if (version <= 0) throw new IOException("Invalid index version");
            if (version <= BetaIndexStore.version(context) && BetaIndexStore.bin(context) != null) return false;

            JSONObject binInfo = manifest.getJSONObject("bin");
            JSONObject catalogInfo = manifest.getJSONObject("catalog");
            File bin = BetaIndexStore.temporary(context, ".bin");
            File catalog = BetaIndexStore.temporary(context, ".json");
            boolean complete = false;
            try {
                download(context, new URL(manifestUrl, binInfo.getString("file")), binInfo, bin);
                download(context, new URL(manifestUrl, catalogInfo.getString("file")), catalogInfo, catalog);
                JSONObject catalogData = new JSONObject(readText(catalog));
                if (catalogData.optJSONArray("games") == null || catalogData.optJSONArray("games").length() == 0) {
                    throw new IOException("Empty recommendation catalogue");
                }
                BetaIndexStore.commit(context, version, bin, catalog);
                complete = true;
            } finally {
                if (!complete) {
                    bin.delete();
                    catalog.delete();
                }
            }
            BetaRadio.invalidate();
            return true;
        } catch (Exception error) {
            Log.w(TAG, "Recommendation index update failed", error);
            return false;
        }
    }

    private static String readText(Context context, URL url, int limit) throws Exception {
        HttpURLConnection connection = IndexTls.open(context, url);
        try {
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + code);
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (out.size() + count > limit) throw new IOException("Manifest is too large");
                    out.write(buffer, 0, count);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String readText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, (int) file.length()));
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void download(Context context, URL url, JSONObject info, File target) throws Exception {
        long expectedSize = info.optLong("size", -1);
        if (expectedSize > MAX_INDEX_BYTES) throw new IOException("Index is too large");
        String expectedHash = info.optString("sha256", "").toLowerCase(Locale.ROOT);
        HttpURLConnection connection = IndexTls.open(context, url);
        try {
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + code);
            long reportedSize = connection.getContentLengthLong();
            if (reportedSize > MAX_INDEX_BYTES) throw new IOException("Index is too large");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long total = 0;
            try (InputStream in = connection.getInputStream();
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_INDEX_BYTES) throw new IOException("Index is too large");
                    digest.update(buffer, 0, count);
                    out.write(buffer, 0, count);
                }
            }
            if (expectedSize >= 0 && total != expectedSize) throw new IOException("Unexpected index size");
            if (!expectedHash.isEmpty() && !expectedHash.equals(hex(digest.digest()))) {
                throw new IOException("Index checksum mismatch");
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) text.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return text.toString();
    }
}
