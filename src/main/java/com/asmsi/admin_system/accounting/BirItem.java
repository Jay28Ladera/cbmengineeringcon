package com.asmsi.admin_system.accounting;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Any other BIR form or payment of a quarter that the portal doesn't compute (income tax, annual returns, penalties…). A record only: it posts nothing. */
@Entity
@Table(name = "acc_bir_item")
public class BirItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "tax_year", nullable = false) public int year;
    @Column(name = "tax_quarter", nullable = false) public int quarter;
    @Column(nullable = false, length = 40) public String form;
    @Column(length = 300) public String description;
    @Column(precision = 16, scale = 2) public BigDecimal base;
    @Column(precision = 16, scale = 2) public BigDecimal tax;
    @Column(name = "due_date") public LocalDate dueDate;
    @Column(name = "filed_on") public LocalDate filedOn;
    @Column(name = "reference_no", length = 80) public String referenceNo;
    @Column(name = "created_by", length = 120) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    public Long getId() { return id; }
    public boolean isLate() { return filedOn == null && dueDate != null && dueDate.isBefore(LocalDate.now()); }
}
