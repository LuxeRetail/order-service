package com.luxeretail.order.product;

import com.luxeretail.order.dto.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogOrderPricingTest {
    private CreateOrderRequest request(String currency) {
        return new CreateOrderRequest(currency, List.of(new OrderItemRequest("SKU1", "fake-id", "Fake name", null, 1L, 2, null)),
                null, null, null, null, null);
    }
    @Test void replacesUntrustedClientProductAndPrice() {
        ProductCatalog catalog = mock(ProductCatalog.class);
        when(catalog.findSellable("SKU1")).thenReturn(new ProductCatalog.SellableSku("SKU1", "product-1", "Headphones", "Black", 4999L, "USD"));
        var result = new CatalogOrderPricing(catalog).price(request("usd"));
        var item = result.items().get(0);
        assertEquals(4999, item.unitPriceMinor());
        assertEquals("product-1", item.productId());
        assertEquals("Headphones", item.productName());
        assertEquals(2, item.quantity());
        assertEquals("USD", result.currency());
    }
    @Test void rejectsCurrencyMismatchInsteadOfConvertingSilently() {
        ProductCatalog catalog = mock(ProductCatalog.class);
        when(catalog.findSellable("SKU1")).thenReturn(new ProductCatalog.SellableSku("SKU1", "p", "Name", null, 100L, "USD"));
        assertThrows(IllegalArgumentException.class, () -> new CatalogOrderPricing(catalog).price(request("LKR")));
    }
    @Test void resolvesRepeatedSkuOnlyOncePerCheckout() {
        ProductCatalog catalog = mock(ProductCatalog.class);
        when(catalog.findSellable("SKU1")).thenReturn(new ProductCatalog.SellableSku("SKU1", "p", "Name", null, 100L, "USD"));
        var original = request("USD");
        new CatalogOrderPricing(catalog).price(new CreateOrderRequest("USD", List.of(original.items().get(0), original.items().get(0)), null, null, null, null, null));
        verify(catalog, times(1)).findSellable("SKU1");
    }
    @Test void untrustedAdjustmentsCannotReduceAuthoritativePrice() {
        var catalog = mock(ProductCatalog.class); var original = request("USD");
        var altered = new CreateOrderRequest("USD", original.items(), null, null, 1L, null, null);
        assertThrows(IllegalArgumentException.class, () -> new CatalogOrderPricing(catalog).price(altered));
        verifyNoInteractions(catalog);
    }
}
