package com.luxeretail.order.inventory;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.inventory")
public class InventoryProperties {

    /** stub = in-process fake (local dev); http = call the real inventory-service. */
    private String mode = "http";
    private String baseUrl = "http://localhost:8083";
    private Stub stub = new Stub();

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public Stub getStub() {
        return stub;
    }

    public void setStub(Stub stub) {
        this.stub = stub;
    }

    /** Knobs for the in-process stub so the failure path can be demonstrated locally. */
    public static class Stub {

        /** When set, any line with this SKU is rejected (simulates "sold out"). */
        private String rejectSku;

        public String getRejectSku() {
            return rejectSku;
        }

        public void setRejectSku(String rejectSku) {
            this.rejectSku = rejectSku;
        }
    }
}
