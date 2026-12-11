package app.retroradio;

import android.util.Base64;
import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

@UnstableApi
final class PcmMeter extends BaseAudioProcessor {
    private static final int WINDOW = 1024;
    private final byte[] ring = new byte[WINDOW];
    private int cursor;
    private int sinceFrame;
    private volatile String frame = "";
    volatile boolean enabled;

    String current() { return frame; }

    @Override protected AudioFormat onConfigure(AudioFormat input) {
        return input.encoding == C.ENCODING_PCM_16BIT ? input : AudioFormat.NOT_SET;
    }

    @Override protected void onFlush() {
        Arrays.fill(ring, (byte) 128);
        cursor = sinceFrame = 0;
        frame = "";
    }

    @Override public void queueInput(ByteBuffer input) {
        int remaining = input.remaining();
        // Media3 can call again with this processor's already-drained output buffer.
        if (remaining == 0) return;
        if (enabled) {
            ByteBuffer pcm = input.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            int channels = inputAudioFormat.channelCount;
            int interval = Math.max(WINDOW, inputAudioFormat.sampleRate / 30);
            while (pcm.remaining() >= channels * 2) {
                int sum = 0;
                for (int channel = 0; channel < channels; channel++) sum += pcm.getShort();
                ring[cursor] = (byte) (((sum / channels) >> 8) + 128);
                cursor = (cursor + 1) % WINDOW;
                if (++sinceFrame >= interval) {
                    byte[] window = new byte[WINDOW];
                    System.arraycopy(ring, cursor, window, 0, WINDOW - cursor);
                    System.arraycopy(ring, 0, window, WINDOW - cursor, cursor);
                    frame = Base64.encodeToString(window, Base64.NO_WRAP);
                    sinceFrame = 0;
                }
            }
        }
        replaceOutputBuffer(remaining).put(input).flip();
    }

}
