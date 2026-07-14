package com.kingsley.ledger.exception;

public class CurrencyMismatchException extends RuntimeException {

    public CurrencyMismatchException(String requested, String sourceCurrency, String destinationCurrency) {
        super("Currency mismatch: requested " + requested
                + ", source account is " + sourceCurrency
                + ", destination account is " + destinationCurrency);
    }
}
