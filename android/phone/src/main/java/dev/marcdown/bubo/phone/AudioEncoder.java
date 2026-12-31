package dev.marcdown.bubo.phone;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Wire;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import org.json.JSONArray;
import org.json.JSONObject;

/** AAC of 48 kHz stereo sound, with a volume. */
final class AudioEncoder {
    static final int RATE = 48000, FRAME = 4, CHUNK = 1024 * FRAME;
    private static final String AAC_LC_48K_STEREO = "EZA=";
    /** Android's AAC encoder puts 2048 samples of silence before the sound and does not report it. */
    static final long PRIMING_US = 2048 * 1_000_000L / RATE;

    interface Sound { int read(ByteBuffer into, int size); }

    private final MediaCodec codec;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    volatile float volume = 1;

    AudioEncoder() throws IOException {
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2);
        format.setInteger(MediaFormat.KEY_BIT_RATE, 192_000);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        codec.start();
    }

    static JSONObject track() {
        return Wire.message("track", "mime", MediaFormat.MIMETYPE_AUDIO_AAC, "rate", RATE, "channels", 2,
            "csd", new JSONArray().put(AAC_LC_48K_STEREO));
    }

    static long duration(long bytes) { return bytes / FRAME * 1_000_000 / RATE; }

    /** Encodes one chunk. The clock gives its timestamp from its length. */
    void encode(Sound sound, java.util.function.IntToLongFunction clock, Outlet to) {
        int index = codec.dequeueInputBuffer(20_000);
        if (index >= 0) {
            ByteBuffer buffer = codec.getInputBuffer(index);
            int size = sound.read(buffer, Math.min(buffer.capacity(), CHUNK));
            if (size < 0) throw new IllegalStateException("Audio capture ended");
            scale(buffer, size, volume);
            codec.queueInputBuffer(index, 0, size, clock.applyAsLong(size), 0);
        }
        while ((index = codec.dequeueOutputBuffer(info, 0)) >= 0) {
            if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0)
                to.sample(Wire.AUDIO, true, info.presentationTimeUs - PRIMING_US, VideoEncoder.copy(codec.getOutputBuffer(index), info, null));
            codec.releaseOutputBuffer(index, false);
        }
    }

    static void scale(ByteBuffer pcm, int size, float volume) {
        if (volume == 1) return;
        ByteBuffer all = pcm.duplicate().order(ByteOrder.nativeOrder());
        all.position(0).limit(size);
        ShortBuffer samples = all.asShortBuffer();
        for (int i = 0; i < samples.limit(); i++) samples.put(i, (short) (samples.get(i) * volume));
    }

    void release() { codec.release(); }
}
