package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Cash put in or taken out of the drawer during a shift, other than sales. */
@Entity @Table(name = "pos_cash_move", indexes = @Index(name = "ix_pos_cash_shift", columnList = "shift_id"))
public class PosCashMove {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "shift_id", nullable = false) public Long shiftId;
    /** IN (change fund), OUT (pick-up to the safe or office), EXPENSE */
    @Column(nullable = false, length = 8) public String kind;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal amount;
    @Column(nullable = false, length = 200) public String reason;
    /** Expense account, for EXPENSE. */
    @Column(name = "account_id") public Long accountId;
    @Column(name = "approved_by", length = 160) public String approvedBy;
    @Column(name = "created_by", length = 160) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
}
