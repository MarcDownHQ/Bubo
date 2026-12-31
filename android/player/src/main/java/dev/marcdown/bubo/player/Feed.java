package dev.marcdown.bubo.player;

import android.net.Uri;
import android.util.Base64;
import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.container.NalUnitUtil;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.TrackOutput;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import dev.marcdown.bubo.core.Wire;
import org.json.JSONArray;
import org.json.JSONObject;

/** Hands received samples to ExoPlayer as a source it can load from. */
@UnstableApi
final class Feed implements DataSource, Extractor {
    private static final int HEADER = 14, MAX_QUEUED = 64 << 20, OPUS_DELAY = 312;
    private static final byte[] END = new byte[0];
    static final Uri ID = Uri.parse("cast:/live");

    private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
    private final AtomicLong queued = new AtomicLong();
    private final Timeline timeline;
    private final Format video, audio;
    private final byte[] header = new byte[HEADER];
    private byte[] current = END;
    private int offset;
    private boolean ended;
    private TrackOutput videoOut, audioOut;
    private List<byte[]> parameters = List.of();
    private volatile long videoEnd, audioEnd;

    Feed(JSONObject spec) {
        timeline = new Timeline(spec.optBoolean("live"));
        video = format(spec.optJSONObject("video"));
        audio = spec.has("audio") ? format(spec.optJSONObject("audio")) : null;
    }

    boolean add(Wire.Frame frame) {
        if (frame.type == Wire.AUDIO && audio == null) return true;
        if (queued.addAndGet(frame.data.length) > MAX_QUEUED) return false;
        queue.add(ByteBuffer.allocate(HEADER).put((byte) frame.type).put((byte) (frame.key ? 1 : 0))
            .putLong(frame.pts).putInt(frame.data.length).array());
        queue.add(frame.data);
        return true;
    }

    void end() { queue.add(END); }

    long endUs() { return audio == null ? videoEnd : Math.min(videoEnd, audioEnd); }

    long sender(long positionUs) { return timeline.sender(positionUs); }

    static Format format(JSONObject track) {
        String mime = track.optString("mime");
        List<byte[]> csd = new ArrayList<>();
        JSONArray sent = track.optJSONArray("csd");
        for (int i = 0; sent != null && i < sent.length(); i++) csd.add(Base64.decode(sent.optString(i), Base64.DEFAULT));
        int channels = track.optInt("channels", Format.NO_VALUE);
        if (mime.equals(MimeTypes.AUDIO_OPUS) && csd.isEmpty()) csd = opus(channels);
        Format.Builder format = new Format.Builder().setSampleMimeType(mime).setInitializationData(csd)
            .setWidth(track.optInt("width", Format.NO_VALUE)).setHeight(track.optInt("height", Format.NO_VALUE))
            .setRotationDegrees(track.optInt("rotation")).setSampleRate(track.optInt("rate", Format.NO_VALUE))
            .setChannelCount(channels);
        if (track.has("transfer")) format.setColorInfo(new ColorInfo.Builder()
            .setColorSpace(track.optInt("standard", Format.NO_VALUE)).setColorRange(track.optInt("range", Format.NO_VALUE))
            .setColorTransfer(track.optInt("transfer")).build());
        return format.build();
    }

    private static List<byte[]> opus(int channels) {
        byte[] head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).put("OpusHead".getBytes())
            .put((byte) 1).put((byte) channels).putShort((short) OPUS_DELAY).putInt(48000).array();
        return List.of(head, nanos(OPUS_DELAY * 1_000_000_000L / 48000), nanos(80_000_000));
    }

    private static byte[] nanos(long value) {
        return ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(value).array();
    }

    @Override public long open(DataSpec spec) throws IOException {
        if (spec.position != 0) throw new IOException("Stream is sequential");
        return C.LENGTH_UNSET;
    }

    @Override public int read(byte[] target, int at, int length) throws IOException {
        if (length == 0) return 0;
        while (!ended && offset == current.length) {
            try { current = queue.take(); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
            offset = 0;
            ended = current == END;
        }
        if (ended) return C.RESULT_END_OF_INPUT;
        int size = Math.min(length, current.length - offset);
        System.arraycopy(current, offset, target, at, size);
        offset += size;
        return size;
    }

    @Override public Uri getUri() { return ID; }
    @Override public void close() {}
    @Override public void addTransferListener(TransferListener listener) {}
    @Override public boolean sniff(ExtractorInput input) { return true; }
    @Override public void seek(long position, long timeUs) {}
    @Override public void release() {}

    @Override public void init(ExtractorOutput output) {
        videoOut = output.track(0, C.TRACK_TYPE_VIDEO);
        if (audio != null) audioOut = output.track(1, C.TRACK_TYPE_AUDIO);
        output.endTracks();
        output.seekMap(new SeekMap.Unseekable(C.TIME_UNSET));
        if (!learnsFormat()) videoOut.format(video);
        if (audio != null) audioOut.format(audio);
    }

    private boolean learnsFormat() {
        return MimeTypes.VIDEO_H264.equals(video.sampleMimeType) && video.initializationData.isEmpty();
    }

    @Override public int read(ExtractorInput input, PositionHolder seek) throws IOException {
        if (!input.readFully(header, 0, HEADER, true)) return RESULT_END_OF_INPUT;
        ByteBuffer fields = ByteBuffer.wrap(header);
        boolean isVideo = fields.get() == Wire.VIDEO, key = fields.get() != 0;
        long pts = fields.getLong();
        byte[] data = new byte[fields.getInt()];
        input.readFully(data, 0, data.length);
        queued.addAndGet(-data.length);
        if (isVideo && key && learnsFormat()) learn(data);
        long time = timeline.map(pts, isVideo && key);
        if (time == Timeline.DROP) return RESULT_CONTINUE;
        TrackOutput out = isVideo ? videoOut : audioOut;
        out.sampleData(new androidx.media3.common.util.ParsableByteArray(data), data.length);
        out.sampleMetadata(time, key || !isVideo ? C.BUFFER_FLAG_KEY_FRAME : 0, data.length, 0, null);
        if (isVideo) videoEnd = Math.max(videoEnd, time); else audioEnd = Math.max(audioEnd, time);
        return RESULT_CONTINUE;
    }

    private void learn(byte[] data) {
        List<byte[]> now = H264.parameters(data);
        if (now.isEmpty() || H264.same(now, parameters)) return;
        parameters = now;
        byte[] sps = now.get(0);
        NalUnitUtil.SpsData size = NalUnitUtil.parseSpsNalUnit(sps, 4, sps.length);
        videoOut.format(video.buildUpon().setInitializationData(now).setWidth(size.width).setHeight(size.height).build());
    }
}
