package com.offpay.audit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Used when {@code storage.s3.enabled} is false (local dev, CI). Writes the packet to a local
 * directory using the same key layout as S3 and never fails the caller: archiving problems are logged.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "storage.s3.enabled", havingValue = "false", matchIfMissing = true)
public class LocalFallbackAuditArchiveService implements AuditArchiveService {

    private final Path baseDirectory;
    private final Clock clock;

    public LocalFallbackAuditArchiveService(
            @Value("${storage.local.directory:${java.io.tmpdir}/offpay-audit}") String directory,
            Clock clock) {
        this.baseDirectory = Path.of(directory);
        this.clock = clock;
    }

    @Override
    public String archiveQuarantinedPacket(UUID quarantineId, String jsonPayload) {
        Objects.requireNonNull(quarantineId, "quarantineId");
        Objects.requireNonNull(jsonPayload, "jsonPayload");

        String key = ArchiveKeys.quarantineKey("quarantine", clock.instant(), quarantineId);
        Path target = baseDirectory.resolve(key);
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, jsonPayload, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            log.info("S3 disabled; archived quarantined packet {} locally at {}", quarantineId, target);
        } catch (FileAlreadyExistsException e) {
            log.warn("Quarantined packet {} already archived locally at {}", quarantineId, target);
        } catch (IOException e) {
            log.warn("S3 disabled and local archive write failed for packet {} ({} bytes): {}",
                    quarantineId, jsonPayload.length(), e.getMessage());
        }
        return key;
    }
}
