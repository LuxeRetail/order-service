package com.luxeretail.order.inventory;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the SigV4 wiring: the credential scope, the signed host, the payload
 * being part of the signature, and that signing stays off for local Docker runs.
 */
class InventoryRequestSignerTest {

    private static final URI INVENTORY_URI = URI.create(
            "https://qcsgbxh6td.execute-api.ap-southeast-2.amazonaws.com/api/inventory/reservations");

    @Test
    void leavesHeadersUntouchedWhenSigningIsDisabled() {
        Map<String, String> headers = Map.of("Content-Type", "application/json");

        Map<String, String> result = signer(false).sign("POST", INVENTORY_URI, headers,
                "{}".getBytes(StandardCharsets.UTF_8));

        assertThat(result).isEqualTo(headers);
        assertThat(result).doesNotContainKey("Authorization");
    }

    @Test
    void addsExecuteApiSigV4Headers() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");

        Map<String, String> signed = signer(true).sign("POST", INVENTORY_URI, headers,
                "{\"orderId\":\"LR-1\"}".getBytes(StandardCharsets.UTF_8));

        assertThat(signed).containsKeys("Authorization", "Host", "X-Amz-Date", "Content-Type");
        assertThat(signed.get("Authorization"))
                .startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/")
                .contains("/ap-southeast-2/execute-api/aws4_request")
                .contains("SignedHeaders=")
                .doesNotContain("wJalrXUtnFEMI");
        assertThat(signed.get("Host"))
                .isEqualTo("qcsgbxh6td.execute-api.ap-southeast-2.amazonaws.com");
        assertThat(signed.get("X-Amz-Date")).matches("\\d{8}T\\d{6}Z");
        assertThat(signed.get("Content-Type")).isEqualTo("application/json");
    }

    @Test
    void signatureCoversTheRequestBody() {
        InventoryRequestSigner signer = signer(true);
        Map<String, String> headers = Map.of("Content-Type", "application/json");

        String first = signer.sign("POST", INVENTORY_URI, headers,
                "{\"quantity\":1}".getBytes(StandardCharsets.UTF_8)).get("Authorization");
        String second = signer.sign("POST", INVENTORY_URI, headers,
                "{\"quantity\":2}".getBytes(StandardCharsets.UTF_8)).get("Authorization");

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void signsRequestsWithAnApiGatewayStage() {
        Map<String, String> signed = signer(true).sign("GET",
                URI.create("https://qcsgbxh6td.execute-api.ap-southeast-2.amazonaws.com/prod/api/inventory/stock/SKU1/CMB-01"),
                Map.of("Accept", "application/json"), new byte[0]);

        assertThat(signed.get("Authorization"))
                .startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/")
                .contains("/ap-southeast-2/execute-api/aws4_request");
    }

    private static InventoryRequestSigner signer(boolean enabled) {
        InventoryProperties properties = new InventoryProperties();
        properties.getSigning().setEnabled(enabled);
        properties.getSigning().setRegion("ap-southeast-2");
        properties.getSigning().setService("execute-api");
        return new InventoryRequestSigner(properties, StaticCredentialsProvider.create(
                AwsBasicCredentials.create("AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY")));
    }
}
