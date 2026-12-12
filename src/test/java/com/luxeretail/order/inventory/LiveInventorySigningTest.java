package com.luxeretail.order.inventory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Opt-in end-to-end check of the SigV4 signer against the deployed inventory API.
 *
 * <p>Runs only when {@code INVENTORY_LIVE_SMOKE=true} and temporary AWS credentials
 * are available to the default provider chain:</p>
 *
 * <pre>
 * set INVENTORY_LIVE_SMOKE=true
 * set INVENTORY_LIVE_URL=https://qcsgbxh6td.execute-api.ap-southeast-2.amazonaws.com
 * set AWS_ACCESS_KEY_ID=... &amp; set AWS_SECRET_ACCESS_KEY=... &amp; set AWS_SESSION_TOKEN=...
 * mvn -Dtest=LiveInventorySigningTest test
 * </pre>
 *
 * <p>No secrets are printed; a 403 here means the credentials are missing or the
 * caller lacks {@code execute-api:Invoke}.</p>
 */
@EnabledIfEnvironmentVariable(named = "INVENTORY_LIVE_SMOKE", matches = "true")
class LiveInventorySigningTest {

    private static final Set<String> JDK_MANAGED_HEADERS =
            Set.of("host", "connection", "content-length", "expect", "upgrade");

    @Test
    void signedStockReadReturns200() throws Exception {
        String baseUrl = System.getenv().getOrDefault("INVENTORY_LIVE_URL",
                "https://qcsgbxh6td.execute-api.ap-southeast-2.amazonaws.com");
        URI uri = URI.create(baseUrl + "/api/inventory/stock/SKU1/CMB-01");

        InventoryProperties properties = new InventoryProperties();
        properties.getSigning().setEnabled(true);
        InventoryRequestSigner signer = new InventoryRequestSigner(properties);

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        Map<String, String> signed = signer.sign("GET", uri, headers, new byte[0]);

        // The first call after a deployment may wait for a cold start; allow a full minute.
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).GET().timeout(java.time.Duration.ofSeconds(60));
        signed.forEach((name, value) -> {
            if (!JDK_MANAGED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                request.header(name, value);
            }
        });

        HttpResponse<String> response = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .build()
                .send(request.build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode())
                .as("signed GET %s -> %s", uri, response.body())
                .isEqualTo(200);
        assertThat(response.body()).contains("onHandQty");
    }
}
