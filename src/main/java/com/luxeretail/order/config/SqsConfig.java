package com.luxeretail.order.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

import java.net.URI;

@Configuration
@EnableConfigurationProperties({AwsSqsProperties.class, OutboxPublisherProperties.class})
public class SqsConfig {

    @Bean
    public SqsClient sqsClient(AwsSqsProperties properties) {
        var builder = SqsClient.builder()
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(credentials(properties))
                .httpClientBuilder(UrlConnectionHttpClient.builder());

        String endpoint = properties.getSqs().getEndpoint();
        if (endpoint != null && !endpoint.isBlank()) {
            // Local ElasticMQ (or LocalStack) instead of real AWS endpoints.
            builder.endpointOverride(URI.create(endpoint));
        }
        return builder.build();
    }

    /**
     * Static credentials for local ElasticMQ; the AWS default chain (ECS task role,
     * environment, shared profile) when no static keys are configured. This keeps
     * hosted deployments free of long-lived access keys.
     */
    private static AwsCredentialsProvider credentials(AwsSqsProperties properties) {
        String accessKey = properties.getAccessKey();
        String secretKey = properties.getSecretKey();
        if (isBlank(accessKey) || isBlank(secretKey)) {
            return DefaultCredentialsProvider.create();
        }
        return StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
