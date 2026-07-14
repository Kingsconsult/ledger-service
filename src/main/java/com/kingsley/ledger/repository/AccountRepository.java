package com.kingsley.ledger.repository;

import com.kingsley.ledger.domain.Account;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface AccountRepository extends JpaRepository<Account, Long> {

    /**
     * Loads accounts with a PESSIMISTIC_WRITE lock (SELECT ... FOR UPDATE).
     *
     * This is the heart of the concurrency guarantee. Two concurrent transfers out of the
     * same account cannot both read the old balance and both pass the funds check — the
     * second transaction blocks until the first commits, then re-reads the updated balance.
     *
     * The ORDER BY id is deliberate: acquiring row locks in a deterministic order across
     * all transactions is what prevents deadlock when transfers cross (A->B running at the
     * same time as B->A).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id IN :ids ORDER BY a.id ASC")
    List<Account> findAllByIdForUpdate(@Param("ids") List<Long> ids);
}
