package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Money in (+) or out (−) of a shift by method: sales, voids, refunds and collections. */
@Entity @Table(name = "pos_payment", indexes = {@Index(name = "ix_pos_pay_shift", columnList = "shift_id"), @Index(name = "ix_pos_pay_sale", columnList = "sale_id")})
public class PosPayment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "shift_id", nullable = false) public Long shiftId;
    @Column(name = "sale_id") public Long saleId;
    @Column(name = "return_id") public Long returnId;
    @Column(name = "collection_id") public Long collectionId;
    @Column(nullable = false, length = 10) public String method;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal amount;
    @Column(length = 80) public String reference;
    @Column(name = "paid_at", nullable = false) public LocalDateTime paidAt = LocalDateTime.now();
    public String getMethodLabel() { return PosMethod.label(method); }
}
