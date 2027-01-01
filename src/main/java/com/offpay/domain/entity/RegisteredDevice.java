package com.offpay.domain.entity;

import com.offpay.domain.enums.KeyAlgorithm;
import com.offpay.exception.DuplicateNonceException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.domain.Persistable;

/** Device id is supplied by the client, so {@link Persistable} avoids a needless SELECT on save(). */
@Entity
@Table(name = "registered_devices")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder
public class RegisteredDevice implements Persistable<UUID> {

    @Id
    @Column(name = "device_id", nullable = false, updatable = false)
    private UUID deviceId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, updatable = false)
    private Account account;

    @Column(name = "public_key_pem", nullable = false, columnDefinition = "text")
    private String publicKeyPem;

    @Enumerated(EnumType.STRING)
    @Column(name = "key_algorithm", nullable = false, length = 16)
    private KeyAlgorithm keyAlgorithm;

    @Column(name = "last_seen_nonce", nullable = false)
    @Builder.Default
    private long lastSeenNonce = 0L;

    @Setter
    @Column(name = "active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Transient
    @Getter(AccessLevel.NONE)
    @Builder.Default
    private boolean newEntity = true;

    /** Replaces the device key; last_seen_nonce is intentionally preserved. */
    public void rotateKey(String newPublicKeyPem, KeyAlgorithm newAlgorithm) {
        this.publicKeyPem = newPublicKeyPem;
        this.keyAlgorithm = newAlgorithm;
    }

    /** Nonces must be strictly increasing per device. */
    public void advanceNonce(long nonce) {
        if (nonce <= lastSeenNonce) {
            throw new DuplicateNonceException(deviceId, nonce);
        }
        lastSeenNonce = nonce;
    }

    @Override
    public UUID getId() {
        return deviceId;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        newEntity = false;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
