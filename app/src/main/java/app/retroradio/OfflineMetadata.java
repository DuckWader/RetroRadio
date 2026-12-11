package app.retroradio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import androidx.media3.common.Metadata;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.metadata.id3.Id3Decoder;
import androidx.media3.extractor.metadata.id3.PrivFrame;

import com.mpatric.mp3agic.AbstractID3v2Tag;
import com.mpatric.mp3agic.ID3v2;
import com.mpatric.mp3agic.ID3v24Frame;
import com.mpatric.mp3agic.ID3v24Tag;
import com.mpatric.mp3agic.ID3v2Frame;
import com.mpatric.mp3agic.ID3v2FrameSet;
import com.mpatric.mp3agic.Mp3File;

import org.json.JSONObject;
import org.jsoup.Jsoup;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

@UnstableApi
final class OfflineMetadata {
    private static final String OWNER = "app.retroradio.vizzed";
    private static final byte[] OWNER_BYTES = (OWNER + "\0").getBytes(StandardCharsets.US_ASCII);
    private static final Pattern LEGACY_ID = Pattern.compile("^(.*?) \\[([0-9]{1,12})]$");
    private static final int MAX_COVER_BYTES = 3 * 1024 * 1024;
    private static final int MAX_TAG_BYTES = 8 * 1024 * 1024;

    private OfflineMetadata() {}

    static void write(Path audio, Path target, VizzedCatalog.Track track) throws IOException {
        try {
            Mp3File mp3 = new Mp3File(audio);
            ID3v2 tags = mp3.getId3v2Tag();
            if (tags == null || tags.getObseleteFormat()) {
                var modern = new ID3v24Tag();
                if (tags != null) copyLegacyTags(tags, modern);
                tags = modern;
                mp3.setId3v2Tag(tags);
            }
            tags.setTitle(track.title());
            if (!AppText.isBlank(track.artist())) tags.setArtist(track.artist());
            if (!AppText.isBlank(track.game())) tags.setAlbum(track.game());
            if (missing(tags.getGrouping()) && !AppText.isBlank(track.platform())) {
                tags.setGrouping(track.platform().toUpperCase(Locale.ROOT));
            }
            if (missing(tags.getAudioSourceUrl())) {
                tags.setAudioSourceUrl(VizzedCatalog.HOST + "/videogamemusic/song.php?id=" + track.id());
            }
            if (missing(tags.getAudiofileUrl())) tags.setAudiofileUrl(track.audio());
            if (tags.getAlbumImage() == null) {
                byte[] picture = fetchCover(track.artwork(), 900);
                if (picture != null) tags.setAlbumImage(picture, "image/jpeg", AbstractID3v2Tag.PICTURETYPE_FRONTCOVER, "");
            }
            long duration = mp3.getLengthInMilliseconds();
            if (duration > 0) {
                tags.clearFrameSet("TLEN");
                addFrame(tags, "TLEN", ("\0" + duration).getBytes(StandardCharsets.US_ASCII));
            }
            addUserText(tags, "Vizzed game ID", track.gameId());
            addUserText(tags, "Vizzed rating", track.rating());
            byte[] info = track.json().put("seconds", duration / 1000).toString().getBytes(StandardCharsets.UTF_8);
            byte[] data = Arrays.copyOf(OWNER_BYTES, OWNER_BYTES.length + info.length);
            System.arraycopy(info, 0, data, OWNER_BYTES.length, info.length);
            var privateFrames = tags.getFrameSets().computeIfAbsent("PRIV", ID3v2FrameSet::new);
            privateFrames.getFrames().removeIf(frame -> frame.getDataLength() >= OWNER_BYTES.length
                    && Arrays.equals(Arrays.copyOf(frame.getData(), OWNER_BYTES.length), OWNER_BYTES));
            addFrame(tags, "PRIV", data);
            mp3.save(target.toString());
        } catch (Exception error) {
            throw new IOException("Could not write MP3 tags", error);
        }
    }

    private static void addUserText(ID3v2 tags, String name, String value) {
        if (AppText.isBlank(value)) return;
        addFrame(tags, "TXXX", ("\0" + name + "\0" + value).getBytes(StandardCharsets.US_ASCII));
    }

    private static void addFrame(ID3v2 tags, String id, byte[] data) {
        tags.getFrameSets().computeIfAbsent(id, ID3v2FrameSet::new)
                .addFrame(tags instanceof ID3v24Tag ? new ID3v24Frame(id, data) : new ID3v2Frame(id, data));
    }

    private static void copyLegacyTags(ID3v2 old, ID3v24Tag modern) {
        modern.setTrack(old.getTrack());
        modern.setArtist(old.getArtist());
        modern.setAlbum(old.getAlbum());
        modern.setYear(old.getYear());
        modern.setGenre(old.getGenre());
        modern.setComment(old.getComment());
        modern.setLyrics(old.getLyrics());
        modern.setComposer(old.getComposer());
        modern.setAlbumArtist(old.getAlbumArtist());
        modern.setCopyright(old.getCopyright());
        modern.setEncoder(old.getEncoder());
        modern.setGrouping(old.getGrouping());
        byte[] picture = old.getAlbumImage();
        if (picture != null) modern.setAlbumImage(picture, old.getAlbumImageMimeType());
    }

    static byte[] fetchCover(String artwork, int maxEdge) {
        if (!VizzedCatalog.isVizzedUrl(artwork)) return null;
        try {
            byte[] image = Jsoup.connect(artwork).userAgent(VizzedCatalog.USER_AGENT).timeout(6000)
                    .ignoreContentType(true).followRedirects(false).maxBodySize(MAX_COVER_BYTES + 1)
                    .execute().bodyAsBytes();
            return jpeg(image, maxEdge);
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    static VizzedCatalog.Track read(Context context, Uri uri, String name) {
        VizzedCatalog.Track embedded = embeddedTrack(context, uri);
        if (embedded != null) return embedded;
        String stem = name.substring(0, name.lastIndexOf('.'));
        var legacy = LEGACY_ID.matcher(stem);
        String id = localId(uri);
        String title = stem;
        String album = "";
        if (legacy.matches()) {
            id = legacy.group(2);
            title = legacy.group(1);
            int separator = title.indexOf(" - ");
            if (separator > 0) {
                album = title.substring(0, separator);
                title = title.substring(separator + 3);
            }
        }
        var fallback = new VizzedCatalog.Track(id, title, album, "", "", "", 0, "", "", "");
        VizzedCatalog.Track track = retrieve(context, uri, metadata -> {
            String duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            int seconds = duration == null ? 0 : (int) Math.min(Integer.MAX_VALUE, Math.max(0, Long.parseLong(duration) / 1000));
            return new VizzedCatalog.Track(fallback.id(),
                    value(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE), fallback.title()),
                    value(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM), fallback.game()), "", "",
                    value(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST), ""), seconds, "", "", "");
        });
        return track == null ? fallback : track;
    }

    private static VizzedCatalog.Track embeddedTrack(Context context, Uri uri) {
        try (var input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) return null;
            var data = new DataInputStream(input);
            byte[] header = new byte[10];
            data.readFully(header);
            if (header[0] != 'I' || header[1] != 'D' || header[2] != '3') return null;
            int size = 0;
            for (int i = 6; i < 10; i++) {
                if (header[i] < 0) return null;
                size = (size << 7) | header[i];
            }
            if (size > MAX_TAG_BYTES) return null;
            byte[] tag = Arrays.copyOf(header, size + 10);
            data.readFully(tag, 10, size);
            Metadata decoded = new Id3Decoder().decode(tag, tag.length);
            if (decoded != null) for (int i = 0; i < decoded.length(); i++) {
                if (decoded.get(i) instanceof PrivFrame info && OWNER.equals(info.owner)) {
                    return VizzedCatalog.Track.read(new JSONObject(new String(info.privateData, StandardCharsets.UTF_8)));
                }
            }
        } catch (Exception ignored) {
            // Older files may have no RetroRadio tag or may use standard tags only.
        }
        return null;
    }

    static byte[] artwork(Context context, Uri uri) {
        return retrieve(context, uri, metadata -> jpeg(metadata.getEmbeddedPicture(), 480));
    }

    private static <T> T retrieve(Context context, Uri uri, Function<MediaMetadataRetriever, T> reader) {
        var metadata = new MediaMetadataRetriever();
        try {
            metadata.setDataSource(context, uri);
            return reader.apply(metadata);
        } catch (RuntimeException ignored) {
            return null;
        } finally {
            try { metadata.release(); }
            catch (IOException | RuntimeException ignored) {}
        }
    }

    private static byte[] jpeg(byte[] image, int maxEdge) {
        if (image == null || image.length == 0 || image.length > MAX_COVER_BYTES) return null;
        var options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(image, 0, image.length, options);
        int longest = Math.max(options.outWidth, options.outHeight);
        if (longest <= 0) return null;
        options.inSampleSize = Math.max(1, Integer.highestOneBit(longest / maxEdge));
        options.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeByteArray(image, 0, image.length, options);
        if (bitmap == null) return null;
        try {
            var encoded = new ByteArrayOutputStream();
            return bitmap.compress(Bitmap.CompressFormat.JPEG, 90, encoded) ? encoded.toByteArray() : null;
        } finally {
            bitmap.recycle();
        }
    }

    static String localId(Uri uri) {
        return "local-" + UUID.nameUUIDFromBytes(uri.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static boolean missing(String value) { return value == null || AppText.isBlank(value); }

    private static String value(String value, String fallback) { return missing(value) ? fallback : value; }
}
