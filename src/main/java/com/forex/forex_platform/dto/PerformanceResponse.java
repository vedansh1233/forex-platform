package com.forex.forex_platform.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Profit and loss of a wallet, all in USD. Cost basis uses the average-cost method: converting an
 * asset moves its share of the cost into whatever it was converted to, and converting back to USD
 * realizes the difference.
 *
 * @param netDeposits   money put in (the starting balance)
 * @param pnl           {@code totalValue - netDeposits}
 * @param pnlPercent    {@code pnl} as a percentage of {@code netDeposits}
 * @param realizedPnl   profit locked in by converting back to USD
 * @param unrealizedPnl profit on assets still held ({@code pnl - realizedPnl})
 * @param positions     non-USD holdings, largest value first
 * @param history       the wallet's <em>current</em> holdings valued at each day's closing prices
 *                      (oldest first, today at live prices): how today's mix has moved. Empty if
 *                      price history is unavailable.
 */
public record PerformanceResponse(
        BigDecimal totalValue,
        BigDecimal netDeposits,
        BigDecimal pnl,
        BigDecimal pnlPercent,
        BigDecimal realizedPnl,
        BigDecimal unrealizedPnl,
        BigDecimal cash,
        List<Position> positions,
        List<ValuePoint> history
) {
    /**
     * @param averageCost USD paid per unit on average
     * @param pnlPercent  null when the cost basis is zero
     */
    public record Position(
            String asset,
            BigDecimal amount,
            BigDecimal costBasis,
            BigDecimal averageCost,
            BigDecimal value,
            BigDecimal pnl,
            BigDecimal pnlPercent
    ) {
    }

    public record ValuePoint(LocalDate date, BigDecimal value) {
    }
}
