package app.retroradio;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Caches the small author-playlist file downloaded from GitHub. */
final class PlaylistStore {
    private static final String FILE = "playlists.json";

    private PlaylistStore() {}

    static synchronized String json(Context context) {
        File file = new File(context.getFilesDir(), FILE);
        if (!file.isFile() || file.length() == 0) return "";
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, (int) file.length()));
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            return "";
        }
    }

    static synchronized File temporary(Context context) throws IOException {
        File folder = context.getFilesDir();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create files folder");
        return File.createTempFile("playlists-", ".json", folder);
    }

    static synchronized void commit(Context context, File source) throws IOException {
        File target = new File(context.getFilesDir(), FILE);
        if (target.exists() && !target.delete()) throw new IOException("Cannot replace playlists");
        if (source.renameTo(target)) return;
        try (FileInputStream in = new FileInputStream(source); FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
        }
        if (!source.delete()) source.deleteOnExit();
    }
}
