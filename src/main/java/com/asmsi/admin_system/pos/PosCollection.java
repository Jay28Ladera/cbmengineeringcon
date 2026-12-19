package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Payment received from a customer for what they owe. */
@Entity @Table(name = "pos_collection", indexes = @Index(name = "ix_pos_collection_customer", columnList = "customer_id"))
public class PosCollection {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(name = "customer_id", nullable = false) public Long customerId;
    @Column(name = "shift_id", nullable = false) public Long shiftId;
    @Column(nullable = false, length = 10) public String method;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal amount;
    @Column(length = 80) public String reference;
    @Column(name = "received_at", nullable = false) public LocalDateTime receivedAt = LocalDateTime.now();
    @Column(name = "received_by", length = 160) public String receivedBy;
    @Column(name = "balance_after", nullable = false, precision = 14, scale = 2) public BigDecimal balanceAfter;
    public String getMethodLabel() { return PosMethod.label(method); }
}
