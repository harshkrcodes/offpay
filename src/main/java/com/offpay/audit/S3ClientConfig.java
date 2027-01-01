package com.offpay.audit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

@Configuration
@ConditionalOnProperty(name = "storage.s3.enabled", havingValue = "true")
public class S3ClientConfig {

    /**
     * Credentials come from the default provider chain (EC2/ECS/EKS IAM roles, env, profile),
     * so no keys are ever configured in this application.
     */
    @Bean(destroyMethod = "close")
    public S3Client s3Client(S3StorageProperties properties) {
        S3ClientBuilder builder = S3Client.builder()
                .credentialsProvider(DefaultCredentialsProvider.create());
        if (StringUtils.hasText(properties.region())) {
            builder.region(Region.of(properties.region()));
        }
        return builder.build();
    }
}
