package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Items a supplier delivered to a store, and what the store still owes for them. */
@Entity @Table(name = "pos_delivery", indexes = @Index(name = "ix_pos_delivery_supplier", columnList = "supplier_id"))
public class PosDelivery {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(name = "store_id", nullable = false) public Long storeId;
    @Column(name = "supplier_id", nullable = false) public Long supplierId;
    /** The supplier's invoice or delivery receipt number. */
    @Column(name = "ref_no", length = 60) public String refNo;
    @Column(name = "received_on", nullable = false) public LocalDate receivedOn = LocalDate.now();
    @Column(name = "due_on", nullable = false) public LocalDate dueOn = LocalDate.now();
    /** What the supplier charges, VAT included. */
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal total = BigDecimal.ZERO;
    /** VAT inside the total; zero when the supplier charges none or the store is not VAT-registered. */
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal vat = BigDecimal.ZERO;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal paid = BigDecimal.ZERO;
    @Column(nullable = false) public boolean cancelled;
    @Column(length = 300) public String note;
    @Column(name = "created_by", length = 160) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    public BigDecimal getBalance() { return cancelled ? BigDecimal.ZERO : total.subtract(paid); }
    public boolean isOverdue() { return getBalance().signum() > 0 && dueOn.isBefore(LocalDate.now()); }
}
