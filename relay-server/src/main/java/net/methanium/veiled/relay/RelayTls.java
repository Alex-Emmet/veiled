package net.methanium.veiled.relay;

import java.nio.file.Files;
import java.security.*;
import java.security.cert.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.*;
import javax.net.ssl.*;

final class RelayTls {
    private RelayTls() {}
    static SSLContext context(RelayConfiguration config) throws Exception {
        if (Files.size(config.certificate()) > 128*1024 || Files.size(config.privateKey()) > 32*1024) throw new IllegalArgumentException("TLS material limit");
        java.security.cert.Certificate[] chain;
        try (var in = Files.newInputStream(config.certificate())) { chain = CertificateFactory.getInstance("X.509").generateCertificates(in).toArray(java.security.cert.Certificate[]::new); }
        String pem = Files.readString(config.privateKey());
        if (!pem.contains("-----BEGIN PRIVATE KEY-----")) throw new IllegalArgumentException("An unencrypted PKCS8 private key is required");
        byte[] encoded = Base64.getMimeDecoder().decode(pem.replace("-----BEGIN PRIVATE KEY-----","").replace("-----END PRIVATE KEY-----",""));
        PrivateKey key = KeyFactory.getInstance(chain[0].getPublicKey().getAlgorithm()).generatePrivate(new PKCS8EncodedKeySpec(encoded));
        KeyStore store = KeyStore.getInstance("PKCS12"); store.load(null,null); store.setKeyEntry("relay",key,new char[0],chain);
        var factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); factory.init(store,new char[0]);
        SSLContext context = SSLContext.getInstance("TLS"); context.init(factory.getKeyManagers(),null,new SecureRandom()); return context;
    }
}
