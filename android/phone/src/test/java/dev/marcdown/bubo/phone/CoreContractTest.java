package dev.marcdown.bubo.phone;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import android.content.Context;
import dev.marcdown.bubo.core.Identity;
import dev.marcdown.bubo.core.Peers;
import java.io.IOException;
import java.security.PrivateKey;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import javax.net.ssl.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class CoreContractTest {
    @Test public void listingRepairsOnlyTheDamagedPairing() {
        Context context = RuntimeEnvironment.getApplication();
        var store = context.getSharedPreferences("peers", Context.MODE_PRIVATE);
        var peers = new Peers(context);
        var peer = new Peers.Peer("ab".repeat(32), "TV", "10.0.0.1", 46980);
        peers.save(peer);
        store.edit().putString("bad", "{").commit();
        assertEquals(1, peers.all().size());
        assertFalse(store.contains("bad"));
        assertEquals(peer.fingerprint, peers.find(peer.id()).fingerprint);
    }

    @Test public void malformedPeerCertificateIsAnIoFailure() throws Exception {
        SSLSocket socket = mock(SSLSocket.class);
        SSLSession session = mock(SSLSession.class);
        X509Certificate cert = mock(X509Certificate.class);
        when(socket.getSession()).thenReturn(session);
        when(session.getPeerCertificates()).thenReturn(new X509Certificate[]{cert});
        when(cert.getEncoded()).thenThrow(new CertificateEncodingException());
        IOException error = assertThrows(IOException.class, () -> Identity.peer(socket));
        assertTrue(error.getCause() instanceof CertificateEncodingException);
    }

    @Test public void bothTlsRolesOfferTheSameEllipticCurveIdentity() throws Exception {
        SSLContext context = mock(SSLContext.class);
        PrivateKey key = mock(PrivateKey.class);
        X509Certificate cert = mock(X509Certificate.class);
        when(cert.getEncoded()).thenReturn(new byte[]{1, 2, 3});
        try (var contexts = mockStatic(SSLContext.class)) {
            contexts.when(() -> SSLContext.getInstance("TLSv1.3")).thenReturn(context);
            new Identity(key, cert);
        }
        var keys = ArgumentCaptor.forClass(KeyManager[].class);
        var trusts = ArgumentCaptor.forClass(TrustManager[].class);
        verify(context).init(keys.capture(), trusts.capture(), isNull());
        var own = (X509ExtendedKeyManager) keys.getValue()[0];
        String alias = own.chooseEngineClientAlias(new String[]{"RSA", "EC"}, null, null);
        assertNotNull(alias);
        assertNull(own.chooseEngineServerAlias("RSA", null, null));
        assertEquals(alias, own.chooseEngineServerAlias("EC", null, null));
        assertArrayEquals(new String[]{alias}, own.getServerAliases("EC", null));
        assertArrayEquals(new String[]{alias}, own.getClientAliases("EC", null));
        assertSame(key, own.getPrivateKey(alias));
        assertSame(cert, own.getCertificateChain(alias)[0]);

        var trust = (X509ExtendedTrustManager) trusts.getValue()[0];
        assertEquals(0, trust.getAcceptedIssuers().length);
        X509Certificate[] chain = {cert};
        SSLEngine engine = mock(SSLEngine.class);
        trust.checkClientTrusted(chain, "EC");
        trust.checkServerTrusted(chain, "EC");
        trust.checkClientTrusted(chain, "EC", engine);
        trust.checkServerTrusted(chain, "EC", engine);
    }
}
