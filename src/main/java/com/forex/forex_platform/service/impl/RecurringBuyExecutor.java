package com.forex.forex_platform.service.impl;

import com.forex.forex_platform.entity.RecurringBuy;
import com.forex.forex_platform.entity.RecurringStatus;
import com.forex.forex_platform.entity.Wallet;
import com.forex.forex_platform.entity.WalletTransaction;
import com.forex.forex_platform.exception.BadRequestException;
import com.forex.forex_platform.market.Assets;
import com.forex.forex_platform.repository.RecurringBuyRepository;
import com.forex.forex_platform.repository.WalletRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Runs one recurring buy in its own transaction, so each plan takes (and releases) its own wallet
 * lock when the scheduler loops. Same lock-then-reread order as {@link OrderFiller}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecurringBuyExecutor {

    private final RecurringBuyRepository repository;
    private final WalletRepository walletRepository;
    private final WalletLedger ledger;

    /** Buys at {@code rate} if the plan is still active and due; returns true if it bought. */
    @Transactional
    public boolean runIfDue(Long planId, BigDecimal rate, LocalDateTime now) {
        Long walletId = repository.findWalletIdById(planId).orElse(null);
        if (walletId == null) {
            return false;
        }
        Wallet wallet = walletRepository.findByIdForUpdate(walletId).orElse(null);
        RecurringBuy plan = repository.findById(planId).orElse(null);
        if (wallet == null || plan == null || plan.getStatus() != RecurringStatus.ACTIVE
                || plan.getNextRunAt().isAfter(now)) {
            return false;
        }

        plan.setLastRunAt(now);
        // Skip missed runs rather than buying several times in a row
        plan.setNextRunAt(plan.getFrequency().nextAfter(plan.getNextRunAt(), now));
        try {
            WalletTransaction tx = buy(wallet, plan, rate);
            log.info("Recurring buy {}: {} {} -> {} {}", planId, plan.getAmount(), plan.getFromCurrency(),
                    tx.getToAmount(), plan.getToCurrency());
            return true;
        } catch (BadRequestException e) {
            // The ledger checks before changing anything; keep the plan and try again next time
            plan.setLastError(e.getMessage());
            log.info("Recurring buy {} skipped: {}", planId, e.getMessage());
            return false;
        }
    }

    /** Converts the plan's amount through the ledger and records it. Caller holds the wallet lock. */
    public WalletTransaction buy(Wallet lockedWallet, RecurringBuy plan, BigDecimal rate) {
        WalletTransaction tx = ledger.convert(lockedWallet, ledger.holdings(lockedWallet),
                Assets.require(plan.getFromCurrency()), Assets.require(plan.getToCurrency()),
                plan.getAmount(), rate);
        plan.setExecutions(plan.getExecutions() + 1);
        plan.setTotalSpent(plan.getTotalSpent().add(tx.getFromAmount()));
        plan.setTotalReceived(plan.getTotalReceived().add(tx.getToAmount()));
        plan.setLastError(null);
        return tx;
    }
}
