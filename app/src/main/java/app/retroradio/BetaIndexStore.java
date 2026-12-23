package app.retroradio;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Stores a downloaded recommendation index. The index and its catalogue are written
 * into a versioned folder first; a small "current" pointer is replaced only after
 * both files are complete, so a half-finished download can never be used.
 */
final class BetaIndexStore {
    private static final String ROOT = "beta-index";
    private static final String POINTER = "current";
    private static final String BIN = "beta-radio.bin";
    private static final String CATALOG = "mega-catalog.json";

    private BetaIndexStore() {}

    static synchronized File bin(Context context) {
        File directory = currentDirectory(context);
        if (directory == null) return null;
        File bin = new File(directory, BIN);
        File catalog = new File(directory, CATALOG);
        return bin.isFile() && bin.length() > 0 && catalog.isFile() && catalog.length() > 0 ? bin : null;
    }

    static synchronized String catalog(Context context) {
        File directory = currentDirectory(context);
        if (directory == null) return "";
        File bin = new File(directory, BIN);
        File file = new File(directory, CATALOG);
        if (!bin.isFile() || bin.length() == 0 || !file.isFile() || file.length() == 0) return "";
        try {
            byte[] bytes = read(file);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException error) {
            return "";
        }
    }

    static synchronized int version(Context context) {
        File pointer = new File(root(context), POINTER);
        if (!pointer.isFile()) return 0;
        try {
            return Integer.parseInt(new String(read(pointer), StandardCharsets.UTF_8).trim());
        } catch (IOException | NumberFormatException error) {
            return 0;
        }
    }

    static synchronized File temporary(Context context, String suffix) throws IOException {
        File root = root(context);
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Cannot create index folder");
        return File.createTempFile("beta-index-", suffix, root);
    }

    static synchronized void commit(Context context, int version, File bin, File catalog) throws IOException {
        if (version <= 0) throw new IOException("Invalid index version");
        File root = root(context);
        File directory = new File(root, Integer.toString(version));
        delete(directory);
        if (!directory.mkdirs()) throw new IOException("Cannot create index folder");
        move(bin, new File(directory, BIN));
        move(catalog, new File(directory, CATALOG));

        File pointer = new File(root, POINTER);
        File temporary = new File(root, POINTER + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temporary)) {
            out.write(Integer.toString(version).getBytes(StandardCharsets.UTF_8));
        }
        move(temporary, pointer);
        cleanup(root, version);
    }

    static synchronized void discard(Context context) {
        File pointer = new File(root(context), POINTER);
        if (pointer.exists() && !pointer.delete()) pointer.deleteOnExit();
    }

    /** Removes unfinished downloads left behind by an interrupted update. */
    static synchronized void clearTemporary(Context context) {
        File[] children = root(context).listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isFile() && child.getName().startsWith("beta-index-")) child.delete();
        }
    }

    private static File currentDirectory(Context context) {
        int version = version(context);
        if (version <= 0) return null;
        File directory = new File(root(context), Integer.toString(version));
        return directory.isDirectory() ? directory : null;
    }

    private static File root(Context context) {
        return new File(context.getFilesDir(), ROOT);
    }

    private static void cleanup(File root, int keep) {
        File[] children = root.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (!child.isDirectory() || child.getName().equals(Integer.toString(keep))) continue;
            if (child.getName().matches("[0-9]+")) delete(child);
        }
    }

    private static void move(File source, File target) throws IOException {
        if (target.exists() && !target.delete()) throw new IOException("Cannot replace index file");
        if (source.renameTo(target)) return;
        try (FileInputStream in = new FileInputStream(source); FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
        }
        if (!source.delete()) source.deleteOnExit();
    }

    private static byte[] read(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, (int) file.length()));
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return out.toByteArray();
        }
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        if (!file.delete() && file.exists()) file.deleteOnExit();
    }
}
