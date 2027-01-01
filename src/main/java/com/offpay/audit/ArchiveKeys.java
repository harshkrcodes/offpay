package com.offpay.audit;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** Builds {@code {prefix}/{yyyy}/{MM}/{dd}/{quarantineId}.json} using UTC dates. */
final class ArchiveKeys {

    private static final DateTimeFormatter DATE_PATH =
            DateTimeFormatter.ofPattern("yyyy/MM/dd").withZone(ZoneOffset.UTC);

    private ArchiveKeys() {
    }

    static String quarantineKey(String prefix, Instant at, UUID quarantineId) {
        String cleaned = prefix == null ? "" : prefix.replaceAll("^/+|/+$", "");
        String base = cleaned.isEmpty() ? "quarantine" : cleaned;
        return base + "/" + DATE_PATH.format(at) + "/" + quarantineId + ".json";
    }
}
