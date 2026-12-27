package dev.marcdown.bubo.core;

import java.io.File;
import java.io.FileInputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;

final class Fakes {
    static final InetSocketAddress LOOPBACK = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);

    static Identity identity() throws Exception {
        File file = File.createTempFile("identity", ".p12");
        file.delete();
        String keytool = System.getProperty("java.home") + "/bin/keytool";
        new ProcessBuilder(keytool, "-genkeypair", "-alias", "me", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=test",
            "-storetype", "PKCS12", "-storepass", "secret", "-keystore", file.getPath()).redirectErrorStream(true).redirectOutput(new File("/dev/null")).start().waitFor();
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (FileInputStream in = new FileInputStream(file)) { store.load(in, "secret".toCharArray()); }
        file.delete();
        return new Identity((PrivateKey) store.getKey("me", "secret".toCharArray()), (X509Certificate) store.getCertificate("me"));
    }
}
