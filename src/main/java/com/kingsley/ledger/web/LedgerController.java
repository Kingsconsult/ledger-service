package com.kingsley.ledger.web;

import com.kingsley.ledger.domain.Account;
import com.kingsley.ledger.domain.Transfer;
import com.kingsley.ledger.repository.LedgerEntryRepository;
import com.kingsley.ledger.service.LedgerService;
import com.kingsley.ledger.web.dto.Dtos.AccountResponse;
import com.kingsley.ledger.web.dto.Dtos.LedgerEntryResponse;
import com.kingsley.ledger.web.dto.Dtos.OpenAccountRequest;
import com.kingsley.ledger.web.dto.Dtos.TransferRequest;
import com.kingsley.ledger.web.dto.Dtos.TransferResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Ledger", description = "Accounts, transfers and the double-entry ledger")
public class LedgerController {

    private final LedgerService ledgerService;
    private final LedgerEntryRepository ledgerEntryRepository;

    public LedgerController(LedgerService ledgerService,
                            LedgerEntryRepository ledgerEntryRepository) {
        this.ledgerService = ledgerService;
        this.ledgerEntryRepository = ledgerEntryRepository;
    }

    @PostMapping("/accounts")
    @Operation(summary = "Open a new account with a zero balance")
    public ResponseEntity<AccountResponse> openAccount(@Valid @RequestBody OpenAccountRequest request) {
        Account account = ledgerService.openAccount(request.ownerName(), request.currency());
        return ResponseEntity.status(HttpStatus.CREATED).body(AccountResponse.from(account));
    }

    @GetMapping("/accounts/{id}")
    @Operation(summary = "Fetch an account and its current balance")
    public AccountResponse getAccount(@PathVariable Long id) {
        return AccountResponse.from(ledgerService.getAccount(id));
    }

    /**
     * The Idempotency-Key header is required. A client that times out and retries sends the
     * same key; the money moves exactly once and the original result is returned.
     */
    @PostMapping("/transfers")
    @Operation(summary = "Transfer funds between two accounts (idempotent)")
    public ResponseEntity<TransferResponse> transfer(
            @Parameter(description = "Unique per logical transfer; retries must reuse it", required = true)
            @RequestHeader("Idempotency-Key") @NotBlank String idempotencyKey,
            @Valid @RequestBody TransferRequest request) {

        Transfer transfer = ledgerService.transfer(
                idempotencyKey,
                request.sourceAccountId(),
                request.destinationAccountId(),
                request.amount(),
                request.currency());

        return ResponseEntity.status(HttpStatus.CREATED).body(TransferResponse.from(transfer));
    }

    @GetMapping("/accounts/{id}/transactions")
    @Operation(summary = "Ledger history for an account, newest first")
    public List<LedgerEntryResponse> transactions(
            @PathVariable Long id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        ledgerService.getAccount(id); // 404 if the account does not exist

        Page<LedgerEntryResponse> entries = ledgerEntryRepository
                .findByAccountIdOrderByCreatedAtDesc(id, PageRequest.of(page, size))
                .map(LedgerEntryResponse::from);

        return entries.getContent();
    }
}
