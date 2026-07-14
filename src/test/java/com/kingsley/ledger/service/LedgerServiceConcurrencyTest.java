package com.kingsley.ledger.service;

import com.kingsley.ledger.AbstractIntegrationTest;
import com.kingsley.ledger.domain.Account;
import com.kingsley.ledger.domain.LedgerEntry;
import com.kingsley.ledger.exception.InsufficientFundsException;
import com.kingsley.ledger.repository.AccountRepository;
import com.kingsley.ledger.repository.LedgerEntryRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The tests that actually matter. Anyone can move money when one request arrives at a
 * time; the interesting question is what happens when many arrive at once.
 */
class LedgerServiceConcurrencyTest extends AbstractIntegrationTest {

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Account fundedAccount(String owner, String amount) {
        Account account = ledgerService.openAccount(owner, "NGN");
        jdbcTemplate.update("UPDATE account SET balance = ? WHERE id = ?",
                new BigDecimal(amount), account.getId());
        return account;
    }

    @Test
    @DisplayName("100 concurrent transfers out of one account never overdraw it")
    void concurrentWithdrawalsCannotDoubleSpend() throws Exception {
        // 100 units available, 100 threads each trying to move 10 units away.
        // Only 10 of them can legitimately succeed.
        Account source = fundedAccount("Kingsley", "100.0000");
        Account destination = ledgerService.openAccount("Ada", "NGN");

        int threads = 100;
        BigDecimal amount = new BigDecimal("10.0000");

        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch startGun = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(threads);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    startGun.await(); // release everyone at the same instant
                    ledgerService.transfer(UUID.randomUUID().toString(),
                            source.getId(), destination.getId(), amount, "NGN");
                    succeeded.incrementAndGet();
                } catch (InsufficientFundsException e) {
                    rejected.incrementAndGet();
                } catch (Exception e) {
                    // Lock contention may surface as a transient failure; count it as rejected.
                    rejected.incrementAndGet();
                } finally {
                    finished.countDown();
                }
            });
        }

        startGun.countDown();
        assertThat(finished.await(60, TimeUnit.SECONDS)).isTrue();
        pool.shutdown();

        BigDecimal sourceBalance = accountRepository.findById(source.getId()).orElseThrow().getBalance();
        BigDecimal destBalance = accountRepository.findById(destination.getId()).orElseThrow().getBalance();

        // The invariant: the source may never go negative, and every unit that left it
        // must have arrived somewhere. No money invented, none destroyed.
        assertThat(sourceBalance).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(sourceBalance.add(destBalance)).isEqualByComparingTo("100.0000");
        assertThat(succeeded.get()).isEqualTo(10);
        assertThat(rejected.get()).isEqualTo(90);
        assertThat(destBalance).isEqualByComparingTo("100.0000");
    }

    @Test
    @DisplayName("Retrying with the same Idempotency-Key moves the money only once")
    void sameIdempotencyKeyIsAppliedOnce() {
        Account source = fundedAccount("Kingsley", "500.0000");
        Account destination = ledgerService.openAccount("Ada", "NGN");

        String key = UUID.randomUUID().toString();
        BigDecimal amount = new BigDecimal("120.0000");

        var first = ledgerService.transfer(key, source.getId(), destination.getId(), amount, "NGN");
        var replay = ledgerService.transfer(key, source.getId(), destination.getId(), amount, "NGN");

        // Same transfer returned, not a second one.
        assertThat(replay.getId()).isEqualTo(first.getId());

        assertThat(accountRepository.findById(source.getId()).orElseThrow().getBalance())
                .isEqualByComparingTo("380.0000");
        assertThat(accountRepository.findById(destination.getId()).orElseThrow().getBalance())
                .isEqualByComparingTo("120.0000");
    }

    @Test
    @DisplayName("Every transfer writes exactly one DEBIT and one matching CREDIT")
    void transferIsDoubleEntry() {
        Account source = fundedAccount("Kingsley", "50.0000");
        Account destination = ledgerService.openAccount("Ada", "NGN");

        var transfer = ledgerService.transfer(UUID.randomUUID().toString(),
                source.getId(), destination.getId(), new BigDecimal("20.0000"), "NGN");

        List<LedgerEntry> entries = ledgerEntryRepository.findByTransferId(transfer.getId());

        assertThat(entries).hasSize(2);
        assertThat(entries).anySatisfy(e -> {
            assertThat(e.getAccountId()).isEqualTo(source.getId());
            assertThat(e.getEntryType().name()).isEqualTo("DEBIT");
            assertThat(e.getBalanceAfter()).isEqualByComparingTo("30.0000");
        });
        assertThat(entries).anySatisfy(e -> {
            assertThat(e.getAccountId()).isEqualTo(destination.getId());
            assertThat(e.getEntryType().name()).isEqualTo("CREDIT");
            assertThat(e.getBalanceAfter()).isEqualByComparingTo("20.0000");
        });
    }

    @Test
    @DisplayName("A transfer larger than the balance is rejected and changes nothing")
    void insufficientFundsIsRejected() {
        Account source = fundedAccount("Kingsley", "5.0000");
        Account destination = ledgerService.openAccount("Ada", "NGN");

        try {
            ledgerService.transfer(UUID.randomUUID().toString(),
                    source.getId(), destination.getId(), new BigDecimal("6.0000"), "NGN");
        } catch (InsufficientFundsException expected) {
            // exactly what should happen
        }

        assertThat(accountRepository.findById(source.getId()).orElseThrow().getBalance())
                .isEqualByComparingTo("5.0000");
        assertThat(accountRepository.findById(destination.getId()).orElseThrow().getBalance())
                .isEqualByComparingTo("0.0000");
    }
}
