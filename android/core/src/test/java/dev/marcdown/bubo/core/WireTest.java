package dev.marcdown.bubo.core;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import org.junit.Test;

public final class WireTest {
    private static Wire reading(byte[] bytes) {
        return new Wire(new ByteArrayInputStream(bytes), new ByteArrayOutputStream(), () -> {});
    }

    @Test public void framesRoundTrip() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Wire wire = new Wire(new ByteArrayInputStream(new byte[0]), out, () -> {});
        wire.send("hello", "name", "Télé", "v", 1);
        wire.write(Wire.Frame.sample(Wire.VIDEO, true, -5, new byte[]{1, 2, 3}));
        Wire in = reading(out.toByteArray());
        Wire.Frame hello = in.read(), sample = in.read();
        assertEquals("hello", hello.kind());
        assertEquals("Télé", hello.json.getString("name"));
        assertTrue(sample.key);
        assertEquals(-5, sample.pts);
        assertArrayEquals(new byte[]{1, 2, 3}, sample.data);
    }

    @Test public void hostileSizesAreRefusedBeforeAllocation() {
        for (byte[] bytes : new byte[][]{
            ByteBuffer.allocate(5).putInt(Integer.MAX_VALUE).put((byte) Wire.VIDEO).array(),
            ByteBuffer.allocate(5).putInt(-1).put((byte) Wire.JSON).array(),
            ByteBuffer.allocate(5).putInt(Wire.MAX_JSON + 2).put((byte) Wire.JSON).array(),
            ByteBuffer.allocate(5).putInt(0).put((byte) Wire.JSON).array(),
            ByteBuffer.allocate(9).putInt(5).put((byte) 7).array(),
            ByteBuffer.allocate(7).putInt(3).put((byte) Wire.JSON).put(new byte[]{'n', 'o'}).array()
        }) assertThrows(IOException.class, () -> reading(bytes).read());
    }

    @Test public void deepNestingIsRefusedBeforeParsing() {
        for (String text : new String[]{"[".repeat(200_000), "{\"a\":\"" + "]".repeat(100) + "\",\"b\":" + "[".repeat(100_000)})
            assertThrows(IOException.class, () -> Wire.parse(text));
    }

    @Test public void onlyLocalAddressesAreAccepted() throws Exception {
        for (String local : new String[]{"192.168.1.4", "10.0.2.2", "172.20.0.1", "169.254.3.3", "127.0.0.1", "fe80::1", "fd12::1"})
            assertTrue(local, Lan.local(InetAddress.getByName(local)));
        for (String remote : new String[]{"8.8.8.8", "100.64.0.1", "172.32.0.1", "2001:db8::1"})
            assertFalse(remote, Lan.local(InetAddress.getByName(remote)));
    }

    @Test public void pairingCodeMatchesTheSharedVector() {
        byte[] sender = new byte[32], tv = new byte[32];
        java.util.Arrays.fill(sender, (byte) 3);
        java.util.Arrays.fill(tv, (byte) 4);
        String code = Pairing.code("01".repeat(32), "02".repeat(32), sender, tv);
        assertEquals(VECTOR, code);
        assertNotEquals(code, Pairing.code("02".repeat(32), "01".repeat(32), sender, tv));
        assertNotEquals(code, Pairing.code("01".repeat(32), "02".repeat(32), tv, sender));
    }

    static final String VECTOR = "384499";
}
