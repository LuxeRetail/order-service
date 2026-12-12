package com.luxeretail.order.inventory;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.inventory")
public class InventoryProperties {

    /** stub = in-process fake (local dev); http = call the real inventory-service. */
    private String mode = "http";
    private String baseUrl = "http://localhost:8083";
    private Stub stub = new Stub();
    private Signing signing = new Signing();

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

    public Signing getSigning() {
        return signing;
    }

    public void setSigning(Signing signing) {
        this.signing = signing;
    }

    /**
     * AWS Signature Version 4 for an API Gateway (execute-api) fronted inventory URL.
     * Off by default so the local Docker Compose inventory (no signing) keeps working.
     */
    public static class Signing {

        private boolean enabled = false;
        private String region = "ap-southeast-2";
        private String service = "execute-api";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getRegion() {
            return region;
        }

        public void setRegion(String region) {
            this.region = region;
        }

        public String getService() {
            return service;
        }

        public void setService(String service) {
            this.service = service;
        }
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
