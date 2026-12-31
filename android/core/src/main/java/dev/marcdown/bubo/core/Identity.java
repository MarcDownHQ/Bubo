package dev.marcdown.bubo.core;

import android.annotation.SuppressLint;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.Provider;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509ExtendedTrustManager;

public final class Identity {
    private static final String ALIAS = "identity";
    private static final String[] PROTOCOLS = {"TLSv1.3"};

    public final String fingerprint;
    private final SSLContext context;

    public Identity(PrivateKey key, X509Certificate certificate) throws GeneralSecurityException {
        this(key, certificate, null);
    }

    public Identity(PrivateKey key, X509Certificate certificate, Provider tls) throws GeneralSecurityException {
        fingerprint = fingerprint(certificate);
        context = tls == null ? SSLContext.getInstance("TLSv1.3") : SSLContext.getInstance("TLSv1.3", tls);
        context.init(new KeyManager[]{new OwnKey(key, certificate)}, new TrustManager[]{new AnyPeer()}, null);
    }

    public static Identity load() throws GeneralSecurityException, IOException { return load(null); }

    public static synchronized Identity load(Provider tls) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                .build());
            generator.generateKeyPair();
        }
        return new Identity((PrivateKey) store.getKey(ALIAS, null), (X509Certificate) store.getCertificate(ALIAS), tls);
    }

    public SSLServerSocket listen(InetSocketAddress address) throws IOException {
        SSLServerSocket server = (SSLServerSocket) context.getServerSocketFactory().createServerSocket();
        server.setReuseAddress(true);
        server.setEnabledProtocols(PROTOCOLS);
        server.setNeedClientAuth(true);
        server.bind(address);
        return server;
    }

    public SSLSocket secure(Socket socket) throws IOException {
        SSLSocket secure = (SSLSocket) context.getSocketFactory()
            .createSocket(socket, socket.getInetAddress().getHostAddress(), socket.getPort(), true);
        secure.setEnabledProtocols(PROTOCOLS);
        secure.startHandshake();
        return secure;
    }

    public static String peer(SSLSocket socket) throws IOException {
        try {
            return fingerprint((X509Certificate) socket.getSession().getPeerCertificates()[0]);
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private static String fingerprint(X509Certificate certificate) throws CertificateException {
        return Pairing.hex(Pairing.sha256(certificate.getEncoded()));
    }

    private static final class OwnKey extends X509ExtendedKeyManager {
        private final PrivateKey key;
        private final X509Certificate certificate;

        OwnKey(PrivateKey key, X509Certificate certificate) {
            this.key = key;
            this.certificate = certificate;
        }

        private static String pick(String... types) {
            for (String type : types) if (type.startsWith("EC")) return ALIAS;
            return null;
        }

        @Override public String[] getClientAliases(String type, Principal[] issuers) { return new String[]{ALIAS}; }
        @Override public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) { return pick(types); }
        @Override public String[] getServerAliases(String type, Principal[] issuers) { return new String[]{ALIAS}; }
        @Override public String chooseServerAlias(String type, Principal[] issuers, Socket socket) { return pick(type); }
        @Override public String chooseEngineClientAlias(String[] types, Principal[] issuers, SSLEngine engine) { return pick(types); }
        @Override public String chooseEngineServerAlias(String type, Principal[] issuers, SSLEngine engine) { return pick(type); }
        @Override public X509Certificate[] getCertificateChain(String alias) { return new X509Certificate[]{certificate}; }
        @Override public PrivateKey getPrivateKey(String alias) { return key; }
    }

    // Peers are self-signed. Callers must compare Identity.peer() with the fingerprint saved at pairing.
    @SuppressLint({"CustomX509TrustManager", "TrustAllX509TrustManager"})
    private static final class AnyPeer extends X509ExtendedTrustManager {
        @Override public void checkClientTrusted(X509Certificate[] chain, String type) {}
        @Override public void checkClientTrusted(X509Certificate[] chain, String type, Socket socket) {}
        @Override public void checkClientTrusted(X509Certificate[] chain, String type, SSLEngine engine) {}
        @Override public void checkServerTrusted(X509Certificate[] chain, String type) {}
        @Override public void checkServerTrusted(X509Certificate[] chain, String type, Socket socket) {}
        @Override public void checkServerTrusted(X509Certificate[] chain, String type, SSLEngine engine) {}
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}
