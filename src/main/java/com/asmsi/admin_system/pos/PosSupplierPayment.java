package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Money paid to a supplier for one delivery. */
@Entity @Table(name = "pos_supplier_payment", indexes = @Index(name = "ix_pos_supplier_payment", columnList = "delivery_id"))
public class PosSupplierPayment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "delivery_id", nullable = false) public Long deliveryId;
    @Column(name = "store_id", nullable = false) public Long storeId;
    @Column(name = "paid_on", nullable = false) public LocalDate paidOn = LocalDate.now();
    @Column(nullable = false, length = 10) public String method;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal amount;
    @Column(length = 80) public String reference;
    /** Its delivery was cancelled. */
    @Column(nullable = false) public boolean cancelled;
    @Column(name = "created_by", length = 160) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    public String getMethodLabel() { return PosMethod.label(method); }
}
