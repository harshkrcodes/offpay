package com.offpay.device;

import com.offpay.domain.enums.KeyAlgorithm;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record RegisterDeviceRequest(
        @NotNull UUID deviceId,
        @NotNull UUID accountId,
        @NotBlank @Size(max = 4096) String publicKeyPem,
        @NotNull KeyAlgorithm keyAlgorithm) {
}
