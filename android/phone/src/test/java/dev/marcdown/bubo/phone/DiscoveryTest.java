package dev.marcdown.bubo.phone;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Looper;
import java.io.IOException;
import java.net.*;
import java.util.concurrent.*;
import dev.marcdown.bubo.core.*;
import dev.marcdown.bubo.testing.DeviceKeys;
import dev.marcdown.bubo.testing.LocalDiscovery;
import javax.net.ssl.*;
import java.util.Base64;
import static dev.marcdown.bubo.core.Pairing.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, shadows = LocalDiscovery.class)
public class DiscoveryTest {
    private final Context app = RuntimeEnvironment.getApplication();
    private final Tvs tvs = Tvs.of(app);
    @After
    public void clear() {
        ReflectionHelpers.setStaticField(Tvs.class, "shared", null);
    }

    @Test
    public void stableCredentials() throws Exception {
        try (DeviceKeys keys = new DeviceKeys()) {
            String id = Identity.load().fingerprint;
            assertEquals(64, id.length());
            assertEquals(id, Identity.load().fingerprint);
        }
    }

    @Test
    public void manualAddressMustBeLocal() throws Exception {
        for (String invalid : new String[] {"8.8.8.8", "name", "127.0.0.1:0", "[::1]:4000", "localhost:port"})
            assertThrows(Link.Failure.class, () -> Tvs.parse(invalid));
        assertEquals(2468, Tvs.parse(" 192.168.10.3:2468 ").getPort());
        assertEquals(Wire.PORT, Tvs.parse("::1").getPort());
        assertThrows(IOException.class, () -> tvs.dial(new InetSocketAddress("1.1.1.1", 443)));
    }

    private static void idle() { Shadows.shadowOf(Looper.getMainLooper()).idle(); }

    @SuppressWarnings("deprecation")
    @Test
    public void discoveryQueuesAndVerifiesAddresses() throws Exception {
        Runnable watcher = mock(Runnable.class);
        tvs.watch(watcher);
        NsdManager.DiscoveryListener browser = LocalDiscovery.browser;
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName("Lounge");
        info.setAttribute("id", "a".repeat(16));
        info.setHost(InetAddress.getByName("127.0.0.1"));
        try (ServerSocket server = new ServerSocket(0, 1, info.getHost())) {
            info.setPort(server.getLocalPort());
            browser.onServiceFound(new NsdServiceInfo());
            browser.onServiceFound(info);
            idle();
            LocalDiscovery.resolver.onResolveFailed(null, 1);
            idle();
            LocalDiscovery.resolver.onServiceResolved(info);
            idle();
            assertFalse(tvs.list().get(0).paired());
            verify(watcher, atLeast(2)).run();
            Peers.Peer peer = new Peers.Peer("a".repeat(64), "TV", "", 0);
            tvs.peers.save(peer);
            Link.Dialer dialer = tvs.dialer(peer.id());
            try (Socket connected = dialer.dial(); Socket accepted = server.accept()) {
                assertTrue(connected.isConnected());
                assertEquals(0, tvs.peers.find(peer.id()).port);
                dialer.verified();
                assertEquals(server.getLocalPort(), tvs.peers.find(peer.id()).port);
            }
            Shadows.shadowOf(app.getSystemService(android.net.ConnectivityManager.class)).clearAllNetworks();
            try (Socket fallback = tvs.dialer(peer.id()).dial(); Socket accepted = server.accept()) {
                assertEquals(accepted.getPort(), fallback.getLocalPort());
            }
            browser.onServiceLost(info);
            assertFalse(tvs.list().get(0).online());
            assertTrue(tvs.list().get(0).paired());
        }
        assertThrows(IOException.class, () -> tvs.dialer("a".repeat(16)).dial());
        assertThrows(IOException.class, () -> tvs.dialer("b".repeat(16)).dial());
        tvs.unwatch(watcher);
        assertNull(LocalDiscovery.browser);
        tvs.watch(watcher);
        LocalDiscovery.browser.onStartDiscoveryFailed(Wire.SERVICE_TYPE, 2);
        LocalDiscovery.browser.onStopDiscoveryFailed(Wire.SERVICE_TYPE, 2);
        idle();
        tvs.unwatch(watcher);
    }

    private static void submit(Pairer pairer, String text) throws Exception {
        Thread worker = ReflectionHelpers.getField(pairer, "thread");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (worker.getState() != Thread.State.WAITING && System.nanoTime() < deadline) Thread.sleep(5);
        assertEquals(Thread.State.WAITING, worker.getState());
        pairer.type(text);
    }

    @Test
    public void pairsOnlyAfterCodeAndConsent() throws Exception {
        try (DeviceKeys keys = new DeviceKeys()) {
            Identity identity = Identity.load();
            try (SSLServerSocket server = identity.listen(new InetSocketAddress("127.0.0.1", 0))) {
                server.setSoTimeout(10000);
                Pairer.View view = mock(Pairer.View.class);
                Pairer pairer = new Pairer(tvs, "Phone", null, "127.0.0.1:" + server.getLocalPort(), view);
                try (SSLSocket client = (SSLSocket) server.accept();
                    Wire wire = new Wire(client.getInputStream(), client.getOutputStream(), client)) {
                    client.setSoTimeout(10000);
                    assertEquals("hello", wire.read().kind());
                    wire.send("hello", "name", "TV", "v", Wire.TRANSPORT);
                    assertEquals("pair", wire.read().kind());
                    byte[] own = nonce();
                    wire.send("nonce", "nonce", Base64.getEncoder().encodeToString(own));
                    byte[] theirs = Base64.getDecoder().decode(wire.read().json.getString("nonce"));
                    verify(view, timeout(5000)).code(false);
                    submit(pairer, "wrong");
                    verify(view, timeout(5000)).code(true);
                    submit(pairer, code(Identity.peer(client), identity.fingerprint, theirs, own));
                    assertEquals("confirm", wire.read().kind());
                    verify(view, timeout(5000)).confirm();
                    assertTrue(tvs.peers.all().isEmpty());
                    wire.send("paired");
                    wire.close();
                    verify(view, timeout(5000)).paired(any());
                    assertEquals(server.getLocalPort(), tvs.peers.find(identity.fingerprint).port);
                } finally {
                    pairer.cancel();
                }
            }
        }
    }

    @Test
    public void rejectsInvalidAddressesAndMissingCredentials() {
        Pairer.View badAddress = mock(Pairer.View.class);
        new Pairer(tvs, "Phone", null, "example.invalid", badAddress);
        verify(badAddress, timeout(5000)).failed("address");
        Pairer.View noIdentity = mock(Pairer.View.class);
        new Pairer(tvs, "Phone", "unknown", null, noIdentity);
        verify(noIdentity, timeout(5000)).failed("error");
    }

    @Test
    public void handshakeDisconnectAndCancellationDoNotSaveATv() throws Exception {
        try (DeviceKeys keys = new DeviceKeys()) {
            Identity identity = Identity.load();
            try (SSLServerSocket server = identity.listen(new InetSocketAddress("127.0.0.1", 0))) {
                server.setSoTimeout(10000);
                String address = "127.0.0.1:" + server.getLocalPort();
                Pairer.View disconnect = mock(Pairer.View.class);
                new Pairer(tvs, "Phone", null, address, disconnect);
                try (SSLSocket client = (SSLSocket) server.accept()) {
                    client.setSoTimeout(5000);
                    client.startHandshake();
                }
                verify(disconnect, timeout(10000)).failed("timeout");
                Pairer.View cancelled = mock(Pairer.View.class);
                Pairer pairer = new Pairer(tvs, "Phone", null, address, cancelled);
                try (SSLSocket client = (SSLSocket) server.accept();
                    Wire wire = new Wire(client.getInputStream(), client.getOutputStream(), client)) {
                    client.setSoTimeout(5000);
                    assertEquals("hello", wire.read().kind());
                    wire.send("hello", "name", "TV", "v", Wire.TRANSPORT);
                    assertEquals("pair", wire.read().kind());
                    wire.send("nonce", "nonce", Base64.getEncoder().encodeToString(nonce()));
                    assertEquals("reveal", wire.read().kind());
                    verify(cancelled, timeout(5000)).code(false);
                    pairer.cancel();
                }
                verify(cancelled, timeout(5000)).failed("cancelled");
                assertTrue(tvs.peers.all().isEmpty());
            }
        }
    }
}
