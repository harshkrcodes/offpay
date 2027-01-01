package com.offpay.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.offpay.exception.AuditArchiveException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

class S3AuditArchiveServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-07T23:59:59Z"), ZoneOffset.UTC);
    private final S3Client s3 = mock(S3Client.class);
    private final S3StorageProperties props = new S3StorageProperties(true, "ap-south-1", "audit-bucket", "quarantine");

    @Test
    void uploadsJsonObjectAndReturnsKey() {
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());
        var service = new S3AuditArchiveService(s3, props, clock);
        UUID id = UUID.randomUUID();

        String key = service.archiveQuarantinedPacket(id, "{\"x\":true}");

        ArgumentCaptor<PutObjectRequest> captor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3).putObject(captor.capture(), any(RequestBody.class));
        assertThat(key).isEqualTo("quarantine/2026/12/07/" + id + ".json");
        assertThat(captor.getValue().bucket()).isEqualTo("audit-bucket");
        assertThat(captor.getValue().key()).isEqualTo(key);
        assertThat(captor.getValue().contentType()).isEqualTo("application/json");
        assertThat(captor.getValue().ifNoneMatch()).isEqualTo("*");
    }

    @Test
    void existingObjectIsTreatedAsAlreadyArchived() {
        S3Exception precondition = (S3Exception) S3Exception.builder().statusCode(412).message("exists").build();
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class))).thenThrow(precondition);
        var service = new S3AuditArchiveService(s3, props, clock);
        UUID id = UUID.randomUUID();

        assertThat(service.archiveQuarantinedPacket(id, "{}")).endsWith(id + ".json");
    }

    @Test
    void otherS3FailuresSurfaceAsAuditArchiveException() {
        S3Exception denied = (S3Exception) S3Exception.builder().statusCode(403).message("denied").build();
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class))).thenThrow(denied);
        var service = new S3AuditArchiveService(s3, props, clock);

        assertThatThrownBy(() -> service.archiveQuarantinedPacket(UUID.randomUUID(), "{}"))
                .isInstanceOf(AuditArchiveException.class);
    }

    @Test
    void blankBucketFailsFast() {
        var bad = new S3StorageProperties(true, "ap-south-1", "", "quarantine");
        assertThatThrownBy(() -> new S3AuditArchiveService(s3, bad, clock))
                .isInstanceOf(IllegalStateException.class);
    }
}
