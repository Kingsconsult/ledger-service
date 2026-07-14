package com.kingsley.ledger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A single transfer request.
 *
 * The idempotency_key column carries a UNIQUE constraint. That constraint — not
 * application logic — is what ultimately guarantees a retried request cannot be
 * applied twice, even under a race between two concurrent identical requests.
 */
@Entity
@Table(name = "transfer")
public class Transfer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 80)
    private String idempotencyKey;

    @Column(name = "source_id", nullable = false)
    private Long sourceId;

    @Column(name = "destination_id", nullable = false)
    private Long destinationId;

    @Column(nullable = false)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    protected Transfer() {
        // required by JPA
    }

    public Transfer(String idempotencyKey, Long sourceId, Long destinationId,
                    BigDecimal amount, String currency) {
        this.idempotencyKey = idempotencyKey;
        this.sourceId = sourceId;
        this.destinationId = destinationId;
        this.amount = amount;
        this.currency = currency;
    }

    public Long getId() {
        return id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Long getSourceId() {
        return sourceId;
    }

    public Long getDestinationId() {
        return destinationId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
