package com.forex.forex_platform.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * "Convert {@code amount} of {@code fromCurrency} into {@code toCurrency} every {@code frequency}."
 * Dollar-cost averaging: a background job runs each plan when {@code nextRunAt} is reached, at the
 * market rate of that moment.
 */
@Entity
@Table(name = "recurring_buys")
@Getter
@Setter
@NoArgsConstructor
public class RecurringBuy {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "wallet_id", nullable = false)
    private Wallet wallet;

    @Column(nullable = false, length = 10)
    private String fromCurrency;

    @Column(nullable = false, length = 10)
    private String toCurrency;

    /** Amount of fromCurrency spent on each run. */
    @Column(nullable = false, precision = 28, scale = 8)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RecurringFrequency frequency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RecurringStatus status;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime nextRunAt;

    private LocalDateTime lastRunAt;

    /** Successful buys so far. */
    @Column(nullable = false)
    private int executions;

    @Column(nullable = false, precision = 28, scale = 8)
    private BigDecimal totalSpent;

    @Column(nullable = false, precision = 28, scale = 8)
    private BigDecimal totalReceived;

    /** Why the last scheduled run was skipped (e.g. insufficient funds); cleared by the next success. */
    private String lastError;

    @PrePersist
    public void prePersist() {
        if (status == null) {
            status = RecurringStatus.ACTIVE;
        }
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        if (totalSpent == null) {
            totalSpent = BigDecimal.ZERO;
        }
        if (totalReceived == null) {
            totalReceived = BigDecimal.ZERO;
        }
    }
}
