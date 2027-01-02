package dev.marcdown.bubo.phone;

import dev.marcdown.bubo.core.Wire;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** A live cast cut into low-latency HLS: a rolling window of segments, each made of short parts. */
final class Hls {
    static final long PART_US = 200_000, SEGMENT_US = 2_000_000, FIRST_US = 500_000;
    private static final int KEPT = 20;
    private static final long WAIT_MS = 5_000;

    private record Part(long id, boolean key, long length, byte[] data) {}

    private static final class Segment {
        final List<Part> parts = new ArrayList<>();
        final long id, start, date;
        final int header;
        long length = -1;

        Segment(long id, long start, long date, int header) {
            this.id = id;
            this.start = start;
            this.date = date;
            this.header = header;
        }
    }

    final JSONObject spec;
    private final Deque<Segment> segments = new ArrayDeque<>();
    private final List<byte[]> configs = new ArrayList<>();
    private final List<Mp4.Sample> video = new ArrayList<>(), audio = new ArrayList<>();
    private Segment current;
    private long nextPart, nextSegment, longest = SEGMENT_US, clock, heard;
    private boolean closed;

    Hls(JSONObject spec) { this.spec = spec; }

    /** How far the player's clock is ahead of this phone's. */
    synchronized void clock(long ahead) { clock = ahead; }

    /** True when the segment is long enough to end at a key frame. */
    synchronized boolean add(int type, boolean key, long pts, byte[] data) {
        if (closed) return false;
        if (type == Wire.AUDIO) {
            // Sound for the end of a segment can arrive after the next one began. The player locks up when it goes missing.
            if (current != null && pts > heard) {
                audio.add(new Mp4.Sample(true, pts, data));
                heard = pts;
            }
            return false;
        }
        List<byte[]> units = Mp4.units(data);
        byte[] config = key ? Mp4.config(units) : null;
        if (current == null && config == null || !video.isEmpty() && pts <= video.get(video.size() - 1).pts()) return false;
        if (key && (config != null || !configs.isEmpty())) {
            cut(pts);
            if (current != null) {
                current.length = pts - current.start;
                longest = Math.max(longest, current.length);
            }
            if (config != null && (configs.isEmpty() || !Arrays.equals(configs.get(configs.size() - 1), config))) configs.add(config);
            if (current == null) heard = pts;
            current = new Segment(nextSegment++, pts, System.currentTimeMillis() + clock, configs.size() - 1);
            segments.add(current);
            if (segments.size() > KEPT) segments.remove();
            notifyAll();
        } else if (pts - video.get(0).pts() >= PART_US) cut(pts);
        video.add(new Mp4.Sample(key, pts, Mp4.sized(units)));
        return pts - current.start >= (current.id == 0 ? FIRST_US : SEGMENT_US);
    }

    private void cut(long end) {
        if (video.isEmpty()) return;
        current.parts.add(new Part(nextPart, video.get(0).key(), end - video.get(0).pts(), Mp4.fragment((int) nextPart, video, end, audio)));
        nextPart++;
        video.clear();
        audio.clear();
        notifyAll();
    }

    /** Waits for the asked segment and part. ExoPlayer fails on a playlist without a finished segment. */
    synchronized byte[] playlist(long segment, int part) throws InterruptedException {
        long until = System.nanoTime() / 1_000_000 + WAIT_MS;
        while (!closed && !reached(segment, part)) {
            long left = until - System.nanoTime() / 1_000_000;
            if (left <= 0 || segment > nextSegment + 1) return null;
            wait(left);
        }
        return closed ? null : write().getBytes(StandardCharsets.UTF_8);
    }

    private boolean reached(long segment, int part) {
        if (nextSegment < 2) return false;
        if (current.id != segment) return current.id > segment;
        return current.parts.size() > part;
    }

    private String write() {
        StringBuilder out = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:9\n#EXT-X-INDEPENDENT-SEGMENTS\n");
        // A hold-back would let Media3 1.5.1 vary its speed, and leaving a speed below 1 can stop its sound for good.
        out.append("#EXT-X-TARGETDURATION:").append((longest + 999_999) / 1_000_000)
            .append("\n#EXT-X-PART-INF:PART-TARGET=0.5\n#EXT-X-SERVER-CONTROL:CAN-BLOCK-RELOAD=YES\n#EXT-X-START:TIME-OFFSET=-2.5,PRECISE=YES\n#EXT-X-MEDIA-SEQUENCE:")
            .append(segments.element().id).append("\n#EXT-X-DISCONTINUITY-SEQUENCE:").append(segments.element().header).append('\n');
        int header = -1;
        for (Segment segment : segments) {
            if (segment.header != header) {
                if (header >= 0) out.append("#EXT-X-DISCONTINUITY\n");
                header = segment.header;
                out.append("#EXT-X-MAP:URI=\"h").append(header).append(".mp4\"\n");
            }
            out.append("#EXT-X-PROGRAM-DATE-TIME:").append(Instant.ofEpochMilli(segment.date)).append('\n');
            for (Part part : segment.parts) {
                out.append("#EXT-X-PART:DURATION=").append(seconds(part.length)).append(",URI=\"p").append(part.id).append(".m4s\"")
                    .append(part.key ? ",INDEPENDENT=YES\n" : "\n");
            }
            if (segment.length >= 0) out.append("#EXTINF:").append(seconds(segment.length)).append(",\ns").append(segment.id).append(".m4s\n");
        }
        return out.append("#EXT-X-PRELOAD-HINT:TYPE=PART,URI=\"p").append(nextPart).append(".m4s\"\n").toString();
    }

    private static String seconds(long length) { return String.format(Locale.ROOT, "%.6f", length / 1e6); }

    synchronized byte[] file(char kind, long id) throws InterruptedException {
        long until = System.nanoTime() / 1_000_000 + WAIT_MS;
        while (!closed && kind == 'p' && id == nextPart) {
            long left = until - System.nanoTime() / 1_000_000;
            if (left <= 0) return null;
            wait(left);
        }
        if (kind == 'h') return id < configs.size() ? Mp4.header(spec, configs.get((int) id)) : null;
        for (Segment segment : segments) {
            if (kind == 'p') for (Part part : segment.parts) if (part.id == id) return part.data;
            if (kind == 's' && segment.id == id && segment.length >= 0) {
                ByteArrayOutputStream whole = new ByteArrayOutputStream();
                for (Part part : segment.parts) whole.writeBytes(part.data);
                return whole.toByteArray();
            }
        }
        return null;
    }

    synchronized void close() {
        closed = true;
        notifyAll();
    }
}
