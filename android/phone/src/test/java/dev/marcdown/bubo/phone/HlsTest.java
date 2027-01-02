package dev.marcdown.bubo.phone;

import static org.junit.Assert.*;
import dev.marcdown.bubo.core.Wire;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class HlsTest {
    private static final long FRAME = 100_000;
    private static final byte[] SETTINGS = {0, 0, 0, 1, 0x67, 0x42, (byte) 0xc0, 0x29, 0, 0, 1, 0x68, 5, 6};

    private final Hls hls = new Hls(Studio.spec());

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.writeBytes(part);
        return out.toByteArray();
    }

    private static byte[] key(byte[] settings) { return join(settings, new byte[]{0, 0, 1, 0x65, 1, 2, 3}); }

    private boolean picture(long frame, boolean key) {
        return hls.add(Wire.VIDEO, key, frame * FRAME, key ? key(SETTINGS) : new byte[]{0, 0, 1, 0x41, 9});
    }

    private void sound(long pts) { hls.add(Wire.AUDIO, true, pts, new byte[]{7, 7}); }

    /** Frames from one key frame up to, but without, the next. */
    private void segment(long from, long to) {
        for (long frame = from; frame < to; frame++) {
            picture(frame, frame == from);
            sound(frame * FRAME + 1);
        }
    }

    private String playlist(long segment, int part) throws Exception {
        return new String(hls.playlist(segment, part), StandardCharsets.UTF_8);
    }

    private static List<ByteBuffer> boxes(byte[] data, String path) {
        List<ByteBuffer> found = List.of(ByteBuffer.wrap(data));
        for (String name : path.split("/")) {
            List<ByteBuffer> next = new ArrayList<>();
            for (ByteBuffer all : found) while (all.remaining() >= 8) {
                int size = all.getInt(all.position());
                String type = new String(all.array(), all.position() + 4, 4, StandardCharsets.US_ASCII);
                if (type.equals(name)) next.add(ByteBuffer.wrap(all.array(), all.position() + 8, size - 8));
                all.position(all.position() + size);
            }
            found = next;
        }
        return found;
    }

    @Test public void nothingIsOfferedBeforeAFinishedSegment() throws Exception {
        assertFalse(picture(0, false));
        sound(1);
        CompletableFuture<byte[]> first = CompletableFuture.supplyAsync(() -> {
            try { return hls.playlist(0, 0); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        });
        assertFalse(picture(0, true));
        assertTrue(picture(5, false));
        assertFalse(first.isDone());
        picture(6, true);
        assertTrue(new String(first.get(5, TimeUnit.SECONDS), StandardCharsets.UTF_8).contains("s0.m4s"));
    }

    @Test public void playlistsListPartsSegmentsAndTheNextPart() throws Exception {
        hls.clock(3_600_000);
        segment(0, 6);
        segment(6, 12);
        picture(12, true);
        String text = playlist(0, 0);
        assertTrue(text, text.startsWith("#EXTM3U\n#EXT-X-VERSION:9\n"));
        assertTrue(text, text.contains("#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-DISCONTINUITY-SEQUENCE:0\n"));
        assertTrue(text, text.contains("#EXT-X-MAP:URI=\"h0.mp4\"\n"));
        assertTrue(text, text.contains("#EXT-X-PART:DURATION=0.200000,URI=\"p0.m4s\",INDEPENDENT=YES\n"));
        assertTrue(text, text.contains("#EXT-X-PART:DURATION=0.200000,URI=\"p1.m4s\"\n"));
        assertTrue(text, text.contains("#EXTINF:0.600000,\ns0.m4s\n"));
        assertTrue(text, text.endsWith("#EXT-X-PRELOAD-HINT:TYPE=PART,URI=\"p6.m4s\"\n"));
        String date = text.substring(text.indexOf("DATE-TIME:") + 10).lines().findFirst().orElseThrow();
        long ahead = java.time.Instant.parse(date).toEpochMilli() - System.currentTimeMillis();
        assertTrue(date, Math.abs(ahead - 3_600_000) < 60_000);
    }

    @Test public void theTvStartsNearTheEndWithoutChangingItsSpeed() throws Exception {
        segment(0, 7);
        picture(7, true);
        String text = playlist(-1, -1);
        assertTrue(text, text.contains("#EXT-X-START:TIME-OFFSET=-2.5,PRECISE=YES\n"));
        assertFalse(text, text.contains("HOLD-BACK"));
    }

    @Test public void theWindowRollsAndSegmentsAreTheirParts() throws Exception {
        for (int i = 0; i < 22; i++) segment(i * 6, i * 6 + 6);
        String text = playlist(0, 0);
        assertTrue(text, text.contains("#EXT-X-MEDIA-SEQUENCE:2\n"));
        assertNull(hls.file('p', 0));
        assertNull(hls.file('s', 0));
        assertNull("still being made", hls.file('s', 21));
        assertNull(hls.file('h', 1));
        assertArrayEquals(join(hls.file('p', 6), hls.file('p', 7), hls.file('p', 8)), hls.file('s', 2));
    }

    @Test public void lateSoundIsCarriedByTheNextPart() throws Exception {
        for (long frame = 0; frame < 6; frame++) picture(frame, frame == 0);
        sound(100);
        picture(6, true);
        sound(FRAME * 5 + 1);
        sound(FRAME * 5);
        sound(FRAME * 6 + 1);
        for (long frame = 7; frame < 9; frame++) picture(frame, false);
        List<ByteBuffer> tracks = boxes(hls.file('p', 3), "moof/traf");
        assertEquals(2, tracks.size());
        ByteBuffer decode = boxes(hls.file('p', 3), "moof/traf/tfdt").get(1), run = boxes(hls.file('p', 3), "moof/traf/trun").get(1);
        assertEquals(FRAME * 5 + 1, decode.getLong(decode.position() + 4));
        assertEquals("the repeated one is left out", 2, run.getInt(run.position() + 4));
        assertEquals(1, boxes(hls.file('p', 1), "moof/traf").size());
    }

    @Test public void fragmentsPointAtTheirOwnSamples() throws Exception {
        segment(0, 6);
        segment(6, 7);
        byte[] part = hls.file('p', 0);
        ByteBuffer video = boxes(part, "moof/traf/trun").get(0), audio = boxes(part, "moof/traf/trun").get(1);
        int at = video.getInt(video.position() + 8), size = video.getInt(video.position() + 16);
        assertEquals(FRAME, video.getInt(video.position() + 12));
        assertArrayEquals(new byte[]{0, 0, 0, 4, 0x65, 1, 2, 3}, Arrays.copyOfRange(part, at, at + size));
        int sound = audio.getInt(audio.position() + 8);
        assertArrayEquals(new byte[]{7, 7, 7, 7}, Arrays.copyOfRange(part, sound, sound + 4));
        assertEquals(part.length, sound + 4);
        assertEquals(FRAME, audio.getInt(audio.position() + 12));
        assertEquals("the last sound lasts as long as the one before", FRAME, audio.getInt(audio.position() + 24));
    }

    @Test public void newSettingsStartANewHeader() throws Exception {
        segment(0, 6);
        segment(6, 12);
        byte[] other = SETTINGS.clone();
        other[7] = 0x2a;
        hls.add(Wire.VIDEO, true, 12 * FRAME, key(other));
        hls.add(Wire.VIDEO, true, 18 * FRAME, new byte[]{0, 0, 1, 0x65, 1});
        String text = playlist(3, -1);
        assertTrue(text, text.contains("#EXT-X-DISCONTINUITY\n#EXT-X-MAP:URI=\"h1.mp4\"\n"));
        assertEquals(2, text.split("#EXT-X-MAP", -1).length - 1);
        byte[] header = hls.file('h', 1);
        assertEquals(2, boxes(header, "moov/trak").size());
        assertEquals(2, boxes(header, "moov/mvex/trex").size());
        ByteBuffer size = boxes(header, "moov/trak/tkhd").get(0);
        assertEquals(1920 << 16, size.getInt(size.limit() - 8));
        String whole = new String(header, StandardCharsets.ISO_8859_1);
        assertTrue(whole.contains("mp4a") && whole.contains("esds"));
        int avc = whole.indexOf("avcC") + 4;
        assertArrayEquals(new byte[]{1, 0x42, (byte) 0xc0, 0x2a, (byte) 0xff, (byte) 0xe1, 0, 4, 0x67, 0x42, (byte) 0xc0, 0x2a, 1, 0, 3, 0x68, 5, 6},
            Arrays.copyOfRange(header, avc, avc + 18));
    }

    @Test public void framesOutOfOrderAreDropped() throws Exception {
        segment(0, 6);
        picture(6, true);
        picture(6, false);
        picture(5, false);
        picture(7, false);
        picture(8, false);
        ByteBuffer run = boxes(hls.file('p', 3), "moof/traf/trun").get(0);
        assertEquals(2, run.getInt(run.position() + 4));
    }

    @Test public void askingFarAheadOrAfterTheEndGivesNothing() throws Exception {
        segment(0, 6);
        segment(6, 12);
        assertNull(hls.playlist(9, 0));
        CompletableFuture<Object> waiting = CompletableFuture.supplyAsync(() -> {
            try { return Arrays.asList(hls.playlist(2, 4), hls.file('p', 5)); } catch (InterruptedException e) { return e; }
        });
        hls.close();
        assertEquals(Arrays.asList(null, null), waiting.get(5, TimeUnit.SECONDS));
        assertFalse(picture(12, true));
        assertNull(hls.playlist(0, 0));
    }

    @Test public void aStalledCastAnswersWithinItsWait() throws Exception {
        segment(0, 6);
        segment(6, 8);
        CompletableFuture<byte[]> part = CompletableFuture.supplyAsync(() -> {
            try { return hls.file('p', 3); } catch (InterruptedException e) { return new byte[1]; }
        });
        assertNull(hls.playlist(1, 5));
        assertNull(part.get(5, TimeUnit.SECONDS));
    }

    @Test public void incompleteSettingsAreRefused() {
        assertNull(Mp4.config(Mp4.units(new byte[]{0, 0, 1, 0x67, 1, 2, 3})));
        assertNull(Mp4.config(Mp4.units(new byte[]{0, 0, 1, 0x68, 1})));
        assertNull(Mp4.config(Mp4.units(new byte[]{0, 0, 1, 0x67, 1, 0, 0, 1, 0x68, 1})));
        assertEquals(List.of(), Mp4.units(new byte[]{1, 2, 0, 0, 1}));
        byte[] only = Mp4.fragment(1, List.of(new Mp4.Sample(true, 5, new byte[1])), 10, List.of(new Mp4.Sample(true, 5, new byte[1])));
        ByteBuffer sound = boxes(only, "moof/traf/trun").get(1);
        assertEquals("a lone sound gets a usual length", 20_000, sound.getInt(sound.position() + 12));
    }
}
