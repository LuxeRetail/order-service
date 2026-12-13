package com.luxeretail.order.product;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.server.ResponseStatusException;

@Component
public final class HttpProductCatalog implements ProductCatalog {
    private final RestClient client;
    public HttpProductCatalog(String baseUrl) {
        this(baseUrl, ObservationRegistry.NOOP);
    }
    @org.springframework.beans.factory.annotation.Autowired
    public HttpProductCatalog(@Value("${app.product.base-url}") String baseUrl,
                              ObservationRegistry observations) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(5000);
        client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory)
                .observationRegistry(observations).build();
    }
    public SellableSku findSellable(String sku) {
        try {
            var result = client.get().uri("/api/products/variants/{sku}", sku).retrieve().body(SellableSku.class);
            if (result == null || !sku.equals(result.sku()) || result.productId() == null
                    || result.productName() == null || result.productName().isBlank()
                    || result.unitPriceMinor() == null || result.unitPriceMinor() < 0
                    || result.currency() == null || !result.currency().matches("[A-Z]{3}")) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Product returned an invalid catalog response");
            }
            return result;
        } catch (HttpClientErrorException.NotFound error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SKU is not sellable: " + sku);
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Product service is unavailable");
        }
    }
}
