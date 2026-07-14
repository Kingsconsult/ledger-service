package com.kingsley.ledger.web.dto;

import com.kingsley.ledger.domain.Account;
import com.kingsley.ledger.domain.EntryType;
import com.kingsley.ledger.domain.LedgerEntry;
import com.kingsley.ledger.domain.Transfer;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Request/response payloads. Kept as records — the API contract is deliberately
 * separate from the JPA entities so the database schema can evolve without
 * silently changing the public API.
 */
public final class Dtos {

    private Dtos() {
    }

    public record OpenAccountRequest(
            @NotBlank @Size(max = 120) String ownerName,
            @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "must be a 3-letter ISO code, e.g. NGN")
            String currency) {
    }

    public record TransferRequest(
            @NotNull Long sourceAccountId,
            @NotNull Long destinationAccountId,
            @NotNull
            @DecimalMin(value = "0.0001", message = "amount must be positive")
            @Digits(integer = 15, fraction = 4)
            BigDecimal amount,
            @NotBlank @Pattern(regexp = "^[A-Z]{3}$") String currency) {
    }

    public record AccountResponse(
            Long id,
            String ownerName,
            String currency,
            BigDecimal balance,
            Instant createdAt) {

        public static AccountResponse from(Account a) {
            return new AccountResponse(a.getId(), a.getOwnerName(), a.getCurrency(),
                    a.getBalance(), a.getCreatedAt());
        }
    }

    public record TransferResponse(
            Long id,
            String idempotencyKey,
            Long sourceAccountId,
            Long destinationAccountId,
            BigDecimal amount,
            String currency,
            Instant createdAt) {

        public static TransferResponse from(Transfer t) {
            return new TransferResponse(t.getId(), t.getIdempotencyKey(), t.getSourceId(),
                    t.getDestinationId(), t.getAmount(), t.getCurrency(), t.getCreatedAt());
        }
    }

    public record LedgerEntryResponse(
            Long id,
            Long transferId,
            EntryType entryType,
            BigDecimal amount,
            BigDecimal balanceAfter,
            Instant createdAt) {

        public static LedgerEntryResponse from(LedgerEntry e) {
            return new LedgerEntryResponse(e.getId(), e.getTransferId(), e.getEntryType(),
                    e.getAmount(), e.getBalanceAfter(), e.getCreatedAt());
        }
    }

    public record ErrorResponse(String code, String message, Instant timestamp) {
        public static ErrorResponse of(String code, String message) {
            return new ErrorResponse(code, message, Instant.now());
        }
    }
}
