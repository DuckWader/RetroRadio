package app.retroradio;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Downloads the small author-playlist JSON file. Call only from a background thread. */
final class PlaylistUpdater {
    private static final String TAG = "RetroRadio";
    private static final int MAX_BYTES = 4 * 1024 * 1024;

    private PlaylistUpdater() {}

    static boolean configured() {
        String url = BuildConfig.PLAYLISTS_URL;
        return url != null && url.startsWith("https://") && !url.contains("OWNER/REPO");
    }

    static boolean update(Context context) {
        if (!configured()) return false;
        File temporary = null;
        try {
            HttpURLConnection connection = IndexTls.open(context, new URL(BuildConfig.PLAYLISTS_URL));
            try {
                int code = connection.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + code);
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                try (InputStream in = connection.getInputStream()) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        if (data.size() + count > MAX_BYTES) throw new IOException("Playlists file is too large");
                        data.write(buffer, 0, count);
                    }
                }
                JSONObject parsed = new JSONObject(new String(data.toByteArray(), StandardCharsets.UTF_8));
                JSONArray playlists = parsed.optJSONArray("playlists");
                if (playlists == null) throw new IOException("Missing playlists");
                byte[] bytes = data.toByteArray();
                if (new String(bytes, StandardCharsets.UTF_8).equals(PlaylistStore.json(context))) {
                    return false;
                }
                temporary = PlaylistStore.temporary(context);
                try (FileOutputStream out = new FileOutputStream(temporary)) {
                    out.write(bytes);
                }
                PlaylistStore.commit(context, temporary);
                temporary = null;
                return true;
            } finally {
                connection.disconnect();
            }
        } catch (Exception error) {
            Log.w(TAG, "Playlist update failed", error);
            return false;
        } finally {
            if (temporary != null) temporary.delete();
        }
    }
}
