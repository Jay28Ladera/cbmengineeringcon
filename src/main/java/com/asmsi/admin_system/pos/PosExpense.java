package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** A store expense not paid from the drawer, such as rent or salaries. Drawer expenses are in PosCashMove. */
@Entity @Table(name = "pos_expense", indexes = @Index(name = "ix_pos_expense_date", columnList = "spent_on"))
public class PosExpense {
    /** Suggestions; another kind can be typed. */
    public static final List<String> KINDS = List.of("Rent", "Salaries", "Electricity and water", "Internet and phone", "Delivery and fuel", "Store supplies", "Repairs", "Taxes and permits", "Other");

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "store_id", nullable = false) public Long storeId;
    @Column(name = "spent_on", nullable = false) public LocalDate spentOn = LocalDate.now();
    @Column(nullable = false, length = 60) public String category;
    @Column(nullable = false, length = 200) public String description;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal amount;
    @Column(name = "ref_no", length = 60) public String refNo;
    @Column(nullable = false) public boolean cancelled;
    @Column(name = "created_by", length = 160) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
}
