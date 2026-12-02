package com.forex.forex_platform.controller;

import com.forex.forex_platform.dto.LeaderboardResponse;
import com.forex.forex_platform.dto.PerformanceResponse;
import com.forex.forex_platform.service.PortfolioService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Portfolio analytics: profit and loss, and how traders rank. */
@RestController
@RequestMapping("/api/portfolio")
@RequiredArgsConstructor
@Tag(name = "Portfolio")
public class PortfolioController {

    private final PortfolioService portfolioService;

    /** P&L, cost basis per position, and today's mix valued over the last {@code days} days (7-365). */
    @GetMapping("/performance")
    public PerformanceResponse performance(Authentication authentication,
                                           @RequestParam(defaultValue = "30") int days) {
        return portfolioService.performance(authentication.getName(), days);
    }

    /** Top traders by return, plus your own rank. */
    @GetMapping("/leaderboard")
    public LeaderboardResponse leaderboard(Authentication authentication) {
        return portfolioService.leaderboard(authentication.getName());
    }
}
