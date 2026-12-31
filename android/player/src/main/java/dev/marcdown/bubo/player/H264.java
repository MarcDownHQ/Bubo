package dev.marcdown.bubo.player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class H264 {
    private static final int SPS = 7, PPS = 8;

    private H264() {}

    /** The SPS and PPS of an Annex B keyframe, each with its start code, or an empty list. */
    static List<byte[]> parameters(byte[] data) {
        List<byte[]> found = new ArrayList<>();
        int sps = -1, pps = -1;
        for (int at = next(data, 0); at < data.length; ) {
            int end = next(data, at + 3);
            int type = at + 3 < data.length ? data[at + 3] & 31 : 0;
            if (type == SPS && sps < 0) {
                sps = found.size();
                found.add(unit(data, at, end));
            } else if (type == PPS && pps < 0) {
                pps = found.size();
                found.add(unit(data, at, end));
            } else if (type == 1 || type == 5) break;
            at = end;
        }
        return sps == 0 && pps == 1 ? found : List.of();
    }

    private static int next(byte[] data, int from) {
        for (int i = from; i + 3 <= data.length; i++)
            if (data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1) return i;
        return data.length;
    }

    private static byte[] unit(byte[] data, int at, int end) {
        while (end > at + 4 && data[end - 1] == 0) end--;
        byte[] unit = new byte[end - at + 1];
        System.arraycopy(data, at, unit, 1, end - at);
        return unit;
    }

    static boolean same(List<byte[]> a, List<byte[]> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!Arrays.equals(a.get(i), b.get(i))) return false;
        return true;
    }
}
