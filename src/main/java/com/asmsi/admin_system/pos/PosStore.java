package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;

/** A store that sells at the counter. Its stock is kept apart from the warehouse (Inventory module). */
@Entity @Table(name = "pos_store")
public class PosStore {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 80) public String name;
    /** Start of its receipt numbers, e.g. CAR gives CAR-0000001. */
    @Column(nullable = false, unique = true, length = 6) public String code;
    @Column(length = 300) public String address;
    @Column(length = 60) public String phone;
    @Column(name = "receipt_footer", length = 300) public String receiptFooter;
    /** Office used for this store's expenses and reports (Admin expenses › Offices). */
    @Column(name = "office_id") public Long officeId;
    /** Money accounts (acc_bank) that cash and non-cash payments go to when a shift is closed. */
    @Column(name = "cash_bank_id", nullable = false) public Long cashBankId;
    @Column(name = "other_bank_id", nullable = false) public Long otherBankId;
    /** Discounts above this percent need a supervisor. */
    @Column(name = "max_discount", nullable = false, precision = 5, scale = 2) public BigDecimal maxDiscount = new BigDecimal("5");
    @Column(name = "last_receipt", nullable = false) public long lastReceipt;
    @Column(nullable = false) public boolean active = true;
    public Long getId() { return id; }
}
