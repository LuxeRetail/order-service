package com.luxeretail.order.customer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.server.ResponseStatusException;

@Component
public final class HttpCheckoutCustomer implements CheckoutCustomer {
    private final RestClient client;
    private final ServiceTokenProvider tokens;
    @org.springframework.beans.factory.annotation.Autowired
    public HttpCheckoutCustomer(@Value("${app.user-service.base-url}") String baseUrl,
                                ServiceTokenProvider tokens) {
        this.tokens = tokens;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(5000);
        client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }
    /** Visible for tests that supply a fixed token. */
    public HttpCheckoutCustomer(String baseUrl, String token) {
        this(baseUrl, ServiceTokenProvider.fixed(token));
    }
    public void requireActive(String customerId) {
        if (!tokens.configured()) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "User service token is not configured"); }
        try {
            var customer = client.get().uri("/api/users/customers/{id}", customerId)
                    .headers(headers -> headers.setBearerAuth(tokens.token())).retrieve().body(Customer.class);
            if (customer == null || !customerId.equals(customer.customerId())) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "User service returned an invalid customer response");
            }
            if (!"ACTIVE".equals(customer.status())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Customer is not active");
            }
        } catch (HttpClientErrorException.NotFound error) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer does not exist");
        } catch (RestClientException | IllegalStateException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "User service is unavailable or service authentication failed");
        }
    }
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record Customer(String customerId, String status) {}
}
