package com.forex.forex_platform.service;

import com.forex.forex_platform.dto.LeaderboardResponse;
import com.forex.forex_platform.dto.PerformanceResponse;
import com.forex.forex_platform.dto.RateHistoryResponse;
import com.forex.forex_platform.entity.Holding;
import com.forex.forex_platform.entity.TransactionType;
import com.forex.forex_platform.entity.Wallet;
import com.forex.forex_platform.entity.WalletTransaction;
import com.forex.forex_platform.exception.BadRequestException;
import com.forex.forex_platform.exception.ResourceNotFoundException;
import com.forex.forex_platform.market.Asset;
import com.forex.forex_platform.market.Assets;
import com.forex.forex_platform.repository.HoldingRepository;
import com.forex.forex_platform.repository.WalletRepository;
import com.forex.forex_platform.repository.WalletTransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Read-only analytics over wallets: profit and loss (replayed from the ledger) and a leaderboard.
 * Never changes balances, so it takes no locks.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PortfolioService {

    public static final int LEADERBOARD_SIZE = 10;
    private static final MathContext MC = new MathContext(24, RoundingMode.HALF_EVEN);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final WalletRepository walletRepository;
    private final HoldingRepository holdingRepository;
    private final WalletTransactionRepository transactionRepository;
    private final UserService userService;
    private final PricingService pricingService;
    private final RatesService ratesService;
    private final CryptoPriceService cryptoPriceService;
    private final Clock clock = Clock.systemUTC();

    // --- performance ---

    @Transactional(readOnly = true)
    public PerformanceResponse performance(String email, int days) {
        if (days < RatesService.MIN_HISTORY_DAYS || days > RatesService.MAX_HISTORY_DAYS) {
            throw new BadRequestException("days must be between " + RatesService.MIN_HISTORY_DAYS
                    + " and " + RatesService.MAX_HISTORY_DAYS);
        }
        Wallet wallet = walletRepository.findByUser(userService.getByEmail(email))
                .orElseThrow(() -> new ResourceNotFoundException("Wallet not found"));

        Book book = Book.replay(transactionRepository.findByWalletOrderByCreatedAtAscIdAsc(wallet), wallet.getCurrency());

        List<PerformanceResponse.Position> positions = new ArrayList<>();
        BigDecimal total = wallet.getBalance();
        BigDecimal unrealized = BigDecimal.ZERO;
        for (Holding holding : holdingRepository.findByWallet(wallet)) {
            if (holding.getAmount().signum() <= 0) {
                continue;
            }
            String code = holding.getCurrency();
            BigDecimal value = pricingService.usdValue(code, holding.getAmount());
            BigDecimal cost = book.cost(code).setScale(2, RoundingMode.HALF_EVEN);
            BigDecimal pnl = value.subtract(cost);
            total = total.add(value);
            unrealized = unrealized.add(pnl);
            positions.add(new PerformanceResponse.Position(
                    code,
                    holding.getAmount().setScale(Assets.require(code).decimals(), RoundingMode.HALF_EVEN),
                    cost,
                    holding.getAmount().signum() == 0 ? null
                            : cost.divide(holding.getAmount(), new MathContext(10, RoundingMode.HALF_EVEN)).stripTrailingZeros(),
                    value,
                    pnl,
                    percent(pnl, cost)));
        }
        positions.sort(Comparator.comparing(PerformanceResponse.Position::value).reversed());

        BigDecimal deposits = book.deposits();
        BigDecimal totalPnl = total.subtract(deposits);
        return new PerformanceResponse(
                money(total),
                money(deposits),
                money(totalPnl),
                percent(totalPnl, deposits),
                money(book.realized()),
                money(unrealized),
                money(wallet.getBalance()),
                positions,
                history(wallet.getBalance(), positions, money(total), days));
    }

    /** Today's holdings valued at each day's close; today's point uses the live total. */
    private List<PerformanceResponse.ValuePoint> history(BigDecimal cash, List<PerformanceResponse.Position> positions,
                                                         BigDecimal liveTotal, int days) {
        Map<String, NavigableMap<LocalDate, BigDecimal>> prices = new HashMap<>();
        try {
            for (PerformanceResponse.Position position : positions) {
                Asset asset = Assets.require(position.asset());
                RateHistoryResponse history = asset.isCrypto()
                        ? cryptoPriceService.history(asset.code(), days)
                        : ratesService.history(asset.code(), Assets.BASE, days);
                NavigableMap<LocalDate, BigDecimal> series = new TreeMap<>();
                history.points().forEach(p -> series.put(p.date(), p.rate()));
                if (series.isEmpty()) {
                    return List.of();
                }
                prices.put(asset.code(), series);
            }
        } catch (RuntimeException e) {
            log.warn("Price history unavailable for performance chart: {}", e.getMessage());
            return List.of();
        }

        LocalDate today = LocalDate.now(clock);
        List<PerformanceResponse.ValuePoint> points = new ArrayList<>();
        for (LocalDate date = today.minusDays(days - 1L); date.isBefore(today); date = date.plusDays(1)) {
            BigDecimal value = cash;
            for (PerformanceResponse.Position position : positions) {
                NavigableMap<LocalDate, BigDecimal> series = prices.get(position.asset());
                // Weekends and holidays carry the last close forward
                Map.Entry<LocalDate, BigDecimal> close = Optional.ofNullable(series.floorEntry(date))
                        .orElse(series.firstEntry());
                value = value.add(position.amount().multiply(close.getValue(), MC));
            }
            points.add(new PerformanceResponse.ValuePoint(date, money(value)));
        }
        points.add(new PerformanceResponse.ValuePoint(today, liveTotal));
        return points;
    }

    /**
     * Average-cost book built by replaying the ledger: quantity and USD cost per asset, money
     * deposited, and profit realized by converting back to the base currency.
     */
    private static final class Book {
        private final Map<String, BigDecimal> quantity = new HashMap<>();
        private final Map<String, BigDecimal> cost = new HashMap<>();
        private BigDecimal deposits = BigDecimal.ZERO;
        private BigDecimal realized = BigDecimal.ZERO;

        static Book replay(List<WalletTransaction> ledger, String base) {
            Book book = new Book();
            for (WalletTransaction tx : ledger) {
                if (tx.getType() == TransactionType.DEPOSIT) {
                    book.deposits = book.deposits.add(tx.getToAmount());
                    book.add(tx.getToCurrency(), tx.getToAmount(), tx.getToAmount());
                    continue;
                }
                BigDecimal moved = book.remove(tx.getFromCurrency(), tx.getFromAmount());
                if (tx.getToCurrency().equals(base)) {
                    // Cash's cost is its face value; the gap is profit (or loss) locked in
                    book.realized = book.realized.add(tx.getToAmount().subtract(moved));
                    book.add(base, tx.getToAmount(), tx.getToAmount());
                } else {
                    book.add(tx.getToCurrency(), tx.getToAmount(), moved);
                }
            }
            return book;
        }

        private void add(String code, BigDecimal amount, BigDecimal costUsd) {
            quantity.merge(code, amount, BigDecimal::add);
            cost.merge(code, costUsd, BigDecimal::add);
        }

        /** Removes {@code amount} of an asset and returns the share of its cost that leaves with it. */
        private BigDecimal remove(String code, BigDecimal amount) {
            BigDecimal held = quantity.getOrDefault(code, BigDecimal.ZERO);
            BigDecimal heldCost = cost.getOrDefault(code, BigDecimal.ZERO);
            BigDecimal moved = held.signum() <= 0 ? BigDecimal.ZERO
                    : heldCost.multiply(amount.min(held), MC).divide(held, MC);
            quantity.put(code, held.subtract(amount));
            cost.put(code, heldCost.subtract(moved));
            return moved;
        }

        BigDecimal cost(String code) {
            return cost.getOrDefault(code, BigDecimal.ZERO).max(BigDecimal.ZERO);
        }

        BigDecimal deposits() {
            return deposits;
        }

        BigDecimal realized() {
            return realized;
        }
    }

    // --- leaderboard ---

    @Transactional(readOnly = true)
    public LeaderboardResponse leaderboard(String email) {
        Map<Long, BigDecimal> deposits = new HashMap<>();
        for (Object[] row : transactionRepository.sumDepositsByWallet()) {
            deposits.put((Long) row[0], (BigDecimal) row[1]);
        }
        Map<Long, List<Holding>> holdings = holdingRepository.findAll().stream()
                .filter(h -> h.getAmount().signum() > 0)
                .collect(Collectors.groupingBy(h -> h.getWallet().getId()));
        Map<String, BigDecimal> prices = new HashMap<>();

        record Ranked(Wallet wallet, BigDecimal total, BigDecimal returnPercent, String topAsset) {
        }
        List<Ranked> ranked = new ArrayList<>();
        for (Wallet wallet : walletRepository.findAllWithUser()) {
            BigDecimal deposited = deposits.getOrDefault(wallet.getId(), BigDecimal.ZERO);
            if (deposited.signum() <= 0) {
                continue;
            }
            BigDecimal total = wallet.getBalance();
            String topAsset = null;
            BigDecimal topValue = BigDecimal.ZERO;
            for (Holding holding : holdings.getOrDefault(wallet.getId(), List.of())) {
                BigDecimal value = holding.getAmount().multiply(
                        prices.computeIfAbsent(holding.getCurrency(), pricingService::usdPrice), MC);
                total = total.add(value);
                if (value.compareTo(topValue) > 0) {
                    topValue = value;
                    topAsset = holding.getCurrency();
                }
            }
            ranked.add(new Ranked(wallet, money(total), percent(total.subtract(deposited), deposited), topAsset));
        }
        ranked.sort(Comparator.comparing(Ranked::returnPercent).reversed()
                .thenComparing(r -> r.wallet().getId()));

        String me = email == null ? null : UserService.normalizeEmail(email);
        List<LeaderboardResponse.Entry> top = new ArrayList<>();
        LeaderboardResponse.Entry you = null;
        for (int i = 0; i < ranked.size(); i++) {
            Ranked r = ranked.get(i);
            boolean isYou = r.wallet().getUser().getEmail().equals(me);
            if (i >= LEADERBOARD_SIZE && !isYou) {
                continue;
            }
            LeaderboardResponse.Entry entry = new LeaderboardResponse.Entry(i + 1,
                    displayName(r.wallet().getUser().getFullName()), r.total(), r.returnPercent(), r.topAsset(), isYou);
            if (i < LEADERBOARD_SIZE) {
                top.add(entry);
            }
            if (isYou) {
                you = entry;
            }
        }
        return new LeaderboardResponse(ranked.size(), top, you);
    }

    /** "Alex Morgan" becomes "Alex M." so the board doesn't show full names. */
    static String displayName(String fullName) {
        String[] parts = fullName == null ? new String[0] : fullName.trim().split("\\s+");
        if (parts.length == 0 || parts[0].isEmpty()) {
            return "Trader";
        }
        if (parts.length == 1) {
            return parts[0];
        }
        return parts[0] + " " + parts[parts.length - 1].substring(0, 1).toUpperCase(Locale.ROOT) + ".";
    }

    // --- helpers ---

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_EVEN);
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        if (whole.signum() == 0) {
            return null;
        }
        return part.multiply(HUNDRED).divide(whole, 2, RoundingMode.HALF_EVEN);
    }
}
