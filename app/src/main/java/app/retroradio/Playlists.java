package app.retroradio;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Validates the downloaded playlist file and converts every entry into a playable track. */
final class Playlists {
    private static final int MAX_PLAYLISTS = 100;
    private static final int MAX_TRACKS = 500;

    private Playlists() {}

    static JSONArray read(Context context) throws JSONException {
        JSONArray result = new JSONArray();
        String raw = PlaylistStore.json(context);
        if (AppText.isBlank(raw)) return result;
        JSONArray source = new JSONObject(raw).optJSONArray("playlists");
        if (source == null) return result;
        for (int i = 0; i < Math.min(source.length(), MAX_PLAYLISTS); i++) {
            JSONObject playlist = source.optJSONObject(i);
            if (playlist == null) continue;
            JSONArray tracks = playlist.optJSONArray("tracks");
            if (tracks == null) continue;
            JSONArray valid = new JSONArray();
            for (int j = 0; j < Math.min(tracks.length(), MAX_TRACKS); j++) {
                JSONObject item = tracks.optJSONObject(j);
                if (item == null) continue;
                try {
                    valid.put(VizzedCatalog.Track.read(item).json());
                } catch (JSONException ignored) {
                    // Skip malformed or expired tracks instead of rejecting the whole playlist.
                }
            }
            if (valid.length() == 0) continue;
            String title = playlist.optString("title").trim();
            result.put(new JSONObject()
                    .put("id", playlist.optString("id", "playlist-" + i))
                    .put("title", title.isEmpty() ? "Подборка" : title)
                    .put("description", playlist.optString("description"))
                    .put("cover", playlist.optString("cover"))
                    .put("tracks", valid));
        }
        return result;
    }
}
