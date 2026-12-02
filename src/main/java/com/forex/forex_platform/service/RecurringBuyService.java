package com.forex.forex_platform.service;

import com.forex.forex_platform.dto.CreateRecurringBuyRequest;
import com.forex.forex_platform.dto.RecurringBuyResponse;

import java.time.LocalDateTime;
import java.util.List;

public interface RecurringBuyService {

    /** Creates the plan and runs its first buy immediately (400 if funds are short). */
    RecurringBuyResponse create(String email, CreateRecurringBuyRequest request);

    /** The user's 50 most recent plans, newest first. */
    List<RecurringBuyResponse> list(String email);

    RecurringBuyResponse pause(String email, Long id);

    RecurringBuyResponse resume(String email, Long id);

    RecurringBuyResponse cancel(String email, Long id);

    /** Runs every active plan that is due at {@code now}; returns how many bought. */
    int runDue(LocalDateTime now);

    default int runDue() {
        return runDue(LocalDateTime.now());
    }
}
