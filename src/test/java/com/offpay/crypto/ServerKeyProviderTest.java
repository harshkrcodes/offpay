package com.offpay.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ServerKeyProviderTest {

    private static KeyPair pair;

    @BeforeAll
    static void keys() {
        pair = CryptoTestKeys.rsa(2048);
    }

    @Test
    void generatesEphemeralKeyWhenNoneConfiguredAndAllowed() {
        ServerKeyProvider provider = CryptoTestKeys.ephemeralProvider();

        assertThat(provider.isEphemeral()).isTrue();
        assertThat(provider.getPublicKey().getModulus().bitLength()).isEqualTo(2048);
        assertThat(provider.getFingerprintSha256()).matches("^[0-9a-f]{64}$");
    }

    @Test
    void loadsConfiguredPemKeypair() {
        var props = new ServerCryptoProperties(CryptoTestKeys.privatePem(pair), CryptoTestKeys.publicPem(pair), false);

        ServerKeyProvider provider = new ServerKeyProvider(props);

        assertThat(provider.isEphemeral()).isFalse();
        assertThat(provider.getFingerprintSha256()).isEqualTo(PemUtils.fingerprintSha256Hex(pair.getPublic()));
        assertThat(provider.getPublicKeyPem()).startsWith("-----BEGIN PUBLIC KEY-----");
    }

    @Test
    void acceptsBareBase64AndEnvVarEscapedNewlines() {
        String escapedPrivate = CryptoTestKeys.privatePem(pair).replace("\n", "\\n");
        String barePublic = java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());

        ServerKeyProvider provider = new ServerKeyProvider(new ServerCryptoProperties(escapedPrivate, barePublic, false));

        assertThat(provider.getFingerprintSha256()).isEqualTo(PemUtils.fingerprintSha256Hex(pair.getPublic()));
    }

    @Test
    void failsFastWhenKeysMissingAndEphemeralDisallowed() {
        assertThatThrownBy(() -> new ServerKeyProvider(new ServerCryptoProperties("", "", false)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void failsWhenOnlyOneHalfIsConfigured() {
        assertThatThrownBy(() -> new ServerKeyProvider(
                new ServerCryptoProperties(CryptoTestKeys.privatePem(pair), null, true)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void failsWhenKeysDoNotMatchOrAreNot2048Bits() {
        KeyPair other = CryptoTestKeys.rsa(2048);
        assertThatThrownBy(() -> new ServerKeyProvider(
                new ServerCryptoProperties(CryptoTestKeys.privatePem(pair), CryptoTestKeys.publicPem(other), false)))
                .isInstanceOf(IllegalStateException.class);

        KeyPair weak = CryptoTestKeys.rsa(1024);
        assertThatThrownBy(() -> new ServerKeyProvider(
                new ServerCryptoProperties(CryptoTestKeys.privatePem(weak), CryptoTestKeys.publicPem(weak), false)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void controllerExposesPemAndFingerprint() {
        ServerKeyProvider provider = CryptoTestKeys.ephemeralProvider();

        ServerPublicKeyResponse response = new CryptoController(provider).serverPublicKey();

        assertThat(response.publicKeyPem()).isEqualTo(provider.getPublicKeyPem());
        assertThat(response.fingerprintSha256()).isEqualTo(provider.getFingerprintSha256());
        assertThat(response.keySizeBits()).isEqualTo(2048);
        assertThat(response.ephemeral()).isTrue();
    }

    @Test
    void payloadHasherIsDeterministicLowercaseHex() {
        var fields = new PayloadHasher.PaymentFields(java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"),
                java.util.UUID.fromString("00000000-0000-0000-0000-000000000002"),
                new java.math.BigDecimal("10.5"), "INR");

        assertThat(new String(PayloadHasher.canonicalBytes(fields), java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo("v1|00000000-0000-0000-0000-000000000001|00000000-0000-0000-0000-000000000002|10.5000|INR");
        assertThat(PayloadHasher.sha256Hex(fields)).isEqualTo(PayloadHasher.sha256Hex(fields)).matches("^[0-9a-f]{64}$");
    }
}
