package dev.marcdown.bubo.phone;

import dev.marcdown.bubo.core.Wire;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import org.json.JSONObject;

/** Fragmented MP4 for one H.264 track and one AAC track. Times are microseconds. */
final class Mp4 {
    record Sample(boolean key, long pts, byte[] data) {}

    private static final int TIMESCALE = 1_000_000, SYNC = 0x02000000, DEPENDS = 0x01010000;
    private static final int SPS = 7, PPS = 8, DELIMITER = 9;

    private Mp4() {}

    static List<byte[]> units(byte[] data) {
        List<byte[]> units = new ArrayList<>();
        int start = -1, zeros = 0;
        for (int i = 0; i < data.length; i++) {
            if (data[i] == 0) {
                zeros++;
                continue;
            }
            if (data[i] == 1 && zeros >= 2) {
                int end = i - Math.min(zeros, 3);
                if (start >= 0 && end > start) units.add(Arrays.copyOfRange(data, start, end));
                start = i + 1;
            }
            zeros = 0;
        }
        if (start >= 0 && start < data.length) units.add(Arrays.copyOfRange(data, start, data.length));
        return units;
    }

    /** The avcC record, or null when the key frame does not carry both parameter sets. */
    static byte[] config(List<byte[]> units) {
        byte[] sps = first(units, SPS), pps = first(units, PPS);
        if (sps == null || pps == null || sps.length < 4) return null;
        return join(new byte[]{1, sps[1], sps[2], sps[3], (byte) 0xff, (byte) 0xe1}, shorts(sps.length), sps, new byte[]{1}, shorts(pps.length), pps);
    }

    private static byte[] first(List<byte[]> units, int type) {
        for (byte[] unit : units) if ((unit[0] & 31) == type) return unit;
        return null;
    }

    static byte[] sized(List<byte[]> units) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] unit : units) {
            int type = unit[0] & 31;
            if (type == SPS || type == PPS || type == DELIMITER) continue;
            out.writeBytes(ints(unit.length));
            out.writeBytes(unit);
        }
        return out.toByteArray();
    }

    static byte[] header(JSONObject spec, byte[] avc) {
        JSONObject video = spec.optJSONObject("video"), audio = spec.optJSONObject("audio");
        int width = video.optInt("width"), height = video.optInt("height");
        byte[] picture = box("avc1", new byte[6], shorts(1), new byte[16], shorts(width, height), ints(0x480000, 0x480000, 0), shorts(1),
            new byte[32], shorts(24, 0xffff), box("avcC", avc));
        byte[] movie = box("mvhd", ints(0, 0, 0, TIMESCALE, 0, 0x10000, 0x1000000, 0, 0), matrix(), new byte[24], ints(3));
        return join(box("ftyp", text("iso6"), ints(0), text("iso6cmfc")), box("moov", movie,
            track(Wire.VIDEO, width, height, "vide", box("vmhd", ints(1, 0, 0)), picture),
            track(Wire.AUDIO, 0, 0, "soun", box("smhd", ints(0, 0)), sound(audio)),
            box("mvex", box("trex", ints(0, Wire.VIDEO, 1, 0, 0, 0)), box("trex", ints(0, Wire.AUDIO, 1, 0, 0, 0)))));
    }

    private static byte[] track(int id, int width, int height, String handler, byte[] media, byte[] entry) {
        byte[] tables = box("stbl", box("stsd", ints(0, 1), entry), box("stts", ints(0, 0)), box("stsc", ints(0, 0)),
            box("stsz", ints(0, 0, 0)), box("stco", ints(0, 0)));
        byte[] data = box("dinf", box("dref", ints(0, 1), box("url ", ints(1))));
        return box("trak",
            box("tkhd", ints(7, 0, 0, id, 0, 0, 0, 0, 0, handler.equals("soun") ? 0x1000000 : 0), matrix(), ints(width << 16, height << 16)),
            box("mdia", box("mdhd", ints(0, 0, 0, TIMESCALE, 0), shorts(0x55c4, 0)),
                box("hdlr", ints(0, 0), text(handler), new byte[13]), box("minf", media, data, tables)));
    }

    private static byte[] sound(JSONObject audio) {
        int rate = audio.optInt("rate"), channels = audio.optInt("channels");
        byte[] setup = Base64.getDecoder().decode(audio.optJSONArray("csd").optString(0));
        byte[] codec = box("esds", ints(0), descriptor(3, join(shorts(Wire.AUDIO), new byte[1],
            descriptor(4, join(new byte[]{0x40, 0x15}, new byte[11], descriptor(5, setup))), descriptor(6, new byte[]{2}))));
        return box("mp4a", new byte[6], shorts(1), new byte[8], shorts(channels, 16, 0, 0), ints(rate << 16), codec);
    }

    private static byte[] descriptor(int tag, byte[] data) { return join(new byte[]{(byte) tag, (byte) data.length}, data); }

    static byte[] fragment(int number, List<Sample> video, long videoEnd, List<Sample> audio) {
        int tracks = audio.isEmpty() ? 1 : 2;
        int size = 8 + 16 + tracks * (8 + 16 + 20 + 20) + 12 * (video.size() + audio.size());
        byte[] first = run(Wire.VIDEO, video, videoEnd, size + 8);
        byte[] second = run(Wire.AUDIO, audio, 0, size + 8 + video.stream().mapToInt(each -> each.data.length).sum());
        ByteArrayOutputStream media = new ByteArrayOutputStream();
        for (Sample each : video) media.writeBytes(each.data);
        for (Sample each : audio) media.writeBytes(each.data);
        return join(box("moof", box("mfhd", ints(0, number)), first, second), box("mdat", media.toByteArray()));
    }

    private static byte[] run(int track, List<Sample> samples, long end, int offset) {
        if (samples.isEmpty()) return new byte[0];
        ByteBuffer list = ByteBuffer.allocate(12 * samples.size());
        long length = 0;
        for (int i = 0; i < samples.size(); i++) {
            Sample each = samples.get(i);
            long next = i + 1 < samples.size() ? samples.get(i + 1).pts : end;
            if (next > each.pts) length = next - each.pts;
            else if (length == 0) length = 20_000;
            list.putInt((int) length).putInt(each.data.length).putInt(each.key ? SYNC : DEPENDS);
        }
        return box("traf", box("tfhd", ints(0x20000, track)), box("tfdt", ints(0x1000000), longs(samples.get(0).pts)),
            box("trun", ints(0x701, samples.size(), offset), list.array()));
    }

    private static byte[] matrix() { return ints(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000); }

    private static byte[] box(String type, byte[]... content) {
        byte[] data = join(content);
        return join(ints(8 + data.length), text(type), data);
    }

    private static byte[] text(String text) { return text.getBytes(StandardCharsets.US_ASCII); }

    private static byte[] longs(long value) { return ByteBuffer.allocate(8).putLong(value).array(); }

    private static byte[] ints(int... values) {
        ByteBuffer out = ByteBuffer.allocate(4 * values.length);
        for (int value : values) out.putInt(value);
        return out.array();
    }

    private static byte[] shorts(int... values) {
        ByteBuffer out = ByteBuffer.allocate(2 * values.length);
        for (int value : values) out.putShort((short) value);
        return out.array();
    }

    private static byte[] join(byte[]... parts) {
        int size = 0;
        for (byte[] part : parts) size += part.length;
        ByteBuffer out = ByteBuffer.allocate(size);
        for (byte[] part : parts) out.put(part);
        return out.array();
    }
}
