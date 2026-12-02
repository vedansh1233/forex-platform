package com.forex.forex_platform.dto;

import com.forex.forex_platform.entity.RecurringFrequency;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/** Auto-invest: spend {@code amount} of {@code from} on {@code to} every {@code frequency}. */
public record CreateRecurringBuyRequest(

        @NotBlank(message = "Source asset is required")
        String from,

        @NotBlank(message = "Target asset is required")
        String to,

        @NotNull(message = "Amount is required")
        @DecimalMin(value = "0", inclusive = false, message = "Amount must be greater than 0")
        @Digits(integer = 15, fraction = 8, message = "Amount can have at most 8 decimal places")
        BigDecimal amount,

        @NotNull(message = "Frequency is required")
        RecurringFrequency frequency
) {
    public CreateRecurringBuyRequest {
        from = from == null ? null : from.trim();
        to = to == null ? null : to.trim();
    }
}
