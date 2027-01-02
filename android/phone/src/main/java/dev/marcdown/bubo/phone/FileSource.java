package dev.marcdown.bubo.phone;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.util.Base64;
import java.io.IOException;
import java.nio.ByteBuffer;
import dev.marcdown.bubo.core.Link;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Wire;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Sends a video file's own compressed samples, a few seconds ahead of the TV. */
final class FileSource implements Source {
    private static final long AHEAD_US = 8_000_000;
    private static final int MAX_SAMPLE = 8 << 20;

    private final AssetFileDescriptor file;
    private final MediaExtractor extractor = new MediaExtractor();
    private final int video, audio;
    private final JSONObject spec;
    final long duration;
    final Uri uri;
    private Outlet link;
    private long seek = -1;
    private boolean closed;

    FileSource(Context context, Uri uri) throws IOException {
        this.uri = uri;
        try {
            file = context.getContentResolver().openAssetFileDescriptor(uri, "r");
            if (file == null) throw new Link.Failure("unreadable");
            extractor.setDataSource(file);
            if (extractor.getDrmInitData() != null) throw new Link.Failure("protected");
            video = first("video/");
            audio = first("audio/");
            if (video < 0) throw new Link.Failure("unreadable");
            MediaFormat format = extractor.getTrackFormat(video);
            duration = format.containsKey(MediaFormat.KEY_DURATION) ? format.getLong(MediaFormat.KEY_DURATION) : 0;
            spec = Wire.message("spec", "live", false, "video", describe(format));
            if (audio >= 0) spec.put("audio", describe(extractor.getTrackFormat(audio)));
            extractor.selectTrack(video);
            if (audio >= 0) extractor.selectTrack(audio);
        } catch (Link.Failure e) {
            extractor.release();
            throw e;
        } catch (IOException | SecurityException | IllegalArgumentException | JSONException e) {
            extractor.release();
            throw new Link.Failure("unreadable");
        }
    }

    private int first(String prefix) {
        for (int i = 0; i < extractor.getTrackCount(); i++)
            if (extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME, "").startsWith(prefix)) return i;
        return -1;
    }

    private static JSONObject describe(MediaFormat format) throws JSONException {
        JSONObject track = new JSONObject().put("mime", format.getString(MediaFormat.KEY_MIME));
        String[][] fields = {{MediaFormat.KEY_WIDTH, "width"}, {MediaFormat.KEY_HEIGHT, "height"}, {MediaFormat.KEY_ROTATION, "rotation"},
            {MediaFormat.KEY_SAMPLE_RATE, "rate"}, {MediaFormat.KEY_CHANNEL_COUNT, "channels"}, {MediaFormat.KEY_COLOR_STANDARD, "standard"},
            {MediaFormat.KEY_COLOR_RANGE, "range"}, {MediaFormat.KEY_COLOR_TRANSFER, "transfer"}};
        for (String[] field : fields) if (format.containsKey(field[0])) track.put(field[1], format.getInteger(field[0]));
        JSONArray csd = new JSONArray();
        for (int i = 0; format.containsKey("csd-" + i); i++) {
            ByteBuffer data = format.getByteBuffer("csd-" + i).duplicate();
            byte[] bytes = new byte[data.remaining()];
            data.get(bytes);
            csd.put(Base64.encodeToString(bytes, Base64.NO_WRAP));
        }
        return track.put("csd", csd);
    }

    @Override public JSONObject spec() { return spec; }

    @Override public synchronized void start(Outlet link) {
        this.link = link;
        new Thread(this::run, "file").start();
    }

    @Override public void restart(long pts) { seekTo(pts, false); }

    @Override public void slow() {}

    synchronized void seek(long pts) { seekTo(pts, true); }

    private synchronized void seekTo(long pts, boolean flush) {
        seek = Math.max(0, duration > 0 ? Math.min(duration - 500_000, pts) : pts);
        if (flush) link.seek(seek);
        notifyAll();
    }

    private void run() {
        ByteBuffer buffer = ByteBuffer.allocate(MAX_SAMPLE);
        try {
            while (true) {
                synchronized (this) {
                    if (closed) return;
                    if (seek >= 0) {
                        extractor.seekTo(seek, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                        seek = -1;
                    }
                    int track = extractor.getSampleTrackIndex();
                    if (track < 0) {
                        link.end();
                        while (!closed && seek < 0) wait();
                        continue;
                    }
                    long pts = extractor.getSampleTime();
                    if (pts - link.position() > AHEAD_US) {
                        wait(100);
                        continue;
                    }
                    if ((extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0 || extractor.getSampleSize() > MAX_SAMPLE) {
                        link.stop();
                        return;
                    }
                    buffer.clear();
                    int size = extractor.readSampleData(buffer, 0);
                    byte[] data = new byte[size];
                    buffer.position(0);
                    buffer.get(data);
                    boolean key = (extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                    extractor.advance();
                    link.sample(track == video ? Wire.VIDEO : Wire.AUDIO, key, pts, data);
                }
                if (!link.room(MAX_SAMPLE / 8) && !link.active()) return;
            }
        } catch (InterruptedException | RuntimeException e) {
            link.stop();
        }
    }

    @Override public synchronized void close() {
        closed = true;
        notifyAll();
        extractor.release();
        try { file.close(); } catch (IOException ignored) {}
    }
}
