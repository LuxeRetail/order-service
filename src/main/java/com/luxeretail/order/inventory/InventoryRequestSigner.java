package com.luxeretail.order.inventory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.signer.Aws4Signer;
import software.amazon.awssdk.auth.signer.params.Aws4SignerParams;
import software.amazon.awssdk.http.SdkHttpFullRequest;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.regions.Region;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Signs outgoing inventory requests with AWS Signature Version 4 so they can be
 * sent to the API Gateway (execute-api) front door of the deployed
 * inventory-service.
 *
 * <p>Disabled by default ({@code app.inventory.signing.enabled=false}) so the
 * local Docker Compose inventory-service, which is called directly, keeps
 * working without credentials.</p>
 *
 * <p>Credentials always come from the AWS default chain (environment variables,
 * shared profile, container/task role). Nothing is hard-coded and headers are
 * never logged.</p>
 */
@Component
public class InventoryRequestSigner {

    private static final Logger log = LoggerFactory.getLogger(InventoryRequestSigner.class);

    private final InventoryProperties properties;
    private final Aws4Signer signer = Aws4Signer.create();
    private final AwsCredentialsProvider providedCredentials;
    private volatile AwsCredentialsProvider defaultCredentials;

    @Autowired
    public InventoryRequestSigner(InventoryProperties properties) {
        this(properties, null);
    }

    /** Visible for tests: inject static credentials instead of the default chain. */
    InventoryRequestSigner(InventoryProperties properties, AwsCredentialsProvider providedCredentials) {
        this.properties = properties;
        this.providedCredentials = providedCredentials;
    }

    public boolean isEnabled() {
        return properties.getSigning().isEnabled();
    }

    /**
     * Returns the headers to send for {@code method + uri + body}. When signing is
     * disabled the input headers are returned unchanged.
     *
     * <p>The signature covers the exact method, URI, headers and body bytes, so the
     * caller must send the returned headers with the same request.</p>
     */
    public Map<String, String> sign(String method,
                                    URI uri,
                                    Map<String, String> headers,
                                    byte[] body) {
        if (!isEnabled()) {
            return headers;
        }

        var signing = properties.getSigning();
        byte[] payload = body == null ? new byte[0] : body;

        SdkHttpFullRequest.Builder requestBuilder = SdkHttpFullRequest.builder()
                .method(SdkHttpMethod.fromValue(method))
                .uri(uri)
                .putHeader("Host", hostHeader(uri))
                // A fresh stream per signing call; the signer reads it to hash the payload.
                .contentStreamProvider(() -> new ByteArrayInputStream(payload));
        headers.forEach(requestBuilder::putHeader);

        Aws4SignerParams params = Aws4SignerParams.builder()
                .awsCredentials(credentials().resolveCredentials())
                .signingName(signing.getService())
                .signingRegion(Region.of(signing.getRegion()))
                // API Gateway expects the path encoded once, exactly as sent on the wire.
                .doubleUrlEncode(false)
                .build();

        SdkHttpFullRequest signed = signer.sign(requestBuilder.build(), params);

        Map<String, String> signedHeaders = new LinkedHashMap<>();
        signed.headers().forEach((name, values) -> signedHeaders.put(name, String.join(",", values)));

        log.debug("Signed {} {} for {}/{}", method, uri.getPath(), signing.getRegion(), signing.getService());
        return signedHeaders;
    }

    private AwsCredentialsProvider credentials() {
        if (providedCredentials != null) {
            return providedCredentials;
        }
        AwsCredentialsProvider provider = defaultCredentials;
        if (provider == null) {
            synchronized (this) {
                provider = defaultCredentials;
                if (provider == null) {
                    provider = DefaultCredentialsProvider.create();
                    defaultCredentials = provider;
                }
            }
        }
        return provider;
    }

    private static String hostHeader(URI uri) {
        return uri.getPort() == -1 ? uri.getHost() : uri.getHost() + ":" + uri.getPort();
    }
}
