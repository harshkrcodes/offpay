package com.offpay.crypto;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

final class CryptoTestKeys {

    private CryptoTestKeys() {
    }

    static KeyPair rsa(int bits) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(bits);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String publicPem(KeyPair pair) {
        return PemUtils.toPem(pair.getPublic());
    }

    static String privatePem(KeyPair pair) {
        return "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
    }

    static ServerKeyProvider ephemeralProvider() {
        return new ServerKeyProvider(new ServerCryptoProperties(null, null, true));
    }
}
