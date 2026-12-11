package com.luxeretail.order.dto;

public record AddressResponse(
        String addressType,
        String recipientName,
        String email,
        String phoneE164,
        String line1,
        String line2,
        String city,
        String region,
        String postalCode,
        String countryCode
) {
}
