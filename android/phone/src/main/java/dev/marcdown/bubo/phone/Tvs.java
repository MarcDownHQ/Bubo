package dev.marcdown.bubo.phone;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArraySet;
import dev.marcdown.bubo.core.Lan;
import dev.marcdown.bubo.core.Link;
import dev.marcdown.bubo.core.Peers;
import dev.marcdown.bubo.core.Wire;

/** Paired TVs, plus the ones currently seen on the network. Used from the main thread, except find() and dial(). */
final class Tvs {
    record Tv(String id, String name, boolean paired, boolean online) {}
    private record Seen(String id, String name, InetSocketAddress address) {}

    private static final int CONNECT_MS = 4_000;
    private static Tvs shared;

    private final Context context;
    private final NsdManager discovery;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Seen> seen = new HashMap<>();
    private final ArrayDeque<NsdServiceInfo> unresolved = new ArrayDeque<>();
    private final CopyOnWriteArraySet<Runnable> watchers = new CopyOnWriteArraySet<>();
    private NsdManager.DiscoveryListener listener;
    private boolean resolving;
    final Peers peers;

    static synchronized Tvs of(Context context) {
        if (shared == null) shared = new Tvs(context.getApplicationContext());
        return shared;
    }

    private Tvs(Context context) {
        this.context = context;
        peers = new Peers(context);
        discovery = context.getSystemService(NsdManager.class);
    }

    void watch(Runnable watcher) {
        watchers.add(watcher);
        if (listener == null) {
            listener = new Listener();
            discovery.discoverServices(Wire.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener);
        }
        watcher.run();
    }

    void unwatch(Runnable watcher) {
        watchers.remove(watcher);
        if (watchers.isEmpty() && listener != null) {
            discovery.stopServiceDiscovery(listener);
            listener = null;
        }
    }

    void changed() { main.post(() -> watchers.forEach(Runnable::run)); }

    List<Tv> list() {
        List<Tv> list = new ArrayList<>();
        synchronized (seen) {
            for (Peers.Peer peer : peers.all()) list.add(new Tv(peer.id(), peer.name, true, Nightglass.is(peer) || seenId(peer.id()) != null));
            for (Seen each : seen.values()) if (peers.find(each.id) == null) list.add(new Tv(each.id, each.name, false, true));
        }
        return list;
    }

    private Seen seenId(String id) {
        for (Seen each : seen.values()) if (each.id.equals(id)) return each;
        return null;
    }

    Link.Dialer dialer(String id) {
        return new Link.Dialer() {
            private InetSocketAddress address;

            @Override public Socket dial() throws IOException {
                Seen now;
                synchronized (seen) { now = seenId(id); }
                Peers.Peer peer = peers.find(id);
                address = now != null ? now.address
                    : peer != null && !peer.host.isEmpty() ? new InetSocketAddress(InetAddress.getByName(peer.host), peer.port) : null;
                if (address == null) throw new IOException("No address");
                return Tvs.this.dial(address);
            }

            @Override public void verified() {
                Peers.Peer peer = peers.find(id);
                String host = address.getAddress().getHostAddress();
                if (peer != null && !(host.equals(peer.host) && address.getPort() == peer.port))
                    peers.save(new Peers.Peer(peer.fingerprint, peer.name, host, address.getPort()));
            }
        };
    }

    static InetSocketAddress parse(String text) throws Link.Failure {
        String host = text.trim();
        int port = Wire.PORT, colon = host.lastIndexOf(':');
        try {
            if (colon > 0 && host.indexOf(':') == colon) {
                port = Integer.parseInt(host.substring(colon + 1));
                host = host.substring(0, colon);
            }
            if (!android.net.InetAddresses.isNumericAddress(host) || port < 1 || port > 65535) throw new Link.Failure("address");
        } catch (NumberFormatException e) {
            throw new Link.Failure("address");
        }
        InetAddress address = android.net.InetAddresses.parseNumericAddress(host);
        if (!Lan.local(address)) throw new Link.Failure("address");
        return new InetSocketAddress(address, port);
    }

    Socket dial(InetSocketAddress address) throws IOException {
        if (!Lan.local(address.getAddress())) throw new IOException("Not a local address");
        Network local = localNetwork();
        if (local != null) {
            Socket socket = new Socket();
            try {
                local.bindSocket(socket);
                socket.connect(address, CONNECT_MS);
                return socket;
            } catch (IOException e) {
                socket.close();
            }
        }
        Socket socket = new Socket();
        try {
            socket.connect(address, CONNECT_MS);
            return socket;
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    /** This phone's own address on the local network, as another device would type it. */
    String address() {
        Network local = localNetwork();
        LinkProperties link = local == null ? null : context.getSystemService(ConnectivityManager.class).getLinkProperties(local);
        if (link != null) for (LinkAddress each : link.getLinkAddresses())
            if (each.getAddress() instanceof Inet4Address && Lan.local(each.getAddress())) return each.getAddress().getHostAddress();
        return null;
    }

    // A VPN takes over the default route, so the TV is reached through Wi-Fi or Ethernet directly when Android allows it.
    @SuppressWarnings("deprecation")
    private Network localNetwork() {
        ConnectivityManager networks = context.getSystemService(ConnectivityManager.class);
        for (Network network : networks.getAllNetworks()) {
            NetworkCapabilities can = networks.getNetworkCapabilities(network);
            if (can != null && can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                && (can.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || can.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) return network;
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private void resolve() {
        if (resolving || unresolved.isEmpty()) return;
        resolving = true;
        discovery.resolveService(unresolved.poll(), new NsdManager.ResolveListener() {
            @Override public void onResolveFailed(NsdServiceInfo info, int error) { next(); }
            @Override public void onServiceResolved(NsdServiceInfo info) {
                byte[] id = info.getAttributes().get("id");
                String text = id == null ? "" : new String(id, StandardCharsets.US_ASCII);
                if (text.matches("[0-9a-f]{16}") && Lan.local(info.getHost())) {
                    synchronized (seen) {
                        seen.put(info.getServiceName(), new Seen(text, info.getServiceName(), new InetSocketAddress(info.getHost(), info.getPort())));
                    }
                    changed();
                }
                next();
            }
            private void next() { main.post(() -> { resolving = false; resolve(); }); }
        });
    }

    private final class Listener implements NsdManager.DiscoveryListener {
        @Override public void onServiceFound(NsdServiceInfo info) { main.post(() -> { unresolved.add(info); resolve(); }); }
        @Override public void onServiceLost(NsdServiceInfo info) {
            synchronized (seen) { seen.remove(info.getServiceName()); }
            changed();
        }
        @Override public void onDiscoveryStarted(String type) {}
        @Override public void onDiscoveryStopped(String type) {}
        @Override public void onStartDiscoveryFailed(String type, int error) { main.post(() -> listener = null); }
        @Override public void onStopDiscoveryFailed(String type, int error) {}
    }
}
