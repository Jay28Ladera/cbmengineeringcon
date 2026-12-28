package com.asmsi.admin_system.accounting;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** The project side asking Accounting to bill a job order: what for, and how far the work is. */
@Entity
@Table(name = "acc_billing_request", indexes = @Index(columnList = "job_order_id"))
public class BillingRequest {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "job_order_id", nullable = false) public Long jobOrderId;
    /** DOWNPAYMENT, PROGRESS or RETENTION */
    @Column(nullable = false, length = 12) public String kind = "PROGRESS";
    @Column(name = "progress_pct") public Integer progressPct;
    @Column(length = 1000) public String note;
    /** OPEN, BILLED or CLOSED (not billed) */
    @Column(nullable = false, length = 8) public String status = "OPEN";
    @Column(name = "requested_by", length = 160) public String requestedBy;
    @Column(name = "requested_by_id") public Long requestedById;
    @Column(name = "requested_at") public LocalDateTime requestedAt = LocalDateTime.now();
    @Column(name = "closed_by", length = 160) public String closedBy;
    @Column(name = "closed_at") public LocalDateTime closedAt;
    @Column(name = "billing_id") public Long billingId;
    public Long getId() { return id; }
    public boolean isOpen() { return "OPEN".equals(status); }
    public String getKindLabel() { return switch (kind) { case "DOWNPAYMENT" -> "Downpayment"; case "RETENTION" -> "Retention release"; default -> "Progress billing"; }; }
    public String getStatusLabel() { return switch (status) { case "BILLED" -> "Billed"; case "CLOSED" -> "Closed"; default -> "Waiting for Accounting"; }; }
}
