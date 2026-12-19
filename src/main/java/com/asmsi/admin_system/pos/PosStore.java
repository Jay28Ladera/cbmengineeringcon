package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;

/** A store that sells at the counter. A business of its own: separate stock, items, suppliers and books from CBM. */
@Entity @Table(name = "pos_store")
public class PosStore {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 80) public String name;
    /** Start of its receipt numbers, e.g. CAR gives CAR-0000001. */
    @Column(nullable = false, unique = true, length = 6) public String code;
    @Column(length = 300) public String address;
    @Column(length = 60) public String phone;
    @Column(name = "receipt_footer", length = 300) public String receiptFooter;
    /** Registered name and TIN printed on receipts; may differ from CBM's. */
    @Column(name = "business_name", length = 160) public String businessName;
    @Column(length = 40) public String tin;
    /** Empty (old rows) = yes. */
    @Column(name = "vat_registered") public Boolean vatRegistered = true;
    /** Discounts above this percent need a supervisor. */
    @Column(name = "max_discount", nullable = false, precision = 5, scale = 2) public BigDecimal maxDiscount = new BigDecimal("5");
    @Column(name = "last_receipt", nullable = false) public long lastReceipt;
    @Column(nullable = false) public boolean active = true;
    public boolean isVat() { return vatRegistered == null || vatRegistered; }
    public Long getId() { return id; }
}
