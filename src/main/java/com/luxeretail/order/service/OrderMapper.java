package com.luxeretail.order.service;

import com.luxeretail.order.domain.Order;
import com.luxeretail.order.dto.AddressResponse;
import com.luxeretail.order.dto.OrderItemResponse;
import com.luxeretail.order.dto.OrderResponse;
import org.springframework.stereotype.Component;

import java.util.List;

/** Maps the {@link Order} aggregate to the API response. */
@Component
public class OrderMapper {

    public OrderResponse toResponse(Order order) {
        List<OrderItemResponse> items = order.getItems().stream()
                .map(item -> new OrderItemResponse(
                        item.getSku(),
                        item.getProductId(),
                        item.getProductName(),
                        item.getVariantLabel(),
                        item.getUnitPriceMinor(),
                        item.getQuantity(),
                        item.getLineDiscountMinor(),
                        item.getLineTotalMinor()))
                .toList();

        List<AddressResponse> addresses = order.getAddresses().stream()
                .map(address -> new AddressResponse(
                        address.getAddressType().name(),
                        address.getRecipientName(),
                        address.getEmail(),
                        address.getPhoneE164(),
                        address.getLine1(),
                        address.getLine2(),
                        address.getCity(),
                        address.getRegion(),
                        address.getPostalCode(),
                        address.getCountryCode()))
                .toList();

        return new OrderResponse(
                order.getOrderId(),
                order.getOrderNumber(),
                order.getCustomerId(),
                order.getStatus().name(),
                order.getCurrency(),
                order.getSubtotalMinor(),
                order.getDiscountMinor(),
                order.getShippingMinor(),
                order.getTaxMinor(),
                order.getTotalMinor(),
                order.getCreatedAt(),
                items,
                addresses);
    }
}
