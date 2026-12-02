package com.forex.forex_platform.repository;

import com.forex.forex_platform.entity.RecurringBuy;
import com.forex.forex_platform.entity.RecurringStatus;
import com.forex.forex_platform.entity.Wallet;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RecurringBuyRepository extends JpaRepository<RecurringBuy, Long> {

    List<RecurringBuy> findTop50ByWalletOrderByCreatedAtDescIdDesc(Wallet wallet);

    long countByWalletAndStatusIn(Wallet wallet, Collection<RecurringStatus> statuses);

    List<RecurringBuy> findByStatusAndNextRunAtLessThanEqualOrderByIdAsc(RecurringStatus status, LocalDateTime time);

    @Query("select r.wallet.id from RecurringBuy r where r.id = :id")
    Optional<Long> findWalletIdById(@Param("id") Long id);
}
