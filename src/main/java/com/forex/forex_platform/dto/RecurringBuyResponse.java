package com.forex.forex_platform.dto;

import com.forex.forex_platform.entity.RecurringBuy;
import com.forex.forex_platform.entity.RecurringFrequency;
import com.forex.forex_platform.entity.RecurringStatus;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDateTime;

/**
 * @param averageRate units of {@code to} received per 1 {@code from}, averaged over every buy; null
 *                    before the first buy. Dollar-cost averaging smooths this out over time.
 * @param lastError   why the last scheduled run was skipped; null after a successful run
 */
public record RecurringBuyResponse(
        Long id,
        String from,
        String to,
        BigDecimal amount,
        RecurringFrequency frequency,
        RecurringStatus status,
        LocalDateTime createdAt,
        LocalDateTime nextRunAt,
        LocalDateTime lastRunAt,
        int executions,
        BigDecimal totalSpent,
        BigDecimal totalReceived,
        BigDecimal averageRate,
        String lastError
) {
    public static RecurringBuyResponse from(RecurringBuy plan) {
        BigDecimal average = plan.getTotalSpent().signum() == 0 ? null
                : plan.getTotalReceived().divide(plan.getTotalSpent(), new MathContext(18, RoundingMode.HALF_EVEN))
                .stripTrailingZeros();
        return new RecurringBuyResponse(
                plan.getId(),
                plan.getFromCurrency(),
                plan.getToCurrency(),
                plan.getAmount().stripTrailingZeros(),
                plan.getFrequency(),
                plan.getStatus(),
                plan.getCreatedAt(),
                plan.getStatus() == RecurringStatus.CANCELLED ? null : plan.getNextRunAt(),
                plan.getLastRunAt(),
                plan.getExecutions(),
                plan.getTotalSpent().stripTrailingZeros(),
                plan.getTotalReceived().stripTrailingZeros(),
                average,
                plan.getLastError()
        );
    }
}
