package dev.marcdown.bubo.testing;

import static org.mockito.Mockito.*;
import java.io.*;
import java.security.*;
import java.util.List;
import java.util.Map;

public final class DeviceKeys extends Provider implements AutoCloseable {
    private static KeyStore keys;

    public DeviceKeys() throws Exception {
        super("AndroidKeyStore", 1.0, "Ephemeral test credentials");
        if (keys == null) {
            File file = File.createTempFile("device", ".p12");
            file.delete();
            try {
                String tool = System.getProperty("java.home") + "/bin/keytool";
                int exit = new ProcessBuilder(tool, "-genkeypair", "-alias", "identity", "-keyalg", "EC",
                    "-groupname", "secp256r1", "-dname", "CN=localhost", "-storetype", "PKCS12",
                    "-storepass", "secret", "-keystore", file.getPath()).inheritIO().start().waitFor();
                if (exit != 0) throw new IOException("keytool: " + exit);
                keys = KeyStore.getInstance("PKCS12");
                try (InputStream in = new FileInputStream(file)) { keys.load(in, "secret".toCharArray()); }
            } finally { file.delete(); }
        }
        KeyStoreSpi store = mock(KeyStoreSpi.class);
        Key key = keys.getKey("identity", "secret".toCharArray());
        when(store.engineGetKey("identity", null)).thenReturn(key);
        when(store.engineGetCertificate("identity")).thenReturn(keys.getCertificate("identity"));
        when(store.engineContainsAlias("identity")).thenReturn(false, true);
        putService(service("KeyStore", "AndroidKeyStore", store));
        KeyPairGenerator generator = mock(KeyPairGenerator.class);
        when(generator.generateKeyPair()).thenReturn(new KeyPair(keys.getCertificate("identity").getPublicKey(), (PrivateKey) key));
        putService(service("KeyPairGenerator", "EC", generator));
        Security.insertProviderAt(this, Security.getProviders().length + 1);
    }

    private Service service(String type, String algorithm, Object value) {
        return new Service(this, type, algorithm, value.getClass().getName(), List.of(), Map.of()) {
            @Override public Object newInstance(Object ignored) { return value; }
        };
    }

    @Override public void close() { Security.removeProvider(getName()); }
}
