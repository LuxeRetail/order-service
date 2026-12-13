package com.luxeretail.order.customer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

/** Caches client-credentials tokens; no AWS access keys or JWTs are persisted. */
@Component
public final class ServiceTokenProvider {
    private final String localToken, endpoint, clientId, clientSecret, scope;
    private final RestClient client;
    private final Clock clock;
    private String cached;
    private Instant refreshAt = Instant.MIN;

    @org.springframework.beans.factory.annotation.Autowired
    public ServiceTokenProvider(
            @Value("${app.user-service.token:}") String localToken,
            @Value("${COGNITO_TOKEN_URL:}") String endpoint,
            @Value("${COGNITO_SERVICE_CLIENT_ID:}") String clientId,
            @Value("${COGNITO_SERVICE_CLIENT_SECRET:}") String clientSecret,
            @Value("${COGNITO_SERVICE_SCOPE:}") String scope) {
        this(localToken, endpoint, clientId, clientSecret, scope, Clock.systemUTC());
    }

    ServiceTokenProvider(String localToken, String endpoint, String clientId,
                         String clientSecret, String scope, Clock clock) {
        this.localToken = localToken;
        this.endpoint = endpoint;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.scope = scope;
        this.clock = clock;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(5000);
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    public synchronized String token() {
        if (endpoint.isBlank()) {
            if (!localToken.isBlank()) return localToken;
            throw unavailable();
        }
        if (clientId.isBlank() || clientSecret.isBlank() || scope.isBlank()) throw unavailable();
        if (cached != null && clock.instant().isBefore(refreshAt)) return cached;
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("scope", scope);
        try {
            Instant requestedAt = clock.instant();
            Token response = client.post().uri(endpoint)
                    .headers(headers -> headers.setBasicAuth(clientId, clientSecret))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                    .retrieve().body(Token.class);
            if (response == null || response.accessToken() == null || response.accessToken().isBlank()
                    || response.expiresIn() <= 0 || !"Bearer".equalsIgnoreCase(response.tokenType())) {
                throw unavailable();
            }
            cached = response.accessToken();
            long margin = Math.min(60, Math.max(1, response.expiresIn() / 10));
            refreshAt = requestedAt.plusSeconds(Math.max(0, response.expiresIn() - margin));
            return cached;
        } catch (RestClientException error) {
            // Do not attach OAuth response bodies: they can contain credentials.
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Service authentication is unavailable");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Token(@JsonProperty("access_token") String accessToken,
                 @JsonProperty("expires_in") long expiresIn,
                 @JsonProperty("token_type") String tokenType) {}
}
