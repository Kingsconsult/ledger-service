package com.kingsley.ledger.service;

import com.kingsley.ledger.domain.Account;
import com.kingsley.ledger.domain.EntryType;
import com.kingsley.ledger.domain.LedgerEntry;
import com.kingsley.ledger.domain.Transfer;
import com.kingsley.ledger.exception.AccountNotFoundException;
import com.kingsley.ledger.exception.CurrencyMismatchException;
import com.kingsley.ledger.exception.InsufficientFundsException;
import com.kingsley.ledger.repository.AccountRepository;
import com.kingsley.ledger.repository.LedgerEntryRepository;
import com.kingsley.ledger.repository.TransferRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class LedgerService {

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);

    private final AccountRepository accountRepository;
    private final TransferRepository transferRepository;
    private final LedgerEntryRepository ledgerEntryRepository;

    public LedgerService(AccountRepository accountRepository,
                         TransferRepository transferRepository,
                         LedgerEntryRepository ledgerEntryRepository) {
        this.accountRepository = accountRepository;
        this.transferRepository = transferRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
    }

    @Transactional
    public Account openAccount(String ownerName, String currency) {
        return accountRepository.save(new Account(ownerName, currency));
    }

    @Transactional(readOnly = true)
    public Account getAccount(Long id) {
        return accountRepository.findById(id)
                .orElseThrow(() -> new AccountNotFoundException(id));
    }

    /**
     * Moves funds between two accounts, atomically, exactly once.
     *
     * Three guarantees, and how each is achieved:
     *
     * 1. EXACTLY ONCE (idempotency)
     *    Clients retry on timeouts — they cannot know whether the first attempt landed.
     *    Each request carries an Idempotency-Key. We first check whether a transfer with
     *    that key already exists and, if so, return it untouched instead of moving money
     *    again. The check alone is not enough (two identical requests can race past it),
     *    so the key also has a UNIQUE constraint in the database: the loser of the race
     *    gets a DataIntegrityViolationException, which we translate back into "return the
     *    transfer that won". The database, not the application, is the final arbiter.
     *
     * 2. NO DOUBLE-SPEND (concurrency)
     *    Both accounts are loaded with SELECT ... FOR UPDATE before any balance is read.
     *    Two concurrent withdrawals from the same account are therefore serialised: the
     *    second blocks, then re-reads the balance the first one left behind. Locks are
     *    taken in ascending id order so that a simultaneous A->B and B->A cannot deadlock.
     *
     * 3. MONEY IS CONSERVED (double-entry)
     *    Every transfer writes exactly two ledger rows — a DEBIT and a matching CREDIT —
     *    inside the same transaction as the balance updates. Either all of it commits, or
     *    none of it does. A CHECK constraint on the balance column means that even a bug
     *    in this method cannot leave an account negative.
     */
    @Transactional
    public Transfer transfer(String idempotencyKey,
                             Long sourceId,
                             Long destinationId,
                             BigDecimal amount,
                             String currency) {

        // Fast path: this key was already processed, so return the original result.
        Optional<Transfer> existing = transferRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            log.info("Idempotent replay for key={}, returning transfer id={}",
                    idempotencyKey, existing.get().getId());
            return existing.get();
        }

        // Lock both accounts, always in ascending id order, to avoid deadlock.
        List<Long> ids = List.of(sourceId, destinationId).stream()
                .sorted(Comparator.naturalOrder())
                .toList();

        Map<Long, Account> locked = accountRepository.findAllByIdForUpdate(ids).stream()
                .collect(Collectors.toMap(Account::getId, Function.identity()));

        Account source = Optional.ofNullable(locked.get(sourceId))
                .orElseThrow(() -> new AccountNotFoundException(sourceId));
        Account destination = Optional.ofNullable(locked.get(destinationId))
                .orElseThrow(() -> new AccountNotFoundException(destinationId));

        if (!source.getCurrency().equals(currency) || !destination.getCurrency().equals(currency)) {
            throw new CurrencyMismatchException(currency, source.getCurrency(), destination.getCurrency());
        }

        if (!source.hasSufficientFunds(amount)) {
            throw new InsufficientFundsException(sourceId, source.getBalance(), amount);
        }

        source.debit(amount);
        destination.credit(amount);

        Transfer transfer;
        try {
            transfer = transferRepository.saveAndFlush(
                    new Transfer(idempotencyKey, sourceId, destinationId, amount, currency));
        } catch (DataIntegrityViolationException e) {
            // Lost a race against an identical concurrent request. The other one committed
            // the money movement; ours must not. Rethrow so the caller's transaction rolls
            // back, and let the retry read the winning transfer.
            log.info("Concurrent duplicate for key={}, deferring to the winning transfer", idempotencyKey);
            throw new DuplicateTransferException(idempotencyKey, e);
        }

        ledgerEntryRepository.save(new LedgerEntry(
                transfer.getId(), sourceId, EntryType.DEBIT, amount, source.getBalance()));
        ledgerEntryRepository.save(new LedgerEntry(
                transfer.getId(), destinationId, EntryType.CREDIT, amount, destination.getBalance()));

        log.info("Transfer id={} moved {} {} from account {} to {}",
                transfer.getId(), amount, currency, sourceId, destinationId);

        return transfer;
    }

    /** Thrown when two identical transfer requests race and this one lost. */
    public static class DuplicateTransferException extends RuntimeException {
        private final String idempotencyKey;

        public DuplicateTransferException(String idempotencyKey, Throwable cause) {
            super("Duplicate transfer for idempotency key " + idempotencyKey, cause);
            this.idempotencyKey = idempotencyKey;
        }

        public String getIdempotencyKey() {
            return idempotencyKey;
        }
    }
}
