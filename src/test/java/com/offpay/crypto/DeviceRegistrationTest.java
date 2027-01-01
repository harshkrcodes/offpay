package com.offpay.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.offpay.device.DeviceKeyService;
import com.offpay.device.DeviceRegistrationResponse;
import com.offpay.device.RegisterDeviceRequest;
import com.offpay.domain.entity.Account;
import com.offpay.domain.entity.RegisteredDevice;
import com.offpay.domain.enums.AccountStatus;
import com.offpay.domain.enums.KeyAlgorithm;
import com.offpay.exception.CryptoException;
import com.offpay.exception.DeviceRegistrationException;
import com.offpay.exception.InvalidAccountStateException;
import com.offpay.exception.ResourceNotFoundException;
import com.offpay.repository.AccountRepository;
import com.offpay.repository.RegisteredDeviceRepository;
import java.security.KeyPair;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DeviceRegistrationTest {

    private static KeyPair validKeys;

    @Mock
    AccountRepository accountRepository;
    @Mock
    RegisteredDeviceRepository deviceRepository;

    private DeviceKeyService service;
    private final UUID accountId = UUID.randomUUID();
    private final UUID deviceId = UUID.randomUUID();

    @BeforeAll
    static void keys() {
        validKeys = CryptoTestKeys.rsa(2048);
    }

    @BeforeEach
    void setUp() {
        service = new DeviceKeyService(accountRepository, deviceRepository);
    }

    private Account account(UUID id, AccountStatus status) {
        return Account.builder().id(id).handle("h-" + id).currency("INR").status(status).build();
    }

    private RegisterDeviceRequest request(KeyPair keys, KeyAlgorithm algorithm) {
        return new RegisterDeviceRequest(deviceId, accountId, CryptoTestKeys.publicPem(keys), algorithm);
    }

    @ParameterizedTest
    @ValueSource(ints = {512, 1024, 1536})
    void keysSmallerThan2048BitsAreRejectedBeforeAnyLookup(int bits) {
        RegisterDeviceRequest weak = request(CryptoTestKeys.rsa(bits), KeyAlgorithm.RSA_2048);

        assertThatThrownBy(() -> service.register(weak))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode").isEqualTo("WEAK_KEY");
        verifyNoInteractions(accountRepository, deviceRepository);
    }

    @Test
    void garbagePemAndNonRsaAlgorithmAreRejected() {
        var garbage = new RegisterDeviceRequest(deviceId, accountId, "-----BEGIN PUBLIC KEY-----\nAAAA\n"
                + "-----END PUBLIC KEY-----", KeyAlgorithm.RSA_2048);
        assertThatThrownBy(() -> service.register(garbage))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode").isEqualTo("INVALID_PUBLIC_KEY");

        assertThatThrownBy(() -> service.register(request(validKeys, KeyAlgorithm.ED25519)))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode").isEqualTo("UNSUPPORTED_KEY_ALGORITHM");
        verifyNoInteractions(accountRepository, deviceRepository);
    }

    @Test
    void registersNewDeviceWithCanonicalPem() {
        Account account = account(accountId, AccountStatus.ACTIVE);
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(account));
        when(deviceRepository.findByIdForUpdate(deviceId)).thenReturn(Optional.empty());
        when(deviceRepository.save(any(RegisteredDevice.class))).thenAnswer(i -> i.getArgument(0));

        DeviceRegistrationResponse response = service.register(request(validKeys, KeyAlgorithm.RSA_2048));

        ArgumentCaptor<RegisteredDevice> saved = ArgumentCaptor.forClass(RegisteredDevice.class);
        verify(deviceRepository).save(saved.capture());
        assertThat(saved.getValue().getPublicKeyPem()).startsWith("-----BEGIN PUBLIC KEY-----");
        assertThat(saved.getValue().getAccount()).isSameAs(account);
        assertThat(response.created()).isTrue();
        assertThat(response.keySizeBits()).isEqualTo(2048);
        assertThat(response.publicKeyFingerprintSha256())
                .isEqualTo(PemUtils.fingerprintSha256Hex(validKeys.getPublic()));
    }

    @Test
    void unknownAccountIsNotFound() {
        when(accountRepository.findById(accountId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.register(request(validKeys, KeyAlgorithm.RSA_2048)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(deviceRepository, never()).save(any());
    }

    @Test
    void inactiveAccountIsRejected() {
        when(accountRepository.findById(accountId))
                .thenReturn(Optional.of(account(accountId, AccountStatus.SUSPENDED)));

        assertThatThrownBy(() -> service.register(request(validKeys, KeyAlgorithm.RSA_2048)))
                .isInstanceOf(InvalidAccountStateException.class);
        verify(deviceRepository, never()).save(any());
    }

    @Test
    void deviceOwnedByAnotherAccountCannotBeTakenOver() {
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(account(accountId, AccountStatus.ACTIVE)));
        RegisteredDevice existing = RegisteredDevice.builder().deviceId(deviceId)
                .account(account(UUID.randomUUID(), AccountStatus.ACTIVE))
                .publicKeyPem("irrelevant").keyAlgorithm(KeyAlgorithm.RSA_2048).build();
        when(deviceRepository.findByIdForUpdate(deviceId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.register(request(validKeys, KeyAlgorithm.RSA_2048)))
                .isInstanceOf(DeviceRegistrationException.class);
    }

    @Test
    void sameAccountMayRotateKeyAndNonceIsPreserved() {
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(account(accountId, AccountStatus.ACTIVE)));
        RegisteredDevice existing = RegisteredDevice.builder().deviceId(deviceId)
                .account(account(accountId, AccountStatus.ACTIVE))
                .publicKeyPem(CryptoTestKeys.publicPem(CryptoTestKeys.rsa(2048)))
                .keyAlgorithm(KeyAlgorithm.RSA_2048).lastSeenNonce(99L).build();
        when(deviceRepository.findByIdForUpdate(deviceId)).thenReturn(Optional.of(existing));

        DeviceRegistrationResponse response = service.register(request(validKeys, KeyAlgorithm.RSA_2048));

        assertThat(response.created()).isFalse();
        assertThat(response.keyRotated()).isTrue();
        assertThat(existing.getPublicKeyPem()).isEqualTo(CryptoTestKeys.publicPem(validKeys));
        assertThat(existing.getLastSeenNonce()).isEqualTo(99L);
    }

    @Test
    void deactivatedDeviceCannotBeReRegistered() {
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(account(accountId, AccountStatus.ACTIVE)));
        RegisteredDevice existing = RegisteredDevice.builder().deviceId(deviceId)
                .account(account(accountId, AccountStatus.ACTIVE))
                .publicKeyPem("irrelevant").keyAlgorithm(KeyAlgorithm.RSA_2048).active(false).build();
        when(deviceRepository.findByIdForUpdate(deviceId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.register(request(validKeys, KeyAlgorithm.RSA_2048)))
                .isInstanceOf(DeviceRegistrationException.class);
    }
}
