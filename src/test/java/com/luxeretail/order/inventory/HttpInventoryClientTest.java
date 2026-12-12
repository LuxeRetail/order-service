package com.luxeretail.order.inventory;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

/** The base URL may carry an API Gateway stage; the contract path must be appended, not replace it. */
class HttpInventoryClientTest {

    @Test
    void usesTheLocalInventoryUrlAsIs() {
        assertThat(client("http://inventory-service:8083").endpoint("/api/inventory/reservations"))
                .isEqualTo(URI.create("http://inventory-service:8083/api/inventory/reservations"));
    }

    @Test
    void keepsAStagePathFromTheBaseUrl() {
        assertThat(client("https://qcsgbxh6td.execute-api.ap-southeast-2.amazonaws.com/prod")
                .endpoint("/api/inventory/reservations"))
                .isEqualTo(URI.create("https://qcsgbxh6td.execute-api.ap-southeast-2.amazonaws.com/prod/api/inventory/reservations"));
    }

    @Test
    void toleratesATrailingSlashOnTheBaseUrl() {
        assertThat(client("https://qcsgbxh6td.execute-api.ap-southeast-2.amazonaws.com/")
                .endpoint("/api/inventory/stock/SKU1/CMB-01"))
                .isEqualTo(URI.create("https://qcsgbxh6td.execute-api.ap-southeast-2.amazonaws.com/api/inventory/stock/SKU1/CMB-01"));
        assertThat(client("http://inventory-service:8083/").endpoint("/api/inventory/reservations"))
                .isEqualTo(URI.create("http://inventory-service:8083/api/inventory/reservations"));
    }

    private static HttpInventoryClient client(String baseUrl) {
        InventoryProperties properties = new InventoryProperties();
        properties.setMode("http");
        properties.setBaseUrl(baseUrl);
        InventoryRequestSigner signer = new InventoryRequestSigner(properties);
        return new HttpInventoryClient(properties, new ObjectMapper(), signer);
    }
}
