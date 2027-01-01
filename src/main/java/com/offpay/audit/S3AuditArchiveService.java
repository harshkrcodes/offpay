package com.offpay.audit;

import com.offpay.exception.AuditArchiveException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;

@Slf4j
@Service
@ConditionalOnProperty(name = "storage.s3.enabled", havingValue = "true")
public class S3AuditArchiveService implements AuditArchiveService {

    private static final int PRECONDITION_FAILED = 412;

    private final S3Client s3Client;
    private final String bucket;
    private final String keyPrefix;
    private final Clock clock;

    public S3AuditArchiveService(S3Client s3Client, S3StorageProperties properties, Clock clock) {
        if (!StringUtils.hasText(properties.bucket())) {
            throw new IllegalStateException(
                    "storage.s3.enabled=true requires storage.s3.bucket (env S3_AUDIT_BUCKET) to be set");
        }
        this.s3Client = s3Client;
        this.bucket = properties.bucket();
        this.keyPrefix = properties.keyPrefix();
        this.clock = clock;
    }

    @Override
    public String archiveQuarantinedPacket(UUID quarantineId, String jsonPayload) {
        Objects.requireNonNull(quarantineId, "quarantineId");
        Objects.requireNonNull(jsonPayload, "jsonPayload");

        String key = ArchiveKeys.quarantineKey(keyPrefix, clock.instant(), quarantineId);
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType("application/json")
                .serverSideEncryption(ServerSideEncryption.AES256)
                .metadata(Map.of("quarantine-id", quarantineId.toString()))
                // Conditional write: never overwrite an existing archived object.
                .ifNoneMatch("*")
                .build();
        try {
            s3Client.putObject(request, RequestBody.fromString(jsonPayload, StandardCharsets.UTF_8));
            log.info("Archived quarantined packet {} to s3://{}/{}", quarantineId, bucket, key);
        } catch (S3Exception e) {
            if (e.statusCode() == PRECONDITION_FAILED) {
                log.warn("Quarantined packet {} already archived at s3://{}/{}; keeping original object",
                        quarantineId, bucket, key);
            } else {
                throw new AuditArchiveException("Failed to archive quarantined packet " + quarantineId, e);
            }
        } catch (SdkException e) {
            throw new AuditArchiveException("Failed to archive quarantined packet " + quarantineId, e);
        }
        return key;
    }
}
