package dev.marcdown.bubo.phone;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.util.concurrent.SynchronousQueue;
import dev.marcdown.bubo.core.Identity;
import dev.marcdown.bubo.core.Link;
import dev.marcdown.bubo.core.Peers;

/** One pairing attempt, driven by whoever shows it: the app or the browser. */
final class Pairer {
    interface View {
        void code(boolean again);
        void confirm();
        void paired(Peers.Peer peer);
        void failed(String reason);
    }

    private final SynchronousQueue<String> typed = new SynchronousQueue<>();
    private final Thread thread;

    Pairer(Tvs tvs, String name, String id, String address, View view) {
        thread = new Thread(() -> {
            try {
                InetSocketAddress target = address == null ? null : Tvs.parse(address);
                Link.Dialer dialer = target == null ? tvs.dialer(id) : () -> tvs.dial(target);
                InetSocketAddress[] used = {null};
                boolean[] asked = {false};
                Peers.Peer peer = new Link(Identity.load(), name, () -> {
                    java.net.Socket socket = dialer.dial();
                    used[0] = (InetSocketAddress) socket.getRemoteSocketAddress();
                    return socket;
                }).pair(new Link.PairEvents() {
                    @Override public String code() throws InterruptedException {
                        view.code(asked[0]);
                        asked[0] = true;
                        return typed.take();
                    }
                    @Override public void confirm() { view.confirm(); }
                });
                Peers.Peer saved = new Peers.Peer(peer.fingerprint, peer.name, used[0].getAddress().getHostAddress(), used[0].getPort());
                tvs.peers.save(saved);
                tvs.changed();
                view.paired(saved);
            } catch (Link.Failure e) {
                view.failed(e.reason);
            } catch (InterruptedException e) {
                view.failed("cancelled");
            } catch (IOException e) {
                view.failed(Thread.currentThread().isInterrupted() ? "cancelled" : "timeout");
            } catch (GeneralSecurityException e) {
                view.failed("error");
            }
        }, "pair");
        thread.start();
    }

    void type(String code) { typed.offer(code); }

    void cancel() { thread.interrupt(); }
}
