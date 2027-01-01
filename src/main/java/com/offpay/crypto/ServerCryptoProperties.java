package com.offpay.crypto;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param privateKeyPem   PKCS#8 RSA-2048 private key (PEM or bare Base64)
 * @param publicKeyPem    X.509 RSA-2048 public key (PEM or bare Base64)
 * @param allowEphemeral  when no keys are configured, generate a throw-away keypair (dev/test only).
 *                        Set to false in production so a missing key fails startup.
 */
@ConfigurationProperties(prefix = "offpay.crypto.server")
public record ServerCryptoProperties(
        String privateKeyPem,
        String publicKeyPem,
        @DefaultValue("true") boolean allowEphemeral) {
}
