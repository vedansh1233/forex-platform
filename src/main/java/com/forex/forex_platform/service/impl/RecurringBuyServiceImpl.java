package com.forex.forex_platform.service.impl;

import com.forex.forex_platform.dto.CreateRecurringBuyRequest;
import com.forex.forex_platform.dto.RecurringBuyResponse;
import com.forex.forex_platform.entity.RecurringBuy;
import com.forex.forex_platform.entity.RecurringStatus;
import com.forex.forex_platform.entity.User;
import com.forex.forex_platform.entity.Wallet;
import com.forex.forex_platform.exception.ConflictException;
import com.forex.forex_platform.exception.ResourceNotFoundException;
import com.forex.forex_platform.exception.ServiceUnavailableException;
import com.forex.forex_platform.market.Asset;
import com.forex.forex_platform.market.Assets;
import com.forex.forex_platform.repository.RecurringBuyRepository;
import com.forex.forex_platform.repository.WalletRepository;
import com.forex.forex_platform.service.PricingService;
import com.forex.forex_platform.service.RecurringBuyService;
import com.forex.forex_platform.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Recurring buys (auto-invest). Balance changes go through {@link WalletLedger} under the wallet lock. */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecurringBuyServiceImpl implements RecurringBuyService {

    static final int MAX_PLANS = 10;

    private final RecurringBuyRepository repository;
    private final WalletRepository walletRepository;
    private final UserService userService;
    private final PricingService pricingService;
    private final RecurringBuyExecutor executor;

    @Override
    @Transactional
    public RecurringBuyResponse create(String email, CreateRecurringBuyRequest request) {
        Asset from = Assets.require(request.from());
        Asset to = Assets.require(request.to());
        WalletLedger.validateTrade(from, to, request.amount());
        // Price lookup (possibly a network call) before taking the wallet lock
        BigDecimal rate = pricingService.rate(from.code(), to.code());

        Wallet wallet = lockWallet(email);
        if (repository.countByWalletAndStatusIn(wallet, EnumSet.of(RecurringStatus.ACTIVE, RecurringStatus.PAUSED))
                >= MAX_PLANS) {
            throw new ConflictException("You can have at most " + MAX_PLANS + " recurring buys");
        }

        LocalDateTime now = LocalDateTime.now();
        RecurringBuy plan = new RecurringBuy();
        plan.setWallet(wallet);
        plan.setFromCurrency(from.code());
        plan.setToCurrency(to.code());
        plan.setAmount(request.amount());
        plan.setFrequency(request.frequency());
        plan.setCreatedAt(now);
        plan.setLastRunAt(now);
        plan.setNextRunAt(request.frequency().next(now));
        plan.setTotalSpent(BigDecimal.ZERO);
        plan.setTotalReceived(BigDecimal.ZERO);
        // First buy now; throws 400 (and nothing is saved) if funds are short
        executor.buy(wallet, plan, rate);
        return RecurringBuyResponse.from(repository.save(plan));
    }

    @Override
    @Transactional(readOnly = true)
    public List<RecurringBuyResponse> list(String email) {
        Wallet wallet = walletRepository.findByUser(userService.getByEmail(email))
                .orElseThrow(() -> new ResourceNotFoundException("Wallet not found"));
        return repository.findTop50ByWalletOrderByCreatedAtDescIdDesc(wallet).stream()
                .map(RecurringBuyResponse::from)
                .toList();
    }

    @Override
    @Transactional
    public RecurringBuyResponse pause(String email, Long id) {
        RecurringBuy plan = findOwned(email, id);
        requireStatus(plan, RecurringStatus.ACTIVE, "Only active plans can be paused");
        plan.setStatus(RecurringStatus.PAUSED);
        return RecurringBuyResponse.from(plan);
    }

    @Override
    @Transactional
    public RecurringBuyResponse resume(String email, Long id) {
        RecurringBuy plan = findOwned(email, id);
        requireStatus(plan, RecurringStatus.PAUSED, "Only paused plans can be resumed");
        plan.setStatus(RecurringStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now();
        if (!plan.getNextRunAt().isAfter(now)) {
            // Don't make up for runs missed while paused
            plan.setNextRunAt(plan.getFrequency().nextAfter(plan.getNextRunAt(), now));
        }
        return RecurringBuyResponse.from(plan);
    }

    @Override
    @Transactional
    public RecurringBuyResponse cancel(String email, Long id) {
        RecurringBuy plan = findOwned(email, id);
        if (plan.getStatus() == RecurringStatus.CANCELLED) {
            throw new ConflictException("This plan is already cancelled");
        }
        plan.setStatus(RecurringStatus.CANCELLED);
        return RecurringBuyResponse.from(plan);
    }

    @Override
    public int runDue(LocalDateTime now) {
        List<RecurringBuy> due = repository.findByStatusAndNextRunAtLessThanEqualOrderByIdAsc(RecurringStatus.ACTIVE, now);
        Map<String, Optional<BigDecimal>> rates = new HashMap<>();
        int bought = 0;
        for (RecurringBuy plan : due) {
            Optional<BigDecimal> rate = rates.computeIfAbsent(plan.getFromCurrency() + "/" + plan.getToCurrency(),
                    k -> currentRate(plan.getFromCurrency(), plan.getToCurrency()));
            if (rate.isEmpty()) {
                continue; // Prices unavailable: the plan stays due and runs on the next check
            }
            try {
                if (executor.runIfDue(plan.getId(), rate.get(), now)) {
                    bought++;
                }
            } catch (RuntimeException e) {
                log.error("Could not run recurring buy {}", plan.getId(), e);
            }
        }
        return bought;
    }

    // --- helpers ---

    private Optional<BigDecimal> currentRate(String from, String to) {
        try {
            return Optional.of(pricingService.rate(from, to));
        } catch (ServiceUnavailableException e) {
            return Optional.empty();
        }
    }

    private Wallet lockWallet(String email) {
        User user = userService.getByEmail(email);
        return walletRepository.findByUserForUpdate(user)
                .orElseThrow(() -> new ResourceNotFoundException("Wallet not found"));
    }

    /** Takes the wallet lock (as runs do) so a status change and a run can't interleave. */
    private RecurringBuy findOwned(String email, Long id) {
        Wallet wallet = lockWallet(email);
        return repository.findById(id)
                .filter(p -> p.getWallet().getId().equals(wallet.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Recurring buy not found"));
    }

    private static void requireStatus(RecurringBuy plan, RecurringStatus status, String message) {
        if (plan.getStatus() != status) {
            throw new ConflictException(message + "; this one is " + plan.getStatus());
        }
    }
}
