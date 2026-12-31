package dev.marcdown.bubo.phone;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Wire;
import java.io.IOException;
import java.nio.ByteBuffer;
import org.json.JSONObject;

/** H.264 of whatever is drawn on its surface, at a bitrate that follows the network. */
final class VideoEncoder {
    static final int WIDTH = 1920, HEIGHT = 1080, POLL_US = 100_000;
    private static final int LEAST_BITS = 1_500_000, BETTER_AFTER_MS = 15_000;

    final Surface surface;
    private final MediaCodec codec;
    private final int most;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable better = () -> bitrate(this.bits * 5 / 4);
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private byte[] parameters;
    private int bits;
    private boolean closed;

    VideoEncoder(int most, int fps) throws IOException {
        this.most = bits = most;
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bits);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        format.setInteger(MediaFormat.KEY_LATENCY, 1);
        format.setInteger(MediaFormat.KEY_PRIORITY, 0);
        format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        surface = codec.createInputSurface();
        codec.start();
        Log.i("Bubo", "encoder=" + codec.getName() + " hardware=" + codec.getCodecInfo().isHardwareAccelerated());
    }

    static JSONObject track() {
        return Wire.message("track", "mime", MediaFormat.MIMETYPE_VIDEO_AVC, "width", WIDTH, "height", HEIGHT);
    }

    /** Sends the next frame. False when none came in time. */
    boolean drain(Outlet to) {
        int index = codec.dequeueOutputBuffer(info, POLL_US);
        if (index < 0) return index != MediaCodec.INFO_TRY_AGAIN_LATER;
        ByteBuffer data = codec.getOutputBuffer(index);
        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) parameters = copy(data, info, null);
        else if (info.size > 0) {
            boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
            to.sample(Wire.VIDEO, key, info.presentationTimeUs, copy(data, info, key ? parameters : null));
        }
        codec.releaseOutputBuffer(index, false);
        return true;
    }

    static byte[] copy(ByteBuffer data, MediaCodec.BufferInfo info, byte[] before) {
        int start = before == null ? 0 : before.length;
        byte[] bytes = new byte[start + info.size];
        if (before != null) System.arraycopy(before, 0, bytes, 0, start);
        data.position(info.offset).limit(info.offset + info.size);
        data.get(bytes, start, info.size);
        return bytes;
    }

    void restart() { set(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0); }

    void slow() {
        bitrate(bits * 3 / 5);
        restart();
    }

    private void bitrate(int next) {
        bits = Math.max(LEAST_BITS, Math.min(most, next));
        set(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bits);
        main.removeCallbacks(better);
        if (bits < most) main.postDelayed(better, BETTER_AFTER_MS);
    }

    private synchronized void set(String key, int value) {
        if (closed) return;
        Bundle change = new Bundle();
        change.putInt(key, value);
        codec.setParameters(change);
    }

    /** Call before the threads that use the encoder wind down. */
    synchronized void close() {
        closed = true;
        main.removeCallbacks(better);
    }

    void release() { codec.release(); }
}
