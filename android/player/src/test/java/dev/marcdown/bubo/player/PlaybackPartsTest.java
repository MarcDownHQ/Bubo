package dev.marcdown.bubo.player;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;

public final class PlaybackPartsTest {
    @Test public void timelineStartsOnTheFirstKeyframe() {
        Timeline timeline = new Timeline(true);
        assertEquals(Timeline.DROP, timeline.map(5_000_000, false));
        assertEquals(0, timeline.map(5_010_000, true));
        assertEquals(Timeline.DROP, timeline.map(5_000_000, false));
        assertEquals(20_000, timeline.map(5_030_000, false));
        assertEquals(5_030_000, timeline.sender(20_000));
    }

    @Test public void liveGapsCloseForBothTracks() {
        Timeline timeline = new Timeline(true);
        timeline.map(0, true);
        timeline.map(100_000, false);
        assertEquals(120_000, timeline.map(9_000_000, false));
        assertEquals(130_000, timeline.map(9_010_000, false));
        assertEquals(9_010_000, timeline.sender(130_000));
    }

    @Test public void fileGapsStay() {
        Timeline timeline = new Timeline(false);
        timeline.map(0, true);
        assertEquals(9_000_000, timeline.map(9_000_000, false));
    }

    @Test public void paceCatchesUpThenReturnsToNormal() {
        Pace pace = new Pace();
        assertEquals(1f, pace.speed(200_000), 0);
        assertEquals(1.08f, pace.speed(400_000), 0);
        assertEquals("keeps going until close", 1.08f, pace.speed(300_000), 0);
        assertEquals(1f, pace.speed(210_000), 0);
        assertEquals(1.5f, pace.speed(5_000_000), 0);
        for (int i = 0; i < 20; i++) pace.stalled();
        assertEquals("a stall raises the target, up to a limit", 1f, pace.speed(1_000_000), 0);
        assertEquals(1.08f, pace.speed(1_200_000), 0);
    }

    @Test public void h264ParametersAreFoundOnlyBeforeTheFirstSlice() {
        byte[] key = {0, 0, 0, 1, 9, 16, 0, 0, 0, 1, 0x67, 1, 2, 0, 0, 1, 0x68, 3, 0, 0, 1, 0x65, 9, 9};
        List<byte[]> found = H264.parameters(key);
        assertArrayEquals(new byte[]{0, 0, 0, 1, 0x67, 1, 2}, found.get(0));
        assertArrayEquals(new byte[]{0, 0, 0, 1, 0x68, 3}, found.get(1));
        assertTrue(H264.parameters(new byte[]{0, 0, 1, 0x65, 9}).isEmpty());
        assertTrue(H264.parameters(new byte[0]).isEmpty());
    }
}
