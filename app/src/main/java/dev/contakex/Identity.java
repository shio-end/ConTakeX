package dev.contakex;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.security.cert.X509Certificate;
import java.util.Date;

final class Identity {
    private static final String ALIAS="contakex.peer.tls.v1";
    static synchronized MutualTls load() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator generator=KeyPairGenerator.getInstance("EC","AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                // Conscrypt may pass the pre-hashed TLS handshake to AndroidKeyStore.
                .setDigests(KeyProperties.DIGEST_NONE,KeyProperties.DIGEST_SHA256,
                        KeyProperties.DIGEST_SHA384,KeyProperties.DIGEST_SHA512)
                .setCertificateNotBefore(new Date(0))
                .setCertificateNotAfter(new Date(System.currentTimeMillis()+15L*366*86400000))
                .build());
            generator.generateKeyPair();
        }
        return new MutualTls((PrivateKey)store.getKey(ALIAS,null),(X509Certificate)store.getCertificate(ALIAS));
    }
}
