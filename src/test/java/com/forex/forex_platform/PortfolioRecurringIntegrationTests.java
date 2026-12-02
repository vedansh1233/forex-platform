package com.forex.forex_platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forex.forex_platform.repository.HoldingRepository;
import com.forex.forex_platform.repository.LimitOrderRepository;
import com.forex.forex_platform.repository.PriceAlertRepository;
import com.forex.forex_platform.repository.RecurringBuyRepository;
import com.forex.forex_platform.repository.UserRepository;
import com.forex.forex_platform.repository.WalletRepository;
import com.forex.forex_platform.repository.WalletTransactionRepository;
import com.forex.forex_platform.service.RecurringBuyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Recurring buys (auto-invest), portfolio performance and the leaderboard. Offline prices, jobs off. */
@SpringBootTest
@AutoConfigureMockMvc
class PortfolioRecurringIntegrationTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RecurringBuyService recurringBuyService;

    @Autowired
    private PriceAlertRepository alertRepository;

    @Autowired
    private LimitOrderRepository orderRepository;

    @Autowired
    private RecurringBuyRepository recurringBuyRepository;

    @Autowired
    private WalletTransactionRepository transactionRepository;

    @Autowired
    private HoldingRepository holdingRepository;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    void cleanDatabase() {
        alertRepository.deleteAll();
        orderRepository.deleteAll();
        recurringBuyRepository.deleteAll();
        transactionRepository.deleteAll();
        holdingRepository.deleteAll();
        walletRepository.deleteAll();
        userRepository.deleteAll();
    }

    // --- helpers ---

    private String register(String name, String email, boolean withWallet) throws Exception {
        String body = mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fullName":"%s","email":"%s","password":"password123"}""".formatted(name, email)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String token = "Bearer " + objectMapper.readTree(body).get("token").asText();
        if (withWallet) {
            mvc.perform(post("/api/wallet/create").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isCreated());
        }
        return token;
    }

    private JsonNode body(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private ResultActions postJson(String url, String token, String content) throws Exception {
        return mvc.perform(post(url).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(content));
    }

    private ResultActions plan(String token, String from, String to, String amount, String frequency) throws Exception {
        return postJson("/api/recurring-buys", token, """
                {"from":"%s","to":"%s","amount":%s,"frequency":"%s"}""".formatted(from, to, amount, frequency));
    }

    private void convert(String token, String from, String to, String amount) throws Exception {
        postJson("/api/wallet/convert", token, """
                {"from":"%s","to":"%s","amount":%s}""".formatted(from, to, amount))
                .andExpect(status().isOk());
    }

    private BigDecimal balance(String token) throws Exception {
        return body(mvc.perform(get("/api/wallet/my").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())).get("balance").decimalValue();
    }

    private JsonNode performance(String token, int days) throws Exception {
        return body(mvc.perform(get("/api/portfolio/performance").param("days", String.valueOf(days))
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk()));
    }

    // --- recurring buys ---

    @Test
    void recurringBuyBuysNowAndThenOnSchedule() throws Exception {
        String token = register("Dca Fan", "dca@example.com", true);

        JsonNode created = body(plan(token, "USD", "BTC", "100", "WEEKLY")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.executions").value(1))
                .andExpect(jsonPath("$.totalSpent").value(100))
                .andExpect(jsonPath("$.averageRate").isNumber()));
        assertThat(created.get("totalReceived").decimalValue()).isPositive();
        assertThat(balance(token)).isEqualByComparingTo("9900");

        // Not due yet
        assertThat(recurringBuyService.runDue(LocalDateTime.now())).isZero();
        // A week and a day later: one buy, even though it's past due
        assertThat(recurringBuyService.runDue(LocalDateTime.now().plusDays(8))).isEqualTo(1);
        assertThat(recurringBuyService.runDue(LocalDateTime.now().plusDays(8))).isZero();
        assertThat(balance(token)).isEqualByComparingTo("9800");

        mvc.perform(get("/api/recurring-buys").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].executions").value(2))
                .andExpect(jsonPath("$[0].totalSpent").value(200))
                .andExpect(jsonPath("$[0].lastError").isEmpty());

        // Every buy is an ordinary conversion in the ledger
        mvc.perform(get("/api/wallet/transactions").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.totalItems").value(3));
    }

    @Test
    void pauseResumeAndCancel() throws Exception {
        String token = register("Dca Fan", "dca@example.com", true);
        long id = body(plan(token, "USD", "ETH", "50", "DAILY").andExpect(status().isCreated())).get("id").asLong();

        postJson("/api/recurring-buys/" + id + "/pause", token, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAUSED"));
        assertThat(recurringBuyService.runDue(LocalDateTime.now().plusDays(30))).isZero();
        postJson("/api/recurring-buys/" + id + "/pause", token, "").andExpect(status().isConflict());

        JsonNode resumed = body(postJson("/api/recurring-buys/" + id + "/resume", token, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE")));
        assertThat(LocalDateTime.parse(resumed.get("nextRunAt").asText())).isAfter(LocalDateTime.now());

        // Someone else's plan is invisible
        String other = register("Other Person", "other@example.com", true);
        postJson("/api/recurring-buys/" + id + "/cancel", other, "").andExpect(status().isNotFound());

        postJson("/api/recurring-buys/" + id + "/cancel", token, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.nextRunAt").isEmpty());
        postJson("/api/recurring-buys/" + id + "/cancel", token, "").andExpect(status().isConflict());
        postJson("/api/recurring-buys/" + id + "/resume", token, "").andExpect(status().isConflict());
        assertThat(recurringBuyService.runDue(LocalDateTime.now().plusDays(30))).isZero();
    }

    @Test
    void scheduledRunWithoutFundsIsSkippedNotCancelled() throws Exception {
        String token = register("Dca Fan", "dca@example.com", true);
        plan(token, "USD", "SOL", "6000", "DAILY").andExpect(status().isCreated());

        assertThat(recurringBuyService.runDue(LocalDateTime.now().plusDays(2))).isZero();
        mvc.perform(get("/api/recurring-buys").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].executions").value(1))
                .andExpect(jsonPath("$[0].lastError").value(org.hamcrest.Matchers.startsWith("Insufficient USD")));
        assertThat(balance(token)).isEqualByComparingTo("4000");
    }

    @Test
    void recurringBuyValidation() throws Exception {
        String token = register("Dca Fan", "dca@example.com", true);
        plan(token, "USD", "BTC", "20000", "DAILY")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.startsWith("Insufficient USD")));
        postJson("/api/recurring-buys", token, """
                {"from":"USD","to":"BTC","amount":10}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.frequency").exists());
        plan(token, "USD", "USD", "10", "DAILY").andExpect(status().isBadRequest());
        plan(token, "USD", "BTC", "10.001", "DAILY").andExpect(status().isBadRequest());
        plan(token, "USD", "BTC", "10", "HOURLY").andExpect(status().isBadRequest());

        mvc.perform(get("/api/recurring-buys").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/recurring-buys")).andExpect(status().isUnauthorized());
    }

    @Test
    void atMostTenPlans() throws Exception {
        String token = register("Dca Fan", "dca@example.com", true);
        for (int i = 0; i < 10; i++) {
            plan(token, "USD", "BTC", "10", "MONTHLY").andExpect(status().isCreated());
        }
        plan(token, "USD", "BTC", "10", "MONTHLY").andExpect(status().isConflict());
    }

    // --- performance ---

    @Test
    void freshWalletHasNoProfitOrLoss() throws Exception {
        String token = register("New Trader", "new@example.com", true);
        JsonNode perf = performance(token, 30);
        assertThat(perf.get("totalValue").decimalValue()).isEqualByComparingTo("10000");
        assertThat(perf.get("netDeposits").decimalValue()).isEqualByComparingTo("10000");
        assertThat(perf.get("pnl").decimalValue()).isEqualByComparingTo("0");
        assertThat(perf.get("pnlPercent").decimalValue()).isEqualByComparingTo("0");
        assertThat(perf.get("positions")).isEmpty();
        assertThat(perf.get("history")).hasSize(30);
        assertThat(perf.get("history").get(0).get("value").decimalValue()).isEqualByComparingTo("10000");
    }

    @Test
    void performanceTracksCostBasisAndUnrealizedProfit() throws Exception {
        String token = register("Pnl Watcher", "pnl@example.com", true);
        convert(token, "USD", "BTC", "2500");
        convert(token, "USD", "EUR", "1000");
        // Half the BTC moves into ETH, carrying half its cost
        BigDecimal btc = body(mvc.perform(get("/api/wallet/my").header(HttpHeaders.AUTHORIZATION, token)))
                .get("holdings").get(2).get("amount").decimalValue();
        convert(token, "BTC", "ETH", btc.divide(BigDecimal.valueOf(2)).setScale(8, java.math.RoundingMode.DOWN).toPlainString());

        JsonNode perf = performance(token, 7);
        BigDecimal total = perf.get("totalValue").decimalValue();
        assertThat(perf.get("cash").decimalValue()).isEqualByComparingTo("6500");
        assertThat(perf.get("pnl").decimalValue()).isEqualByComparingTo(total.subtract(new BigDecimal("10000")));
        assertThat(perf.get("realizedPnl").decimalValue()).isEqualByComparingTo("0");
        assertThat(perf.get("unrealizedPnl").decimalValue()).isEqualByComparingTo(perf.get("pnl").decimalValue());

        BigDecimal costs = BigDecimal.ZERO;
        for (JsonNode position : perf.get("positions")) {
            costs = costs.add(position.get("costBasis").decimalValue());
            assertThat(position.get("pnl").decimalValue()).isEqualByComparingTo(
                    position.get("value").decimalValue().subtract(position.get("costBasis").decimalValue()));
        }
        assertThat(perf.get("positions")).hasSize(3);
        assertThat(costs).isCloseTo(new BigDecimal("3500"), org.assertj.core.api.Assertions.within(new BigDecimal("0.02")));

        JsonNode history = perf.get("history");
        assertThat(history).hasSize(7);
        assertThat(history.get(6).get("value").decimalValue()).isEqualByComparingTo(total);
    }

    @Test
    void convertingBackToCashRealizesProfit() throws Exception {
        String token = register("Round Trip", "trip@example.com", true);
        convert(token, "USD", "EUR", "1000");
        BigDecimal eur = body(mvc.perform(get("/api/wallet/my").header(HttpHeaders.AUTHORIZATION, token)))
                .get("holdings").get(1).get("amount").decimalValue();
        convert(token, "EUR", "USD", eur.toPlainString());

        JsonNode perf = performance(token, 30);
        assertThat(perf.get("positions")).isEmpty();
        assertThat(perf.get("realizedPnl").decimalValue()).isEqualByComparingTo(perf.get("pnl").decimalValue());
        assertThat(perf.get("unrealizedPnl").decimalValue()).isEqualByComparingTo("0");
        assertThat(perf.get("totalValue").decimalValue()).isEqualByComparingTo(balance(token));
    }

    @Test
    void performanceValidatesDaysAndNeedsWallet() throws Exception {
        String token = register("No Wallet", "nowallet@example.com", false);
        mvc.perform(get("/api/portfolio/performance").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNotFound());
        String withWallet = register("Has Wallet", "wallet@example.com", true);
        mvc.perform(get("/api/portfolio/performance").param("days", "3").header(HttpHeaders.AUTHORIZATION, withWallet))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/portfolio/performance")).andExpect(status().isUnauthorized());
    }

    // --- leaderboard ---

    @Test
    void leaderboardRanksTradersAndHidesFullNames() throws Exception {
        String alex = register("Alex Morgan", "alex@example.com", true);
        String sam = register("Sam Lee Carter", "sam@example.com", true);
        String nowallet = register("Pat", "pat@example.com", false);
        convert(sam, "USD", "BTC", "5000");

        JsonNode board = body(mvc.perform(get("/api/portfolio/leaderboard").header(HttpHeaders.AUTHORIZATION, alex))
                .andExpect(status().isOk()));
        assertThat(board.get("traders").asInt()).isEqualTo(2);
        assertThat(board.get("top")).hasSize(2);
        assertThat(board.get("top").get(0).get("rank").asInt()).isEqualTo(1);
        assertThat(board.get("you").get("name").asText()).isEqualTo("Alex M.");
        assertThat(board.get("you").get("you").asBoolean()).isTrue();
        assertThat(board.get("you").get("topAsset").isNull()).isTrue();
        assertThat(board.toString()).doesNotContain("Morgan").doesNotContain("@example.com");

        JsonNode samEntry = board.get("top").get(0).get("name").asText().equals("Sam C.")
                ? board.get("top").get(0) : board.get("top").get(1);
        assertThat(samEntry.get("name").asText()).isEqualTo("Sam C.");
        assertThat(samEntry.get("topAsset").asText()).isEqualTo("BTC");
        assertThat(samEntry.get("you").asBoolean()).isFalse();

        mvc.perform(get("/api/portfolio/leaderboard").header(HttpHeaders.AUTHORIZATION, nowallet))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.you").isEmpty());
    }
}
