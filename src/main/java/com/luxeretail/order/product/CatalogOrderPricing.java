package com.luxeretail.order.product;

import com.luxeretail.order.dto.CreateOrderRequest;
import com.luxeretail.order.dto.OrderItemRequest;
import java.util.HashMap;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public final class CatalogOrderPricing implements OrderPricing {
    private final ProductCatalog catalog;
    public CatalogOrderPricing(ProductCatalog catalog) { this.catalog = catalog; }
    public CreateOrderRequest price(CreateOrderRequest request) {
        // Until a server-owned promotion/tax/shipping policy exists, clients cannot set adjustments.
        if (nonzero(request.discountMinor()) || nonzero(request.shippingMinor()) || nonzero(request.taxMinor())
                || request.items().stream().anyMatch(item -> nonzero(item.lineDiscountMinor()))) {
            throw new IllegalArgumentException("Price adjustments must be calculated by the server; client adjustments are not supported");
        }
        var snapshots = new HashMap<String, ProductCatalog.SellableSku>();
        var items = request.items().stream().map(item -> {
            var product = snapshots.computeIfAbsent(item.sku(), catalog::findSellable);
            if (!product.currency().equalsIgnoreCase(request.currency())) {
                throw new IllegalArgumentException("Order currency must match catalog currency for SKU " + item.sku());
            }
            return new OrderItemRequest(product.sku(), product.productId(), product.productName(),
                    product.variantName(), product.unitPriceMinor(), item.quantity(), item.lineDiscountMinor());
        }).toList();
        return new CreateOrderRequest(request.currency().toUpperCase(Locale.ROOT), items, request.shippingAddress(),
                request.billingAddress(), request.discountMinor(), request.shippingMinor(), request.taxMinor());
    }
    private static boolean nonzero(Long value) { return value != null && value != 0; }
}
