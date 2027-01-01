package com.offpay.crypto;

import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/crypto")
@RequiredArgsConstructor
public class CryptoController {

    private final ServerKeyProvider serverKeyProvider;

    /** Public by design: clients need it to wrap AES session keys. Pin the fingerprint out-of-band. */
    @GetMapping(value = "/server-public-key", produces = MediaType.APPLICATION_JSON_VALUE)
    public ServerPublicKeyResponse serverPublicKey() {
        return new ServerPublicKeyResponse(
                serverKeyProvider.getPublicKeyPem(),
                serverKeyProvider.getFingerprintSha256(),
                "RSA",
                ServerKeyProvider.REQUIRED_KEY_BITS,
                "RSA/ECB/OAEPWithSHA-256AndMGF1Padding (OAEP digest SHA-256, MGF1 SHA-256, empty label)",
                "AES-256-GCM (96-bit IV, 128-bit tag)",
                serverKeyProvider.isEphemeral());
    }
}
