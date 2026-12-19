package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** One cashier's turn at the counter, from the opening cash to the cash count. Posted to the ledger when closed. */
@Entity @Table(name = "pos_shift", indexes = @Index(name = "ix_pos_shift_cashier", columnList = "cashier_id, status"))
public class PosShift {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(name = "store_id", nullable = false) public Long storeId;
    @Column(name = "cashier_id", nullable = false) public Long cashierId;
    @Column(name = "cashier_name", length = 160) public String cashierName;
    @Column(name = "opened_at", nullable = false) public LocalDateTime openedAt = LocalDateTime.now();
    @Column(name = "opening_cash", nullable = false, precision = 14, scale = 2) public BigDecimal openingCash = BigDecimal.ZERO;
    /** OPEN or CLOSED */
    @Column(nullable = false, length = 8) public String status = "OPEN";
    @Column(name = "closed_at") public LocalDateTime closedAt;
    @Column(name = "closed_by", length = 160) public String closedBy;
    @Column(name = "expected_cash", precision = 14, scale = 2) public BigDecimal expectedCash;
    @Column(name = "counted_cash", precision = 14, scale = 2) public BigDecimal countedCash;
    /** Bills and coins counted, e.g. "1000 x 3, 500 x 2". */
    @Column(length = 300) public String denominations;
    @Column(length = 300) public String note;
    @Column(name = "journal_no", length = 30) public String journalNo;
    public boolean isOpen() { return "OPEN".equals(status); }
    public BigDecimal getDifference() { return countedCash == null || expectedCash == null ? BigDecimal.ZERO : countedCash.subtract(expectedCash); }
}
