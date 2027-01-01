package com.offpay.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalFallbackAuditArchiveServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-07T10:15:30Z"), ZoneOffset.UTC);

    @TempDir
    Path tempDir;

    @Test
    void writesPacketUnderDatePartitionedKey() throws Exception {
        var service = new LocalFallbackAuditArchiveService(tempDir.toString(), clock);
        UUID id = UUID.randomUUID();

        String key = service.archiveQuarantinedPacket(id, "{\"a\":1}");

        assertThat(key).isEqualTo("quarantine/2026/12/07/" + id + ".json");
        assertThat(Files.readString(tempDir.resolve(key))).isEqualTo("{\"a\":1}");
    }

    @Test
    void secondArchiveOfSameIdKeepsOriginalAndDoesNotThrow() throws Exception {
        var service = new LocalFallbackAuditArchiveService(tempDir.toString(), clock);
        UUID id = UUID.randomUUID();

        String key = service.archiveQuarantinedPacket(id, "{\"v\":1}");
        service.archiveQuarantinedPacket(id, "{\"v\":2}");

        assertThat(Files.readString(tempDir.resolve(key))).isEqualTo("{\"v\":1}");
    }
}
