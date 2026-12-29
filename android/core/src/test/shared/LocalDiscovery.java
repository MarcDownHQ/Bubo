package dev.marcdown.bubo.testing;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowNsdManager;

@Implements(NsdManager.class)
public class LocalDiscovery extends ShadowNsdManager {
    public static NsdManager.DiscoveryListener browser;
    public static NsdManager.ResolveListener resolver;
    public static NsdServiceInfo advertised;
    public static NsdManager.RegistrationListener receiver;

    @Implementation protected void discoverServices(String type, int protocol, NsdManager.DiscoveryListener listener) {
        browser = listener;
        listener.onDiscoveryStarted(type);
    }
    @Implementation protected void stopServiceDiscovery(NsdManager.DiscoveryListener listener) {
        browser = null;
        listener.onDiscoveryStopped("");
    }
    @Implementation protected void resolveService(NsdServiceInfo service, NsdManager.ResolveListener listener) {
        resolver = listener;
    }
    @Implementation protected void registerService(NsdServiceInfo service, int protocol, NsdManager.RegistrationListener listener) {
        advertised = service;
        receiver = listener;
        listener.onServiceRegistered(service);
    }
    @Implementation protected void unregisterService(NsdManager.RegistrationListener listener) {
        listener.onServiceUnregistered(advertised);
        advertised = null;
    }
}
