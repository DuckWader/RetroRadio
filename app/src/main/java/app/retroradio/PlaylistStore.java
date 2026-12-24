package app.retroradio;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Stores private (device-only) playlists, the public community cache, and playlist credentials. */
final class PlaylistStore {
    private static final String TAG = "RetroRadio";
    private static final String PREFS = "retro-playlists";
    private static final String PRIVATE_FILE = "playlists-private.json";
    private static final String PUBLIC_FILE = "playlists-public.json";
    private static final Object LOCK = new Object();

    private PlaylistStore() {}

    static String deviceId(Context context) {
        synchronized (LOCK) {
            SharedPreferences preferences = preferences(context);
            String id = preferences.getString("deviceId", "");
            if (id.matches("[A-Za-z0-9._-]{8,64}")) return id;
            id = UUID.randomUUID().toString();
            preferences.edit().putString("deviceId", id).apply();
            return id;
        }
    }

    static String authorName(Context context) {
        synchronized (LOCK) {
            return preferences(context).getString("authorName", "");
        }
    }

    static void setAuthorName(Context context, String name) {
        synchronized (LOCK) {
            preferences(context).edit().putString("authorName", name == null ? "" : name).apply();
        }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static JSONArray privatePlaylists(Context context) {
        synchronized (LOCK) {
            JSONArray parsed = readArray(context, PRIVATE_FILE);
            return parsed == null ? new JSONArray() : parsed;
        }
    }

    static void writePrivate(Context context, JSONArray playlists) throws IOException {
        synchronized (LOCK) {
            writeArray(context, PRIVATE_FILE, playlists);
        }
    }

    static JSONArray publicPlaylists(Context context) {
        synchronized (LOCK) {
            JSONArray parsed = readArray(context, PUBLIC_FILE);
            return parsed == null ? new JSONArray() : parsed;
        }
    }

    static void writePublic(Context context, JSONArray playlists) throws IOException {
        synchronized (LOCK) {
            writeArray(context, PUBLIC_FILE, playlists);
        }
    }

    static String ownerToken(Context context, String playlistId) {
        synchronized (LOCK) {
            JSONObject tokens = ownerTokens(context);
            String token = tokens.optString(playlistId, "");
            return token.length() >= 16 ? token : "";
        }
    }

    static boolean hasOwnerToken(Context context, String playlistId) {
        return !ownerToken(context, playlistId).isEmpty();
    }

    static void putOwnerToken(Context context, String playlistId, String token) throws IOException {
        synchronized (LOCK) {
            JSONObject tokens = ownerTokens(context);
            try {
                tokens.put(playlistId, token);
            } catch (JSONException error) {
                throw new IOException("Cannot store owner token", error);
            }
            saveOwnerTokens(context, tokens);
        }
    }

    static void removeOwnerToken(Context context, String playlistId) throws IOException {
        synchronized (LOCK) {
            JSONObject tokens = ownerTokens(context);
            tokens.remove(playlistId);
            saveOwnerTokens(context, tokens);
        }
    }

    private static JSONObject ownerTokens(Context context) {
        String raw = preferences(context).getString("ownerTokens", "");
        if (raw.isEmpty()) return new JSONObject();
        try {
            JSONObject parsed = new JSONObject(raw);
            return parsed;
        } catch (JSONException error) {
            Log.w(TAG, "Cannot read playlist tokens", error);
            return new JSONObject();
        }
    }

    private static void saveOwnerTokens(Context context, JSONObject tokens) throws IOException {
        if (!preferences(context).edit().putString("ownerTokens", tokens.toString()).commit()) {
            throw new IOException("Cannot save owner tokens");
        }
    }

    private static JSONArray readArray(Context context, String name) {
        AtomicFile file = new AtomicFile(new File(context.getFilesDir(), name));
        try {
            byte[] bytes = file.readFully();
            if (bytes.length == 0) return new JSONArray();
            return new JSONArray(new String(bytes, StandardCharsets.UTF_8));
        } catch (FileNotFoundException missing) {
            return new JSONArray();
        } catch (IOException | JSONException error) {
            Log.w(TAG, "Cannot read " + name, error);
            return new JSONArray();
        }
    }

    private static void writeArray(Context context, String name, JSONArray array) throws IOException {
        byte[] bytes = array.toString().getBytes(StandardCharsets.UTF_8);
        AtomicFile file = new AtomicFile(new File(context.getFilesDir(), name));
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(bytes);
            file.finishWrite(out);
        } catch (IOException error) {
            if (out != null) file.failWrite(out);
            throw error;
        }
    }
}
