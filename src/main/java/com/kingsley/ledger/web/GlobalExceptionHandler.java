package com.kingsley.ledger.web;

import com.kingsley.ledger.exception.AccountNotFoundException;
import com.kingsley.ledger.exception.CurrencyMismatchException;
import com.kingsley.ledger.exception.InsufficientFundsException;
import com.kingsley.ledger.service.LedgerService.DuplicateTransferException;
import com.kingsley.ledger.web.dto.Dtos.ErrorResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(AccountNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(AccountNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ErrorResponse.of("ACCOUNT_NOT_FOUND", e.getMessage()));
    }

    /**
     * 409 rather than 400: the request was well formed, but the current state of the
     * account makes it impossible to fulfil. A client may legitimately retry later.
     */
    @ExceptionHandler(InsufficientFundsException.class)
    public ResponseEntity<ErrorResponse> handleInsufficientFunds(InsufficientFundsException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ErrorResponse.of("INSUFFICIENT_FUNDS", e.getMessage()));
    }

    @ExceptionHandler(CurrencyMismatchException.class)
    public ResponseEntity<ErrorResponse> handleCurrencyMismatch(CurrencyMismatchException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ErrorResponse.of("CURRENCY_MISMATCH", e.getMessage()));
    }

    /**
     * Two identical requests raced and this one lost. The winner already moved the money,
     * so the correct client behaviour is simply to retry the request, which will then hit
     * the idempotent fast path and receive the original transfer.
     */
    @ExceptionHandler(DuplicateTransferException.class)
    public ResponseEntity<ErrorResponse> handleDuplicate(DuplicateTransferException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ErrorResponse.of("DUPLICATE_TRANSFER",
                        "A transfer with this Idempotency-Key is already being processed. Retry to fetch it."));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException e) {
        String details = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + " " + f.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return ResponseEntity.badRequest()
                .body(ErrorResponse.of("VALIDATION_FAILED", details));
    }
}
