package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity @Table(name = "pos_return", indexes = {@Index(name = "ix_pos_return_shift", columnList = "shift_id"), @Index(name = "ix_pos_return_sale", columnList = "sale_id")})
public class PosReturn {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(name = "sale_id", nullable = false) public Long saleId;
    @Column(name = "store_id", nullable = false) public Long storeId;
    @Column(name = "shift_id", nullable = false) public Long shiftId;
    @Column(name = "returned_at", nullable = false) public LocalDateTime returnedAt = LocalDateTime.now();
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal total = BigDecimal.ZERO;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal vat = BigDecimal.ZERO;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal cost = BigDecimal.ZERO;
    /** Taken off what the customer owes; the rest was refunded. */
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal credited = BigDecimal.ZERO;
    /** False = damaged: not put back in stock, booked as an inventory loss. */
    @Column(nullable = false) public boolean restocked = true;
    @Column(nullable = false, length = 200) public String reason;
    @Column(name = "created_by", length = 160) public String createdBy;
    @Column(name = "approved_by", length = 160) public String approvedBy;
}
