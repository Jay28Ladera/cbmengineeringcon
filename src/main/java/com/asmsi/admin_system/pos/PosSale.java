package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity @Table(name = "pos_sale", indexes = {@Index(name = "ix_pos_sale_shift", columnList = "shift_id"), @Index(name = "ix_pos_sale_at", columnList = "sold_at"), @Index(name = "ix_pos_sale_customer", columnList = "customer_id")})
public class PosSale {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    /** Sent by the till, so pressing Pay twice or a lost connection never records the sale twice. */
    @Column(name = "client_key", nullable = false, unique = true, length = 60) public String clientKey;
    @Column(name = "store_id", nullable = false) public Long storeId;
    @Column(name = "shift_id", nullable = false) public Long shiftId;
    @Column(name = "cashier_name", length = 160) public String cashierName;
    @Column(name = "sold_at", nullable = false) public LocalDateTime soldAt = LocalDateTime.now();
    @Column(name = "customer_id") public Long customerId;
    @Column(name = "customer_name", length = 160) public String customerName;
    @Column(name = "customer_tin", length = 40) public String customerTin;
    @Column(name = "customer_address", length = 300) public String customerAddress;
    @Column(nullable = false) public boolean contractor;
    /** Total before discounts. */
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal subtotal = BigDecimal.ZERO;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal discount = BigDecimal.ZERO;
    @Column(name = "discount_reason", length = 30) public String discountReason;
    @Column(name = "discount_ref", length = 80) public String discountRef;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal total = BigDecimal.ZERO;
    /** Sales subject to VAT, without the VAT. */
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal vatable = BigDecimal.ZERO;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal vat = BigDecimal.ZERO;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal exempt = BigDecimal.ZERO;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal cost = BigDecimal.ZERO;
    /** Cash handed over and change given. */
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal tendered = BigDecimal.ZERO;
    @Column(name = "change_due", nullable = false, precision = 14, scale = 2) public BigDecimal changeDue = BigDecimal.ZERO;
    /** Part charged to the customer's account, and how much of that came back through returns. */
    @Column(name = "on_account", nullable = false, precision = 14, scale = 2) public BigDecimal onAccount = BigDecimal.ZERO;
    @Column(name = "account_returned", nullable = false, precision = 14, scale = 2) public BigDecimal accountReturned = BigDecimal.ZERO;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal returned = BigDecimal.ZERO;
    /** COMPLETED or VOID */
    @Column(nullable = false, length = 10) public String status = "COMPLETED";
    /** Number of the BIR-registered invoice given with this sale. */
    @Column(name = "invoice_no", length = 40) public String invoiceNo;
    @Column(length = 300) public String note;
    @Column(name = "approved_by", length = 160) public String approvedBy;
    @Column(name = "void_reason", length = 200) public String voidReason;
    @Column(name = "voided_by", length = 160) public String voidedBy;
    public boolean isVoided() { return "VOID".equals(status); }
    public BigDecimal getNet() { return isVoided() ? BigDecimal.ZERO : total.subtract(returned); }
}
