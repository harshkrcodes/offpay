package com.offpay.audit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "storage.s3")
public record S3StorageProperties(
        boolean enabled,
        String region,
        String bucket,
        @DefaultValue("quarantine") String keyPrefix) {
}
