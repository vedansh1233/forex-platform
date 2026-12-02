package com.forex.forex_platform.repository;

import com.forex.forex_platform.entity.Wallet;
import com.forex.forex_platform.entity.WalletTransaction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface WalletTransactionRepository extends JpaRepository<WalletTransaction, Long> {

    /** Newest first; id breaks ties between entries created in the same instant. */
    Page<WalletTransaction> findByWalletOrderByCreatedAtDescIdDesc(Wallet wallet, Pageable pageable);

    /** The whole ledger of a wallet, oldest first (for replaying positions). */
    List<WalletTransaction> findByWalletOrderByCreatedAtAscIdAsc(Wallet wallet);

    /** Total deposited per wallet: rows of {walletId, sum(toAmount)}. Deposits are always in USD. */
    @Query("select t.wallet.id, sum(t.toAmount) from WalletTransaction t "
            + "where t.type = com.forex.forex_platform.entity.TransactionType.DEPOSIT group by t.wallet.id")
    List<Object[]> sumDepositsByWallet();
}
