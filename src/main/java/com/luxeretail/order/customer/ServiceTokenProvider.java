package com.luxeretail.order.customer;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Supplies the OAuth2 bearer token used for service-to-service calls.
 *
 * <p>Production uses a Cognito client-credentials token that is refreshed before
 * expiry. Local development can inject a minted dev token through
 * {@code USER_SERVICE_TOKEN}.</p>
 */
@Component
public final class ServiceTokenProvider {

    private final String staticToken;
    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;
    private final String scope;
    private final RestClient client;
    private volatile Cached cached;

    @Autowired
    public ServiceTokenProvider(
            @Value("${app.service-auth.static-token:${USER_SERVICE_TOKEN:}}") String staticToken,
            @Value("${app.service-auth.token-uri:${COGNITO_TOKEN_URI:}}") String tokenUri,
            @Value("${app.service-auth.client-id:${COGNITO_M2M_CLIENT_ID:}}") String clientId,
            @Value("${app.service-auth.client-secret:${COGNITO_M2M_CLIENT_SECRET:}}") String clientSecret,
            @Value("${app.service-auth.scope:}") String scope) {
        this.staticToken = blank(staticToken);
        this.tokenUri = blank(tokenUri);
        this.clientId = blank(clientId);
        this.clientSecret = blank(clientSecret);
        this.scope = blank(scope);
        this.client = RestClient.builder().build();
    }

    public static ServiceTokenProvider fixed(String token) {
        return new ServiceTokenProvider(token, "", "", "", "");
    }

    public boolean configured() {
        return !staticToken.isBlank() || hasClientCredentials();
    }

    public String token() {
        if (!staticToken.isBlank()) {
            return staticToken;
        }
        Cached current = cached;
        if (current != null && Instant.now().isBefore(current.refreshAt())) {
            return current.token();
        }
        synchronized (this) {
            current = cached;
            if (current != null && Instant.now().isBefore(current.refreshAt())) {
                return current.token();
            }
            Cached fetched = fetch();
            cached = fetched;
            return fetched.token();
        }
    }

    private Cached fetch() {
        if (!hasClientCredentials()) {
            throw new IllegalStateException("Service credentials are not configured "
                    + "(set COGNITO_TOKEN_URI, COGNITO_M2M_CLIENT_ID and COGNITO_M2M_CLIENT_SECRET)");
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        if (!scope.isBlank()) {
            form.add("scope", scope);
        }
        try {
            TokenResponse response = client.post().uri(tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .headers(headers -> headers.setBasicAuth(clientId, clientSecret))
                    .body(form)
                    .retrieve()
                    .body(TokenResponse.class);
            if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
                throw new IllegalStateException("Token endpoint returned no access_token");
            }
            long ttl = response.expiresIn() > 0 ? response.expiresIn() : 300;
            Instant refreshAt = Instant.now().plusSeconds(ttl)
                    .minusSeconds(Math.min(60, Math.max(5, ttl / 10)));
            return new Cached(response.accessToken(), refreshAt);
        } catch (RestClientException failure) {
            throw new IllegalStateException("Service token request failed: "
                    + failure.getClass().getSimpleName());
        }
    }

    private boolean hasClientCredentials() {
        return !tokenUri.isBlank() && !clientId.isBlank() && !clientSecret.isBlank();
    }

    private static String blank(String value) {
        return value == null ? "" : value.trim();
    }

    private record Cached(String token, Instant refreshAt) {
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(
            @com.fasterxml.jackson.annotation.JsonProperty("access_token") String accessToken,
            @com.fasterxml.jackson.annotation.JsonProperty("expires_in") long expiresIn) {
    }
}
