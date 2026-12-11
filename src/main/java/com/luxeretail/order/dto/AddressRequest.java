package com.luxeretail.order.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record AddressRequest(

        @NotBlank
        String recipientName,

        @Email
        String email,

        String phoneE164,

        @NotBlank
        String line1,

        String line2,

        @NotBlank
        String city,

        String region,

        @NotBlank
        String postalCode,

        @NotBlank
        @Pattern(regexp = "^[A-Za-z]{2}$", message = "countryCode must be a 2-letter ISO code")
        String countryCode
) {
}
