package com.forex.forex_platform.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Traders ranked by return on what they deposited, at live prices. Names are shortened to first
 * name and last initial.
 *
 * @param traders total number of ranked wallets
 * @param top     the best {@code top.size()} traders
 * @param you     the caller's own entry (also in {@code top} if they rank there); null without a wallet
 */
public record LeaderboardResponse(int traders, List<Entry> top, Entry you) {

    /** @param topAsset the largest non-USD holding by value, or null if the wallet is all cash */
    public record Entry(int rank, String name, BigDecimal totalValue, BigDecimal returnPercent,
                        String topAsset, boolean you) {
    }
}
