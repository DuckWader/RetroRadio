package app.retroradio;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.DocumentsContract;
import android.util.LruCache;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Locale;
import java.util.stream.Collectors;

@UnstableApi
final class Library {
    private static final String DEFAULT_PATH = Environment.DIRECTORY_MUSIC +
            ("preview".equals(BuildConfig.FLAVOR) ? "/RetroRadio Test" : "/RetroRadio");
    private static final String EXTERNAL_DOCUMENTS = "com.android.externalstorage.documents";
    private static final Uri DEFAULT_TREE = DocumentsContract.buildTreeDocumentUri(EXTERNAL_DOCUMENTS, "primary:" + DEFAULT_PATH);
    private static final Set<String> AUDIO_EXTENSIONS = Set.of("mp3", "m4a", "flac", "aac", "wav", "ogg", "opus");

    private final Context context;
    private final SharedPreferences preferences;
    private final ContentResolver resolver;
    private final Map<String, VizzedCatalog.Track> liked = new LinkedHashMap<>();
    private final Map<String, VizzedCatalog.Track> disliked = new LinkedHashMap<>();
    private final Map<String, VizzedCatalog.Track> likedGames = new LinkedHashMap<>();
    private final Map<String, VizzedCatalog.Track> dislikedGames = new LinkedHashMap<>();
    private final Map<String, Download> saved = new LinkedHashMap<>();
    private final Map<Uri, Download> known = new LinkedHashMap<>();
    private Directory directory;
    private volatile Map<String, Uri> artworkFiles = Map.of();
    private final LruCache<Uri, byte[]> artworkCache = new LruCache<>(3 * 1024 * 1024) {
        @Override protected int sizeOf(Uri uri, byte[] image) { return Math.max(1, image.length); }
    };

    record Directory(Uri tree, String label) {
        boolean isDefault() { return tree == null || DEFAULT_TREE.equals(tree); }
        Uri pickerLocation() {
            return tree == null ? defaultPickerLocation() : DocumentsContract.buildDocumentUriUsingTree(tree,
                    DocumentsContract.getTreeDocumentId(tree));
        }
    }
    record Download(VizzedCatalog.Track track, Uri uri, Directory directory) {}
    interface Progress {
        void updated(long written, long total);
    }

    Library(Context context) {
        this.context = context;
        preferences = context.getSharedPreferences("retro-radio", Context.MODE_PRIVATE);
        resolver = context.getContentResolver();
        String tree = preferences.getString("downloadTree", "");
        directory = tree.isEmpty() ? defaultDirectory()
                : new Directory(Uri.parse(tree), preferences.getString("downloadLabel", tree));
        readTracks("liked", liked);
        readTracks("disliked", disliked);
        readGames("likedGames", likedGames);
        readGames("dislikedGames", dislikedGames);
        try {
            JSONArray items = new JSONArray(preferences.getString("saved", "[]"));
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                VizzedCatalog.Track track = VizzedCatalog.Track.read(item);
                Uri uri = Uri.parse(item.getString("local"));
                String storedTree = item.optString("folder");
                if (!"content".equals(uri.getScheme()) && !(storedTree.isEmpty()
                        && "file".equals(uri.getScheme()) && !scopedDownloads() && isLegacyFile(uri))) continue;
                Directory stored = storedTree.isEmpty() ? defaultDirectory() : new Directory(Uri.parse(storedTree), "");
                Download download = new Download(track, uri, stored);
                known.put(uri, download);
                if (java.util.Objects.equals(stored.tree, directory.tree)) saved.put(track.id(), download);
            }
        } catch (JSONException | IOException ignored) {
            // Recover entries read before the malformed record.
        }
        updateArtworkFiles();
    }

    boolean isLiked(String id) { return liked.containsKey(id); }
    boolean sleepResetOnMotion() { return preferences.getBoolean("sleepResetOnMotion", false); }
    void setSleepResetOnMotion(boolean enabled) { preferences.edit().putBoolean("sleepResetOnMotion", enabled).apply(); }
    RadioTaste radioTaste() { return RadioTaste.from(List.copyOf(liked.values()), List.copyOf(likedGames.values())); }
    boolean isDisliked(String id) { return disliked.containsKey(id); }
    boolean isSaved(String id) { return saved.containsKey(id); }
    boolean autoDownload() { return preferences.getBoolean("autoDownload", false); }
    boolean factsEnabled() { return preferences.getBoolean("interestingFacts", true); }
    void setFactsEnabled(boolean enabled) { preferences.edit().putBoolean("interestingFacts", enabled).apply(); }
    boolean filterShort() { return preferences.getBoolean("filterShort", true); }
    int shortSeconds() { return preferences.getInt("shortSeconds", 20); }
    void setShortSeconds(int seconds) { preferences.edit().putInt("shortSeconds", seconds).apply(); }
    void setLanguage(String language) { preferences.edit().putString("language", language).apply(); }
    void setAutoDownload(boolean enabled) { preferences.edit().putBoolean("autoDownload", enabled).apply(); }
    void setFilterShort(boolean enabled) { preferences.edit().putBoolean("filterShort", enabled).apply(); }
    Set<String> rejected() { return Set.copyOf(disliked.keySet()); }
    Set<String> rejectedGames() { return Set.copyOf(dislikedGames.keySet()); }

    boolean toggleGame(VizzedCatalog.Track track, boolean positive) throws JSONException {
        var selected = positive ? likedGames : dislikedGames;
        var opposite = positive ? dislikedGames : likedGames;
        String key = track.gameKey();
        boolean on = selected.remove(key) == null;
        if (on) {
            opposite.remove(key);
            selected.put(key, track);
        }
        preferences.edit().putString("likedGames", VizzedCatalog.toJson(List.copyOf(likedGames.values())).toString())
                .putString("dislikedGames", VizzedCatalog.toJson(List.copyOf(dislikedGames.values())).toString()).apply();
        return on;
    }

    private void readGames(String preference, Map<String, VizzedCatalog.Track> target) {
        Map<String, VizzedCatalog.Track> tracks = new LinkedHashMap<>();
        readTracks(preference, tracks);
        tracks.values().forEach(track -> target.put(track.gameKey(), track));
    }

    Uri localUri(String id) {
        Download download = saved.get(id);
        if (download == null && id.startsWith("local-")) {
            for (Download item : known.values()) if (item.track.id().equals(id)) return item.uri;
        }
        return download == null ? null : download.uri;
    }

    Directory directory() { return directory; }
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.Q)
    private static boolean scopedDownloads() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q; }

    private File legacyFolder() {
        File music = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC);
        if (music == null) music = new File(context.getFilesDir(), Environment.DIRECTORY_MUSIC);
        return new File(music, "RetroRadio");
    }

    private boolean isLegacyFile(Uri uri) throws IOException {
        String path = uri.getPath();
        if (path == null) return false;
        Path folder = legacyFolder().getCanonicalFile().toPath();
        Path file = new File(path).getCanonicalFile().toPath();
        return !file.equals(folder) && file.startsWith(folder);
    }

    private Directory defaultDirectory() {
        return new Directory(null, scopedDownloads() ? DEFAULT_PATH : legacyFolder().getAbsolutePath());
    }
    static Uri defaultPickerLocation() {
        return DocumentsContract.buildDocumentUri(EXTERNAL_DOCUMENTS, "primary:" + DEFAULT_PATH);
    }

    Directory accessibleDefaultDirectory() {
        for (var grant : resolver.getPersistedUriPermissions()) {
            if (DEFAULT_TREE.equals(grant.getUri()) && grant.isReadPermission() && grant.isWritePermission()) {
                return new Directory(DEFAULT_TREE, DEFAULT_PATH);
            }
        }
        return defaultDirectory();
    }

    Directory describe(Uri tree) throws IOException {
        String id = DocumentsContract.getTreeDocumentId(tree);
        Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
        String[] columns = {DocumentsContract.Document.COLUMN_DISPLAY_NAME};
        try (Cursor cursor = resolver.query(doc, columns, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("Folder unavailable");
            String label = id.startsWith("primary:") ? id.substring(8) : cursor.getString(0);
            return new Directory(tree, AppText.isBlank(label) ? cursor.getString(0) : label);
        }
    }

    Map<Uri, Download> knownDownloads() { return Map.copyOf(known); }
    List<VizzedCatalog.Track> savedTracks() { return saved.values().stream().map(Download::track).collect(Collectors.toList()); }

    List<Download> scan(Directory folder, Map<Uri, Download> metadata) throws IOException {
        List<Download> tracks = new ArrayList<>();
        if (folder.tree != null) {
            scanTree(folder, metadata, tracks);
        } else if (scopedDownloads()) {
            Uri media = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            String[] columns = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME};
            try (Cursor cursor = resolver.query(media, columns, MediaStore.Audio.Media.RELATIVE_PATH + " LIKE ? AND "
                    + MediaStore.Audio.Media.IS_PENDING + "=0", new String[]{DEFAULT_PATH + "/%"}, null)) {
                if (cursor == null) throw new IOException("MediaStore unavailable");
                while (cursor.moveToNext()) {
                    Uri uri = android.content.ContentUris.withAppendedId(media, cursor.getLong(0));
                    addFile(tracks, metadata, folder, uri, cursor.getString(1));
                }
            }
        } else {
            Path path = legacyFolder().toPath();
            if (Files.isDirectory(path)) {
                try (var files = Files.walk(path)) {
                    files.filter(Files::isRegularFile).forEach(file -> addFile(tracks, metadata, folder,
                            Uri.fromFile(file.toFile()), file.getFileName().toString()));
                }
            }
        }
        tracks.sort(java.util.Comparator.comparing((Download item) -> item.track.title(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(item -> item.uri.toString()));
        return tracks;
    }

    private void scanTree(Directory folder, Map<Uri, Download> metadata, List<Download> tracks) throws IOException {
        var pending = new ArrayDeque<String>();
        var visited = new HashSet<String>();
        pending.add(DocumentsContract.getTreeDocumentId(folder.tree));
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE};
        while (!pending.isEmpty()) {
            String parent = pending.removeFirst();
            if (!visited.add(parent)) continue;
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(folder.tree, parent);
            try (Cursor cursor = resolver.query(children, columns, null, null, null)) {
                if (cursor == null) throw new IOException("Folder unavailable");
                while (cursor.moveToNext()) {
                    String id = cursor.getString(0);
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))) {
                        pending.addLast(id);
                    } else {
                        addFile(tracks, metadata, folder, DocumentsContract.buildDocumentUriUsingTree(folder.tree, id),
                                cursor.getString(1));
                    }
                }
            }
        }
    }

    private void addFile(List<Download> tracks, Map<Uri, Download> metadata, Directory folder, Uri uri, String name) {
        if (name == null) return;
        String lower = name.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot <= 0 || lower.startsWith("rr-part-") || !AUDIO_EXTENSIONS.contains(lower.substring(dot + 1))) return;
        Download existing = metadata.get(uri);
        if (scopedDownloads() && existing == null && !metadata.isEmpty()) {
            try {
                Uri media = folder.tree == null ? uri : MediaStore.getMediaUri(context, uri);
                if (media != null) {
                    existing = metadata.get(media);
                    if (existing == null && (folder.isDefault() || MediaStore.VOLUME_EXTERNAL_PRIMARY.equals(
                            MediaStore.getVolumeName(media)))) {
                        Uri legacy = android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                android.content.ContentUris.parseId(media));
                        existing = metadata.get(legacy);
                    }
                }
            } catch (IllegalArgumentException | SecurityException ignored) {
                // A document provider need not expose MediaStore IDs.
            }
        }
        if (scopedDownloads() && existing == null && folder.isDefault() && folder.tree != null) {
            for (Download candidate : metadata.values()) {
                if (candidate.directory.tree == null && !candidate.track.audio().isEmpty()
                        && name.equals(filename(candidate.track))) {
                    existing = candidate;
                    break;
                }
            }
        }
        VizzedCatalog.Track track = existing != null && !existing.track.audio().isEmpty()
                ? existing.track : OfflineMetadata.read(context, uri, name);
        tracks.add(new Download(track, uri, folder));
    }

    void selectDirectory(Directory folder, List<Download> tracks) throws JSONException {
        directory = folder;
        known.values().removeIf(item -> sameFolder(item.directory, folder));
        saved.clear();
        for (Download file : tracks) {
            Download item = file;
            if (saved.containsKey(item.track.id())) {
                var track = item.track;
                var duplicate = new VizzedCatalog.Track(OfflineMetadata.localId(item.uri), track.title(), track.game(),
                        track.gameId(), track.platform(), track.artist(), track.seconds(), "", track.artwork(), track.rating());
                item = new Download(duplicate, item.uri, folder);
            }
            known.put(item.uri, item);
            saved.put(item.track.id(), item);
        }
        artworkCache.evictAll();
        updateArtworkFiles();
        preferences.edit().putString("downloadTree", folder.tree == null ? "" : folder.tree.toString())
                .putString("downloadLabel", folder.label).putString("saved", savedJson(known.values()).toString()).apply();
    }

    boolean toggleLike(VizzedCatalog.Track track) throws JSONException {
        boolean on = liked.remove(track.id()) == null;
        if (on) {
            disliked.remove(track.id());
            liked.put(track.id(), track);
        }
        saveReactions();
        return on;
    }

    boolean toggleDislike(VizzedCatalog.Track track) throws JSONException {
        boolean on = disliked.remove(track.id()) == null;
        if (on) {
            liked.remove(track.id());
            disliked.put(track.id(), track);
        }
        saveReactions();
        return on;
    }

    JSONObject snapshot() throws JSONException {
        return new JSONObject().put("liked", VizzedCatalog.toJson(new ArrayList<>(liked.values())))
                .put("disliked", VizzedCatalog.toJson(new ArrayList<>(disliked.values())))
                .put("likedGames", VizzedCatalog.toJson(List.copyOf(likedGames.values())))
                .put("dislikedGames", VizzedCatalog.toJson(List.copyOf(dislikedGames.values())))
                .put("saved", savedJson(saved.values())).put("autoDownload", autoDownload()).put("short", filterShort())
                .put("shortSeconds", shortSeconds()).put("downloadFolder", directory.label)
                .put("customFolder", !directory.isDefault()).put("folderAccess", directory.tree != null);
    }

    void commit(Download download) throws JSONException {
        known.put(download.uri, download);
        if (sameFolder(download.directory, directory)) saved.put(download.track.id(), download);
        updateArtworkFiles();
        preferences.edit().putString("saved", savedJson(known.values()).toString()).apply();
    }

    void forget(String id, Uri uri) throws JSONException {
        Download active = saved.get(id);
        if (active != null && active.uri.equals(uri)) saved.remove(id);
        known.remove(uri);
        updateArtworkFiles();
        preferences.edit().putString("saved", savedJson(known.values()).toString()).apply();
    }

    private static boolean sameFolder(Directory first, Directory second) {
        return (scopedDownloads() && first.isDefault() && second.isDefault()) || Objects.equals(first.tree, second.tree);
    }

    private void updateArtworkFiles() {
        Map<String, Uri> files = new LinkedHashMap<>();
        saved.forEach((id, download) -> files.put(id, download.uri));
        artworkFiles = Map.copyOf(files);
    }

    byte[] artwork(String id) {
        Uri uri = artworkFiles.get(id);
        if (uri == null) return null;
        byte[] image = artworkCache.get(uri);
        if (image == null) {
            image = OfflineMetadata.artwork(context, uri);
            artworkCache.put(uri, image == null ? new byte[0] : image);
        }
        return image == null || image.length == 0 ? null : image;
    }

    void delete(Uri uri) throws IOException {
        if ("file".equals(uri.getScheme())) {
            if (!isLegacyFile(uri)) throw new IOException("Invalid download path");
            Files.deleteIfExists(new File(uri.getPath()).toPath());
        } else if (uri.getPathSegments().contains("document")) {
            if (!DocumentsContract.deleteDocument(resolver, uri)) throw new IOException("Could not delete document");
        } else resolver.delete(uri, null, null);
    }

    private Uri createPending(VizzedCatalog.Track track, Directory destination) throws IOException {
        if (destination.tree != null) {
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(destination.tree,
                    DocumentsContract.getTreeDocumentId(destination.tree));
            return DocumentsContract.createDocument(resolver, parent, "audio/mpeg", "rr-part-" + track.id() + ".mp3");
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.Audio.Media.DISPLAY_NAME, filename(track));
        values.put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg");
        values.put(MediaStore.Audio.Media.TITLE, track.title());
        values.put(MediaStore.Audio.Media.ARTIST, track.artist());
        values.put(MediaStore.Audio.Media.ALBUM, track.game());
        values.put(MediaStore.Audio.Media.RELATIVE_PATH, DEFAULT_PATH);
        values.put(MediaStore.Audio.Media.IS_PENDING, 1);
        return resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values);
    }

    Download write(VizzedCatalog.Track track, Directory destination, DataSource.Factory factory, Progress progress) throws IOException {
        Path raw = Files.createTempFile(context.getCacheDir().toPath(), "rr-download-", ".mp3");
        Path tagged = null;
        try {
            fetchAudio(track, factory, progress, raw);
            tagged = Files.createTempFile(context.getCacheDir().toPath(), "rr-tagged-", ".mp3");
            OfflineMetadata.write(raw, tagged, track);
            return publishFile(track, destination, tagged);
        } finally {
            Files.deleteIfExists(raw);
            if (tagged != null) Files.deleteIfExists(tagged);
        }
    }

    private static void fetchAudio(VizzedCatalog.Track track, DataSource.Factory factory, Progress progress, Path raw) throws IOException {
        DataSource source = factory.createDataSource();
        try {
            long size = source.open(new DataSpec(Uri.parse(track.audio())));
            progress.updated(0, size);
            try (OutputStream out = Files.newOutputStream(raw)) {
                byte[] buffer = new byte[65536];
                long written = 0;
                long lastUpdate = SystemClock.elapsedRealtime();
                int count;
                while ((count = source.read(buffer, 0, buffer.length)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Загрузка остановлена");
                    if (written == 0 && count > 0 && (buffer[0] == '<' || buffer[0] == '{')) {
                        throw new IOException("Vizzed не вернул MP3");
                    }
                    out.write(buffer, 0, count);
                    written += count;
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastUpdate >= 250) {
                        progress.updated(written, size);
                        lastUpdate = now;
                    }
                }
                if (written == 0 || (size >= 0 && written != size)) throw new IOException("MP3 загружен не полностью");
                progress.updated(written, size);
            }
        } finally {
            source.close();
        }
    }

    private Download publishFile(VizzedCatalog.Track track, Directory destination, Path tagged) throws IOException {
        if (destination.tree == null && !scopedDownloads()) return publishLegacyFile(track, destination, tagged);
        Uri uri = createPending(track, destination);
        if (uri == null) throw new IOException("Не удалось создать MP3");
        boolean complete = false;
        try {
            try (OutputStream out = resolver.openOutputStream(uri, "w")) {
                if (out == null) throw new IOException("Не удалось открыть файл");
                Files.copy(tagged, out);
            }
            if (destination.tree == null) {
                ContentValues finished = new ContentValues();
                finished.put(MediaStore.Audio.Media.IS_PENDING, 0);
                if (resolver.update(uri, finished, null, null) != 1) throw new IOException("Не удалось сохранить файл");
            } else {
                Uri renamed = DocumentsContract.renameDocument(resolver, uri, filename(track));
                if (renamed == null) throw new IOException("Could not rename MP3");
                uri = renamed;
            }
            complete = true;
            return new Download(track, uri, destination);
        } finally {
            if (!complete) delete(uri);
        }
    }

    private Download publishLegacyFile(VizzedCatalog.Track track, Directory destination, Path tagged) throws IOException {
        Path folder = Files.createDirectories(legacyFolder().toPath());
        Path pending = Files.createTempFile(folder, "rr-part-", ".mp3");
        try {
            try (OutputStream out = Files.newOutputStream(pending)) {
                Files.copy(tagged, out);
            }
            String name = filename(track);
            for (int copy = 0; ; copy++) {
                Path target = folder.resolve(copy == 0 ? name : name.substring(0, name.length() - 4) + " (" + copy + ").mp3");
                try {
                    Files.move(pending, target);
                    return new Download(track, Uri.fromFile(target.toFile()), destination);
                } catch (FileAlreadyExistsException ignored) {
                    // Keep both files when the same filename is already present.
                }
            }
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    private static String filename(VizzedCatalog.Track track) {
        String name = (track.game() + " - " + track.title()).replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]", "_")
                .replaceAll("^\\p{javaWhitespace}+|\\p{javaWhitespace}+$", "");
        if (name.length() > 100) name = name.substring(0, 100);
        return name + " [" + track.id() + "].mp3";
    }

    private void readTracks(String key, Map<String, VizzedCatalog.Track> output) {
        try {
            JSONArray items = new JSONArray(preferences.getString(key, "[]"));
            for (int i = 0; i < items.length(); i++) {
                VizzedCatalog.Track track = VizzedCatalog.Track.read(items.getJSONObject(i));
                output.put(track.id(), track);
            }
        } catch (JSONException ignored) {
            // A damaged entry need not prevent startup.
        }
    }

    private static JSONArray savedJson(Iterable<Download> downloads) throws JSONException {
        JSONArray items = new JSONArray();
        for (Download download : downloads) {
            items.put(download.track.json().put("local", download.uri.toString())
                    .put("folder", download.directory.tree == null ? "" : download.directory.tree.toString()));
        }
        return items;
    }

    private void saveReactions() throws JSONException {
        preferences.edit().putString("liked", VizzedCatalog.toJson(List.copyOf(liked.values())).toString())
                .putString("disliked", VizzedCatalog.toJson(List.copyOf(disliked.values())).toString()).apply();
    }
}
