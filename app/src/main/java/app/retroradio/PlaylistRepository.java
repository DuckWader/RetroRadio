package app.retroradio;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URL;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Device playlists + community API operations. Call from a background thread. */
final class PlaylistRepository {
    private static final String TAG = "RetroRadio";
    private static final int MAX_TITLE = 80;
    private static final int MAX_DESCRIPTION = 500;
    private static final int MAX_AUTHOR = 40;
    private static final int MAX_TRACKS = 500;
    private static final Object LOCK = new Object();

    private final Context context;

    PlaylistRepository(Context context) {
        this.context = context.getApplicationContext();
    }

    private static final class Failure extends Exception {
        final String code;

        Failure(String code) {
            super(code);
            this.code = code;
        }
    }

    JSONObject execute(String op, JSONObject data) {
        synchronized (LOCK) {
            try {
                return switch (op == null ? "" : op) {
                    case "community" -> community();
                    case "mine" -> mineResult(null);
                    case "localCreate" -> localCreate(data);
                    case "rename" -> rename(data);
                    case "describe" -> describe(data);
                    case "trackAdd" -> trackAdd(data);
                    case "trackRemove" -> trackRemove(data);
                    case "trackMove" -> trackMove(data);
                    case "publish" -> publish(data);
                    case "unpublish" -> unpublish(data);
                    case "delete" -> delete(data);
                    case "like" -> like(data);
                    case "report" -> report(data);
                    case "setAuthor" -> setAuthor(data);
                    default -> error("unknown_action");
                };
            } catch (Failure failure) {
                return error(failure.code);
            } catch (PlaylistApi.ApiException error) {
                return error(error.code);
            } catch (JSONException | IOException | RuntimeException error) {
                Log.w(TAG, "Playlist operation failed: " + op, error);
                return error("server");
            }
        }
    }

    private static JSONObject error(String code) {
        JSONObject out = new JSONObject();
        try {
            out.put("error", code);
        } catch (JSONException ignored) {}
        return out;
    }

    private JSONObject mineResult(JSONObject extra) throws JSONException {
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("mine", mineView(PlaylistStore.privatePlaylists(context)));
        out.put("author_name", PlaylistStore.authorName(context));
        if (extra != null) {
            for (var keys = extra.keys(); keys.hasNext(); ) {
                String key = keys.next();
                out.put(key, extra.get(key));
            }
        }
        return out;
    }

    private JSONObject community() throws JSONException {
        try {
            JSONObject response = PlaylistApi.get(context, "list", "device_id",
                    PlaylistStore.deviceId(context));
            JSONArray raw = response.optJSONArray("playlists");
            if (raw == null) throw new PlaylistApi.ApiException("server", 200);
            try {
                PlaylistStore.writePublic(context, raw);
            } catch (IOException error) {
                Log.w(TAG, "Cannot cache community playlists", error);
            }
            syncLocalFromPublic(raw);
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("community", publicView(raw));
            out.put("mine", mineView(PlaylistStore.privatePlaylists(context)));
            out.put("author_name", PlaylistStore.authorName(context));
            return out;
        } catch (PlaylistApi.ApiException error) {
            JSONObject out = error(error.code);
            JSONArray cached = PlaylistStore.publicPlaylists(context);
            if (cached.length() > 0) {
                try {
                    out.put("community", publicView(cached));
                } catch (JSONException ignored) {}
            }
            return out;
        }
    }

    private JSONObject mine() throws JSONException {
        return mineResult(null);
    }

    private JSONObject localCreate(JSONObject data) throws Failure, JSONException, IOException {
        String title = cleanText(text(data, "title", "title"), MAX_TITLE, "title");
        if (title.isEmpty()) throw new Failure("title");
        String description = cleanText(text(data, "description", "description"), MAX_DESCRIPTION, "description");
        JSONArray records = PlaylistStore.privatePlaylists(context);
        String id = "p-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        while (find(records, id) != null) {
            id = "p-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
        JSONObject record = new JSONObject();
        record.put("id", id);
        record.put("title", title);
        record.put("description", description);
        record.put("cover", "");
        record.put("tracks", new JSONArray());
        record.put("is_public", false);
        record.put("author_name", "");
        record.put("like_count", 0);
        record.put("liked", false);
        record.put("updated_at", System.currentTimeMillis());
        boolean trackAdded = false;
        JSONObject trackData = data.optJSONObject("track");
        if (trackData != null) {
            JSONObject normalized = normalizeTrack(trackData);
            JSONArray tracks = new JSONArray();
            tracks.put(normalized);
            record.put("tracks", tracks);
            record.put("cover", deriveCover(tracks));
            trackAdded = true;
        }
        records.put(record);
        PlaylistStore.writePrivate(context, records);
        JSONObject extra = new JSONObject();
        extra.put("created_id", id);
        extra.put("track_added", trackAdded);
        return mineResult(extra);
    }

    private JSONObject setAuthor(JSONObject data) throws Failure, JSONException, IOException, PlaylistApi.ApiException {
        String author = cleanText(text(data, "authorName", "author_name"), MAX_AUTHOR, "author_name");
        JSONObject body = new JSONObject();
        body.put("device_id", PlaylistStore.deviceId(context));
        body.put("author_name", author);
        JSONObject response = PlaylistApi.post(context, "set_author", body, "");
        String saved = response.optString("author_name", author);
        PlaylistStore.setAuthorName(context, saved);

        JSONArray records = PlaylistStore.privatePlaylists(context);
        boolean privateChanged = false;
        Set<String> publicIds = new HashSet<>();
        long updatedAt = response.optLong("updated_at", 0);
        for (int i = 0; i < records.length(); i++) {
            JSONObject record = records.optJSONObject(i);
            if (record == null || !record.optBoolean("is_public", false)) continue;
            publicIds.add(record.optString("id", ""));
            if (!saved.equals(record.optString("author_name", ""))) {
                record.put("author_name", saved);
                privateChanged = true;
            }
            if (updatedAt > 0) {
                record.put("updated_at", updatedAt);
                privateChanged = true;
            }
        }
        if (privateChanged) PlaylistStore.writePrivate(context, records);

        boolean communityChanged = response.optInt("updated_count", 0) > 0;
        if (!publicIds.isEmpty()) {
            JSONArray cached = PlaylistStore.publicPlaylists(context);
            boolean cachedChanged = false;
            for (int i = 0; i < cached.length(); i++) {
                JSONObject item = cached.optJSONObject(i);
                if (item == null || !publicIds.contains(item.optString("id", ""))) continue;
                item.put("author_name", saved);
                if (updatedAt > 0) item.put("updated_at", updatedAt);
                cachedChanged = true;
            }
            if (cachedChanged) {
                try { PlaylistStore.writePublic(context, cached); }
                catch (IOException error) { Log.w(TAG, "Cannot cache playlist author", error); }
            }
        }
        return mineResult(new JSONObject().put("community_changed", communityChanged));
    }

    private JSONObject rename(JSONObject data) throws Failure, JSONException, IOException, PlaylistApi.ApiException {
        String id = text(data, "id", "id");
        if (id.isEmpty()) throw new Failure("id");
        String title = cleanText(text(data, "title", "title"), MAX_TITLE, "title");
        if (title.isEmpty()) throw new Failure("title");
        JSONArray records = PlaylistStore.privatePlaylists(context);
        JSONObject record = find(records, id);
        if (record == null) throw new Failure("not_found");
        boolean isPublic = record.optBoolean("is_public", false);
        if (isPublic) {
            JSONObject body = new JSONObject();
            body.put("id", id);
            body.put("title", title);
            body.put("device_id", PlaylistStore.deviceId(context));
            JSONObject response = PlaylistApi.post(context, "update", body, ownerToken(id));
            applyServerToRecord(record, response.getJSONObject("playlist"));
        } else {
            record.put("title", title);
            record.put("updated_at", System.currentTimeMillis());
        }
        PlaylistStore.writePrivate(context, records);
        return mineResult(new JSONObject().put("community_changed", isPublic));
    }

    private JSONObject describe(JSONObject data) throws Failure, JSONException, IOException, PlaylistApi.ApiException {
        String id = text(data, "id", "id");
        if (id.isEmpty()) throw new Failure("id");
        String description = cleanText(text(data, "description", "description"), MAX_DESCRIPTION, "description");
        JSONArray records = PlaylistStore.privatePlaylists(context);
        JSONObject record = find(records, id);
        if (record == null) throw new Failure("not_found");
        boolean isPublic = record.optBoolean("is_public", false);
        if (isPublic) {
            JSONObject body = new JSONObject();
            body.put("id", id);
            body.put("description", description);
            body.put("device_id", PlaylistStore.deviceId(context));
            JSONObject response = PlaylistApi.post(context, "update", body, ownerToken(id));
            applyServerToRecord(record, response.getJSONObject("playlist"));
        } else {
            record.put("description", description);
            record.put("updated_at", System.currentTimeMillis());
        }
        PlaylistStore.writePrivate(context, records);
        return mineResult(new JSONObject().put("community_changed", isPublic));
    }

    private JSONObject trackAdd(JSONObject data) throws Failure, JSONException, IOException, PlaylistApi.ApiException {
        String id = text(data, "id", "id");
        JSONObject rawTrack = data.optJSONObject("track");
        if (id.isEmpty()) throw new Failure("id");
        if (rawTrack == null) throw new Failure("tracks");
        JSONObject track = normalizeTrack(rawTrack);
        JSONArray records = PlaylistStore.privatePlaylists(context);
        JSONObject record = find(records, id);
        if (record == null) throw new Failure("not_found");
        JSONArray tracks = copyTracks(record);
        String trackId = track.getString("id");
        for (int i = 0; i < tracks.length(); i++) {
            if (trackId.equals(tracks.optJSONObject(i) == null ? "" : tracks.optJSONObject(i).optString("id"))) {
                throw new Failure("duplicate_track");
            }
        }
        if (tracks.length() >= MAX_TRACKS) throw new Failure("limit_tracks");
        boolean isPublic = record.optBoolean("is_public", false);
        if (isPublic && !isPublicTrack(track)) throw new Failure("local_track");
        tracks.put(track);
        if (isPublic) {
            updateRemote(record, tracks);
        } else {
            record.put("tracks", tracks);
            record.put("cover", deriveCover(tracks));
            record.put("updated_at", System.currentTimeMillis());
        }
        PlaylistStore.writePrivate(context, records);
        JSONObject extra = new JSONObject();
        extra.put("community_changed", isPublic);
        extra.put("added_track", track);
        return mineResult(extra);
    }

    private JSONObject trackRemove(JSONObject data) throws Failure, JSONException, IOException, PlaylistApi.ApiException {
        String id = text(data, "id", "id");
        String trackId = text(data, "trackId", "tracks");
        if (id.isEmpty()) throw new Failure("id");
        JSONArray records = PlaylistStore.privatePlaylists(context);
        JSONObject record = find(records, id);
        if (record == null) throw new Failure("not_found");
        JSONArray tracks = copyTracks(record);
        int removeIndex = -1;
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject item = tracks.optJSONObject(i);
            if (item != null && trackId.equals(item.optString("id"))) {
                removeIndex = i;
                break;
            }
        }
        if (removeIndex < 0) throw new Failure("not_found");
        boolean isPublic = record.optBoolean("is_public", false);
        if (isPublic && tracks.length() <= 1) throw new Failure("empty_public");
        JSONArray next = new JSONArray();
        for (int i = 0; i < tracks.length(); i++) {
            if (i != removeIndex) next.put(tracks.get(i));
        }
        if (isPublic) {
            updateRemote(record, next);
        } else {
            record.put("tracks", next);
            record.put("cover", deriveCover(next));
            record.put("updated_at", System.currentTimeMillis());
        }
        PlaylistStore.writePrivate(context, records);
        return mineResult(new JSONObject().put("community_changed", isPublic));
    }

    private JSONObject trackMove(JSONObject data) throws Failure, JSONException, IOException, PlaylistApi.ApiException {
        String id = text(data, "id", "id");
        int index = data.optInt("index", -1);
        int delta = data.optInt("delta", 0);
        JSONArray records = PlaylistStore.privatePlaylists(context);
        JSONObject record = find(records, id);
        if (record == null) throw new Failure("not_found");
        JSONArray tracks = copyTracks(record);
        int target = index + delta;
        if (index < 0 || index >= tracks.length() || delta == 0) throw new Failure("tracks");
        if (target < 0 || target >= tracks.length()) return mineResult(new JSONObject().put("community_changed", false));
        JSONArray reordered = new JSONArray();
        for (int i = 0; i < tracks.length(); i++) {
            if (i == index) continue;
            if (i == target) {
                if (delta > 0) reordered.put(tracks.get(target));
                reordered.put(tracks.get(index));
                if (delta < 0) reordered.put(tracks.get(target));
            } else {
                reordered.put(tracks.get(i));
            }
        }
        boolean isPublic = record.optBoolean("is_public", false);
        if (isPublic) {
            updateRemote(record, reordered);
        } else {
            record.put("tracks", reordered);
            record.put("updated_at", System.currentTimeMillis());
        }
        PlaylistStore.writePrivate(context, records);
        return mineResult(new JSONObject().put("community_changed", isPublic));
    }

    private JSONObject publish(JSONObject data) throws Failure, JSONException, IOException, PlaylistApi.ApiException {
        String id = text(data, "id", "id");
        if (id.isEmpty()) throw new Failure("id");
        boolean hasSuppliedAuthor = data.has("author_name");
        String suppliedAuthor = hasSuppliedAuthor
                ? cleanText(text(data, "author_name", "author_name"), MAX_AUTHOR, "author_name") : "";
        if (hasSuppliedAuthor && suppliedAuthor.isEmpty()) throw new Failure("author_name");
        String author = suppliedAuthor.isEmpty() ? PlaylistStore.authorName(context).trim() : suppliedAuthor;
        if (author.isEmpty()) throw new Failure("author_name");
        JSONArray records = PlaylistStore.privatePlaylists(context);
        JSONObject record = find(records, id);
        if (record == null) throw new Failure("not_found");
        if (record.optBoolean("is_public", false)) {
            return mineResult(new JSONObject().put("community_changed", false));
        }
        String title = cleanText(record.optString("title", ""), MAX_TITLE, "title");
        if (title.isEmpty()) throw new Failure("title");
        String description = cleanText(record.optString("description", ""), MAX_DESCRIPTION, "description");
        JSONArray tracks = prepareTracks(copyTracks(record));
        if (tracks.length() < 1) throw new Failure("empty_public");
        JSONObject body = new JSONObject();
        body.put("device_id", PlaylistStore.deviceId(context));
        body.put("title", title);
        body.put("description", description);
        body.put("author_name", author);
        body.put("cover", deriveCover(tracks));
        body.put("tracks", tracks);
        JSONObject response = PlaylistApi.post(context, "create", body, "");
        JSONObject playlist = response.getJSONObject("playlist");
        String ownerToken = response.optString("owner_token", "");
        String newId = playlist.optString("id", "");
        if (ownerToken.length() < 16 || newId.isEmpty()) throw new Failure("server");
        PlaylistStore.setAuthorName(context, author);
        PlaylistStore.putOwnerToken(context, newId, ownerToken);
        record.put("id", newId);
        applyServerToRecord(record, playlist);
        PlaylistStore.writePrivate(context, records);
        JSONObject extra = new JSONObject();
        extra.put("community_changed", true);
        extra.put("old_id", id);
        extra.put("new_id", newId);
        extra.put("playlist", publicView(playlist, true));
        return mineResult(extra);
    }

    private JSONObject unpublish(JSONObject data) throws Failure, JSONException, IOException, PlaylistApi.ApiException {
        String id = text(data, "id", "id");
        if (id.isEmpty()) throw new Failure("id");
        JSONArray records = PlaylistStore.privatePlaylists(context);
        JSONObject record = find(records, id);
        if (record == null) throw new Failure("not_found");
        if (!record.optBoolean("is_public", false)) {
            return mineResult(new JSONObject().put("community_changed", false));
        }
        String token = ownerToken(id);
        try {
            JSONObject body = new JSONObject();
            body.put("id", id);
            PlaylistApi.post(context, "delete", body, token);
        } catch (PlaylistApi.ApiException error) {
            if (!"not_found".equals(error.code)) throw error;
        }
        PlaylistStore.removeOwnerToken(context, id);
        record.put("is_public", false);
        record.put("author_name", "");
        record.put("like_count", 0);
        record.put("liked", false);
        record.put("updated_at", System.currentTimeMillis());
        PlaylistStore.writePrivate(context, records);
        JSONObject extra = new JSONObject();
        extra.put("community_changed", true);
        extra.put("deleted_id", id);
        return mineResult(extra);
    }

    private JSONObject delete(JSONObject data) throws Failure, JSONException, IOException, PlaylistApi.ApiException {
        String id = text(data, "id", "id");
        if (id.isEmpty()) throw new Failure("id");
        JSONArray records = PlaylistStore.privatePlaylists(context);
        int found = -1;
        JSONObject record = null;
        for (int i = 0; i < records.length(); i++) {
            JSONObject item = records.optJSONObject(i);
            if (item != null && id.equals(item.optString("id"))) {
                found = i;
                record = item;
                break;
            }
        }
        if (record == null) throw new Failure("not_found");
        boolean wasPublic = record.optBoolean("is_public", false);
        if (wasPublic) {
            String token = ownerToken(id);
            try {
                JSONObject body = new JSONObject();
                body.put("id", id);
                PlaylistApi.post(context, "delete", body, token);
            } catch (PlaylistApi.ApiException error) {
                if (!"not_found".equals(error.code)) throw error;
            }
            PlaylistStore.removeOwnerToken(context, id);
        }
        JSONArray next = new JSONArray();
        for (int i = 0; i < records.length(); i++) {
            if (i != found) next.put(records.get(i));
        }
        PlaylistStore.writePrivate(context, next);
        JSONObject extra = new JSONObject();
        extra.put("community_changed", wasPublic);
        extra.put("deleted_id", id);
        return mineResult(extra);
    }

    private JSONObject like(JSONObject data) throws Failure, JSONException, IOException, PlaylistApi.ApiException {
        String id = text(data, "id", "id");
        if (id.isEmpty()) throw new Failure("id");
        boolean liked = data.optBoolean("liked", false);
        JSONObject body = new JSONObject();
        body.put("id", id);
        body.put("device_id", PlaylistStore.deviceId(context));
        body.put("liked", liked);
        JSONObject response = PlaylistApi.post(context, "like", body, "");
        int likeCount = response.optInt("like_count", 0);
        boolean nowLiked = response.optBoolean("liked", liked);
        JSONArray cached = PlaylistStore.publicPlaylists(context);
        boolean cachedChanged = false;
        for (int i = 0; i < cached.length(); i++) {
            JSONObject item = cached.optJSONObject(i);
            if (item != null && id.equals(item.optString("id"))) {
                item.put("liked", nowLiked);
                item.put("like_count", likeCount);
                cachedChanged = true;
            }
        }
        if (cachedChanged) {
            try { PlaylistStore.writePublic(context, cached); }
            catch (IOException error) { Log.w(TAG, "Cannot cache playlist likes", error); }
        }
        JSONArray records = PlaylistStore.privatePlaylists(context);
        JSONObject record = find(records, id);
        if (record != null && record.optBoolean("is_public", false)) {
            record.put("liked", nowLiked);
            record.put("like_count", likeCount);
            try { PlaylistStore.writePrivate(context, records); }
            catch (IOException error) { Log.w(TAG, "Cannot save playlist likes", error); }
        }
        JSONObject extra = new JSONObject();
        extra.put("id", id);
        extra.put("liked", nowLiked);
        extra.put("like_count", likeCount);
        return mineResult(extra);
    }

    private JSONObject report(JSONObject data) throws Failure, JSONException, PlaylistApi.ApiException {
        String id = text(data, "id", "id");
        if (id.isEmpty()) throw new Failure("id");
        String reason = cleanText(text(data, "reason", "reason"), 300, "reason");
        JSONObject body = new JSONObject();
        body.put("id", id);
        body.put("device_id", PlaylistStore.deviceId(context));
        body.put("reason", reason);
        PlaylistApi.post(context, "report", body, "");
        JSONObject out = new JSONObject();
        out.put("ok", true);
        return out;
    }

    private void updateRemote(JSONObject record, JSONArray tracks) throws Failure, JSONException, PlaylistApi.ApiException {
        JSONArray prepared = prepareTracks(tracks);
        if (prepared.length() < 1) throw new Failure("empty_public");
        JSONObject body = new JSONObject();
        body.put("id", record.getString("id"));
        body.put("title", record.optString("title", ""));
        body.put("description", record.optString("description", ""));
        body.put("author_name", record.optString("author_name", ""));
        body.put("cover", deriveCover(prepared));
        body.put("tracks", prepared);
        body.put("device_id", PlaylistStore.deviceId(context));
        JSONObject response = PlaylistApi.post(context, "update", body, ownerToken(record.getString("id")));
        applyServerToRecord(record, response.getJSONObject("playlist"));
    }

    private String ownerToken(String id) throws Failure {
        String token = PlaylistStore.ownerToken(context, id);
        if (token.isEmpty()) throw new Failure("forbidden");
        return token;
    }

    private JSONArray prepareTracks(JSONArray source) throws Failure, JSONException {
        JSONArray result = new JSONArray();
        for (int i = 0; i < source.length(); i++) {
            JSONObject raw = source.optJSONObject(i);
            if (raw == null) throw new Failure("tracks");
            JSONObject track = normalizeTrack(raw);
            if (!isPublicTrack(track)) throw new Failure("local_track");
            String id = track.getString("id");
            for (int j = 0; j < result.length(); j++) {
                JSONObject item = result.optJSONObject(j);
                if (item != null && id.equals(item.optString("id"))) throw new Failure("duplicate_track");
            }
            if (result.length() >= MAX_TRACKS) throw new Failure("limit_tracks");
            result.put(track);
        }
        return result;
    }

    private static JSONArray copyTracks(JSONObject record) throws Failure {
        JSONArray tracks = record.optJSONArray("tracks");
        if (tracks == null) return new JSONArray();
        try {
            return new JSONArray(tracks.toString());
        } catch (JSONException error) {
            throw new Failure("tracks");
        }
    }

    private static JSONObject normalizeTrack(JSONObject raw) throws Failure {
        try {
            return VizzedCatalog.Track.read(raw).json();
        } catch (JSONException | RuntimeException error) {
            throw new Failure("tracks");
        }
    }

    private static boolean isPublicTrack(JSONObject track) {
        String id = track.optString("id", "");
        String audio = track.optString("audio", "");
        if (!id.matches("[0-9]{1,12}") || audio.isEmpty() || audio.length() > 600) return false;
        try {
            return VizzedCatalog.isVizzedUrl(audio)
                    && new URL(audio).getPath().toLowerCase(Locale.ROOT).endsWith(".mp3");
        } catch (Exception error) {
            return false;
        }
    }

    private static String deriveCover(JSONArray tracks) {
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.optJSONObject(i);
            if (track == null) continue;
            String artwork = track.optString("artwork", "");
            if (!artwork.isEmpty()) return artwork;
        }
        return "";
    }

    private void applyServerToRecord(JSONObject record, JSONObject playlist) throws JSONException {
        record.put("title", playlist.optString("title", record.optString("title", "")));
        record.put("description", playlist.optString("description", record.optString("description", "")));
        record.put("cover", playlist.optString("cover", ""));
        record.put("author_name", playlist.optString("author_name", ""));
        record.put("like_count", playlist.optInt("like_count", 0));
        record.put("liked", playlist.optBoolean("liked", false));
        record.put("created_at", playlist.optLong("created_at", record.optLong("created_at", 0)));
        record.put("updated_at", playlist.optLong("updated_at", System.currentTimeMillis()));
        JSONArray tracks = playlist.optJSONArray("tracks");
        if (tracks != null) record.put("tracks", new JSONArray(tracks.toString()));
        record.put("is_public", true);
    }

    private void syncLocalFromPublic(JSONArray publicPlaylists) {
        JSONArray records = PlaylistStore.privatePlaylists(context);
        boolean changed = false;
        for (int i = 0; i < publicPlaylists.length(); i++) {
            JSONObject playlist = publicPlaylists.optJSONObject(i);
            if (playlist == null) continue;
            String id = playlist.optString("id", "");
            JSONObject record = find(records, id);
            if (record == null || !record.optBoolean("is_public", false)) continue;
            try {
                applyServerToRecord(record, playlist);
                changed = true;
            } catch (JSONException ignored) {}
        }
        if (changed) {
            try {
                PlaylistStore.writePrivate(context, records);
            } catch (IOException error) {
                Log.w(TAG, "Cannot sync public playlists", error);
            }
        }
    }

    private JSONArray mineView(JSONArray records) throws JSONException {
        JSONArray out = new JSONArray();
        for (int i = 0; i < records.length(); i++) {
            JSONObject record = records.optJSONObject(i);
            if (record == null) continue;
            JSONObject copy = new JSONObject(record.toString());
            JSONArray tracks = copy.optJSONArray("tracks");
            if (tracks == null) tracks = new JSONArray();
            copy.put("tracks", tracks);
            boolean isPublic = copy.optBoolean("is_public", false);
            copy.put("is_public", isPublic);
            copy.put("track_count", tracks.length());
            copy.put("like_count", isPublic ? copy.optInt("like_count", 0) : 0);
            copy.put("liked", isPublic && copy.optBoolean("liked", false));
            copy.put("description", copy.optString("description", ""));
            copy.put("cover", copy.optString("cover", ""));
            copy.put("author_name", copy.optString("author_name", ""));
            copy.put("updated_at", copy.optLong("updated_at", 0));
            copy.put("mine", true);
            out.put(copy);
        }
        return out;
    }

    private JSONArray publicView(JSONArray source) throws JSONException {
        JSONArray out = new JSONArray();
        for (int i = 0; i < source.length(); i++) {
            JSONObject playlist = source.optJSONObject(i);
            if (playlist != null) out.put(publicView(playlist, PlaylistStore.hasOwnerToken(context, playlist.optString("id", ""))));
        }
        return out;
    }

    private static JSONObject publicView(JSONObject source, boolean mine) throws JSONException {
        JSONObject copy = new JSONObject(source.toString());
        JSONArray tracks = copy.optJSONArray("tracks");
        if (tracks == null) tracks = new JSONArray();
        copy.put("tracks", tracks);
        copy.put("track_count", tracks.length());
        copy.put("like_count", copy.optInt("like_count", 0));
        copy.put("liked", copy.optBoolean("liked", false));
        copy.put("description", copy.optString("description", ""));
        copy.put("cover", copy.optString("cover", ""));
        copy.put("author_name", copy.optString("author_name", ""));
        copy.put("updated_at", copy.optLong("updated_at", 0));
        copy.put("is_public", true);
        copy.put("mine", mine);
        return copy;
    }

    private static JSONObject find(JSONArray records, String id) {
        for (int i = 0; i < records.length(); i++) {
            JSONObject record = records.optJSONObject(i);
            if (record != null && id.equals(record.optString("id", ""))) return record;
        }
        return null;
    }

    private static String text(JSONObject data, String key, String code) throws Failure {
        Object raw = data.opt(key);
        if (raw == null) return "";
        if (!(raw instanceof String value)) throw new Failure(code);
        return value;
    }

    private static String cleanText(String value, int max, String code) throws Failure {
        if (value == null) return "";
        String cleaned = value.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]+", " ").trim();
        if (cleaned.codePointCount(0, cleaned.length()) > max) throw new Failure(code);
        return cleaned;
    }
}
