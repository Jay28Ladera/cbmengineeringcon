package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** A store customer: suki, contractor or company buying on account. */
@Entity @Table(name = "pos_customer")
public class PosCustomer {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, length = 160) public String name;
    @Column(length = 60) public String phone;
    @Column(length = 40) public String tin;
    @Column(length = 300) public String address;
    /** Gets the contractor price. */
    @Column(nullable = false) public boolean contractor;
    /** How much they may owe; zero = no buying on account. */
    @Column(name = "credit_limit", nullable = false, precision = 14, scale = 2) public BigDecimal creditLimit = BigDecimal.ZERO;
    /** What they owe now. Changed only by sales on account, returns and collections. */
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal balance = BigDecimal.ZERO;
    @Column(nullable = false) public boolean active = true;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    public BigDecimal getAvailable() { return creditLimit.subtract(balance).max(BigDecimal.ZERO); }
}
