package com.luxeretail.order.inventory;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ReservationResult(
        @JsonProperty("reservationId") String reservationId,
        @JsonProperty("status") String status) {
}
