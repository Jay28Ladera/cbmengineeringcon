package com.asmsi.admin_system.inventory;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Materials released from the warehouse, normally to a job order (they become its material cost). */
@Entity @Table(name = "inv_stock_issue")
public class StockIssue {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(name = "issued_on", nullable = false) public LocalDate issuedOn;
    @Column(name = "job_order_id") public Long jobOrderId;
    /** Person who took the materials. */
    @Column(name = "issued_to", length = 120) public String issuedTo;
    @Column(length = 300) public String purpose;
    /** Location the materials left from (acc_office). */
    @Column(name = "office_id") public Long officeId;
    /** Added on top of the batch cost when a job order uses warehouse stock. */
    @Column(name = "markup_pct", precision = 6, scale = 2) public java.math.BigDecimal markupPct;
    @Column(name = "markup_amount", precision = 14, scale = 2) public java.math.BigDecimal markupAmount;
    public java.math.BigDecimal getMarkup() { return markupAmount == null ? java.math.BigDecimal.ZERO : markupAmount; }
    @Column(nullable = false) public boolean voided;
    @Column(name = "void_reason", length = 300) public String voidReason;
    @Column(name = "created_by", length = 120) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    public Long getId() { return id; }
}
