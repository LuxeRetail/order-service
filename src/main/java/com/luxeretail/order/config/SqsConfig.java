package com.luxeretail.order.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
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
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.getAccessKey(), properties.getSecretKey())))
                .httpClientBuilder(UrlConnectionHttpClient.builder());

        String endpoint = properties.getSqs().getEndpoint();
        if (endpoint != null && !endpoint.isBlank()) {
            // Local ElasticMQ (or LocalStack) instead of real AWS endpoints.
            builder.endpointOverride(URI.create(endpoint));
        }
        return builder.build();
    }
}
