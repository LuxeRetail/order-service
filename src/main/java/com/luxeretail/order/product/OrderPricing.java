package com.luxeretail.order.product;
import com.luxeretail.order.dto.CreateOrderRequest;
public interface OrderPricing {
    CreateOrderRequest price(CreateOrderRequest request);
}
