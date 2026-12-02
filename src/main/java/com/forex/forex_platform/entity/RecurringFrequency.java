package com.forex.forex_platform.entity;

import java.time.LocalDateTime;

/** How often a {@link RecurringBuy} runs. */
public enum RecurringFrequency {
    DAILY,
    WEEKLY,
    BIWEEKLY,
    MONTHLY;

    /** The run after {@code time}. */
    public LocalDateTime next(LocalDateTime time) {
        return switch (this) {
            case DAILY -> time.plusDays(1);
            case WEEKLY -> time.plusWeeks(1);
            case BIWEEKLY -> time.plusWeeks(2);
            case MONTHLY -> time.plusMonths(1);
        };
    }

    /** The first scheduled run strictly after {@code now}, keeping the plan's original rhythm. */
    public LocalDateTime nextAfter(LocalDateTime scheduled, LocalDateTime now) {
        LocalDateTime next = scheduled;
        while (!next.isAfter(now)) {
            next = next(next);
        }
        return next;
    }
}
