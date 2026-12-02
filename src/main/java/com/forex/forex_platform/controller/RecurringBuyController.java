package com.forex.forex_platform.controller;

import com.forex.forex_platform.dto.CreateRecurringBuyRequest;
import com.forex.forex_platform.dto.RecurringBuyResponse;
import com.forex.forex_platform.service.RecurringBuyService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Recurring buys (auto-invest): convert a fixed amount on a schedule. */
@RestController
@RequestMapping("/api/recurring-buys")
@RequiredArgsConstructor
@Tag(name = "Recurring buys")
public class RecurringBuyController {

    private final RecurringBuyService service;

    /** Creates the plan and runs the first buy immediately. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RecurringBuyResponse create(Authentication authentication,
                                       @Valid @RequestBody CreateRecurringBuyRequest request) {
        return service.create(authentication.getName(), request);
    }

    /** The 50 most recent plans, newest first. */
    @GetMapping
    public List<RecurringBuyResponse> list(Authentication authentication) {
        return service.list(authentication.getName());
    }

    @PostMapping("/{id}/pause")
    public RecurringBuyResponse pause(Authentication authentication, @PathVariable Long id) {
        return service.pause(authentication.getName(), id);
    }

    @PostMapping("/{id}/resume")
    public RecurringBuyResponse resume(Authentication authentication, @PathVariable Long id) {
        return service.resume(authentication.getName(), id);
    }

    @PostMapping("/{id}/cancel")
    public RecurringBuyResponse cancel(Authentication authentication, @PathVariable Long id) {
        return service.cancel(authentication.getName(), id);
    }
}
