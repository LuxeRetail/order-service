package com.luxeretail.order.product;

/** Outbound contract owned by Order, independent of the Product implementation. */
public interface ProductCatalog {
    SellableSku findSellable(String sku);
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record SellableSku(String sku, String productId, String productName, String variantName,
                       Long unitPriceMinor, String currency) {}
}
