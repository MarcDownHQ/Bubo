package dev.marcdown.bubo.core;

import java.net.Inet6Address;
import java.net.InetAddress;

public final class Lan {
    private Lan() {}

    public static boolean local(InetAddress address) {
        return address != null && (address.isSiteLocalAddress() || address.isLinkLocalAddress() || address.isLoopbackAddress()
            || address instanceof Inet6Address && (address.getAddress()[0] & 0xfe) == 0xfc);
    }
}
