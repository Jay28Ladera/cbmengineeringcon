package com.asmsi.admin_system.accounting;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * The site asking to bill the client on a job order.
 *
 * Downpayment: sent with the billing letter signed by the client, straight to Accounting for record.
 * Progress: Project Manager, then Operations Manager, then the client signs the letter, then Accounting records it.
 * Nothing here waits for the client's payment.
 */
@Entity
@Table(name = "acc_billing_request", indexes = @Index(columnList = "job_order_id"))
public class BillingRequest {
    /** The states of a request that is not billed, closed or returned yet. */
    public static final java.util.List<String> LIVE = java.util.List.of("WAIT_PM", "WAIT_OM", "WAIT_CL", "OPEN");

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "job_order_id", nullable = false) public Long jobOrderId;
    /** DOWNPAYMENT, PROGRESS or RETENTION */
    @Column(nullable = false, length = 12) public String kind = "PROGRESS";
    /** Progress of the site when the request was made. */
    @Column(name = "progress_pct") public Integer progressPct;
    /** The part of the contract to bill this time (null on requests made before this was asked). */
    @Column(name = "bill_pct", precision = 6, scale = 2) public BigDecimal billPct;
    @Column(length = 1000) public String note;
    /** WAIT_PM, WAIT_OM, WAIT_CL (client's signature), OPEN (with Accounting), BILLED, CLOSED (not billed) or RETURNED */
    @Column(nullable = false, length = 8) public String status = "OPEN";
    @Column(name = "requested_by", length = 160) public String requestedBy;
    @Column(name = "requested_by_id") public Long requestedById;
    @Column(name = "requested_at") public LocalDateTime requestedAt = LocalDateTime.now();
    @Column(name = "pm_by", length = 160) public String pmBy;
    @Column(name = "pm_at") public LocalDateTime pmAt;
    @Column(name = "om_by", length = 160) public String omBy;
    @Column(name = "om_by_id") public Long omById;
    @Column(name = "om_at") public LocalDateTime omAt;
    /** When the letter signed by the client was attached. */
    @Column(name = "signed_at") public LocalDateTime signedAt;
    @Column(name = "return_note", length = 600) public String returnNote;
    @Column(name = "closed_by", length = 160) public String closedBy;
    @Column(name = "closed_at") public LocalDateTime closedAt;
    @Column(name = "billing_id") public Long billingId;

    public Long getId() { return id; }
    public boolean isOpen() { return "OPEN".equals(status); }
    public boolean isLive() { return LIVE.contains(status); }
    public boolean isWaitingApproval() { return "WAIT_PM".equals(status) || "WAIT_OM".equals(status); }
    public String getKindLabel() { return switch (kind) { case "DOWNPAYMENT" -> "Downpayment"; case "RETENTION" -> "Retention release"; default -> "Progress billing"; }; }
    /** "Progress billing · 20% of the contract" */
    public String getTitle() {
        if (billPct != null) return getKindLabel() + " · " + BillingRequestService.pct(billPct) + " of the contract";
        return getKindLabel() + (progressPct != null ? " · " + progressPct + "% done" : "");
    }
    public String getStatusLabel() {
        return switch (status) {
            case "WAIT_PM" -> "For approval: Project Manager";
            case "WAIT_OM" -> "For approval: Operations Manager";
            case "WAIT_CL" -> "For the client's signature";
            case "BILLED" -> "Billed";
            case "CLOSED" -> "Closed";
            case "RETURNED" -> "Returned";
            default -> "With Accounting, for recording";
        };
    }
}
