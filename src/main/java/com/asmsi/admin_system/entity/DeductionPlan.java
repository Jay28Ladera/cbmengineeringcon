package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * A loan, cash advance, sinking fund or other deduction taken a fixed amount per cut-off until
 * the balance reaches zero. With no total amount (e.g. sinking fund) it runs until stopped.
 */
@Entity
@Table(name = "hr_deduction_plan")
public class DeductionPlan {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "employee_id", nullable = false) private Long employeeId;
    /** LOAN, CASH_ADVANCE, SINKING or OTHER_DEDUCTION. */
    @Column(nullable = false, length = 24) private String kind;
    @Column(length = 200) private String description;
    @Column(name = "total_amount", precision = 12, scale = 2) private BigDecimal totalAmount;
    @Column(name = "per_cutoff", nullable = false, precision = 12, scale = 2) private BigDecimal perCutoff;
    @Column(precision = 12, scale = 2) private BigDecimal balance;
    @Column(name = "start_date", nullable = false) private LocalDate startDate;
    @Column(nullable = false) private boolean active = true;
    @Column(name = "created_at") private LocalDateTime createdAt = LocalDateTime.now();

    /**
     * Loans and cash advances: WAIT_PM, WAIT_OM, WAIT_CEO, APPROVED (HR can release it), RELEASED, RETURNED.
     * Empty on schedules made before approvals and on plain deductions: they count as released.
     */
    @Column(name = "approval_status", length = 12) public String approvalStatus;
    @Column(name = "requested_by", length = 120) public String requestedBy;
    @Column(name = "requested_by_id") public Long requestedById;
    @Column(name = "pm_by", length = 120) public String pmBy;
    @Column(name = "pm_at") public LocalDateTime pmAt;
    @Column(name = "om_by", length = 120) public String omBy;
    @Column(name = "om_at") public LocalDateTime omAt;
    @Column(name = "ceo_by", length = 120) public String ceoBy;
    @Column(name = "ceo_at") public LocalDateTime ceoAt;
    @Column(name = "return_note", length = 400) public String returnNote;
    @Column(name = "returned_by", length = 120) public String returnedBy;
    /** What the approvers wrote when they approved, one per line. */
    @Column(name = "approval_remarks", length = 1500) public String approvalRemarks;
    /** How many times it is deducted until it is paid. 0 when there is no end. */
    public int getPayments() { return totalAmount == null || perCutoff == null || perCutoff.signum() <= 0 ? 0 : totalAmount.divide(perCutoff, 0, java.math.RoundingMode.CEILING).intValue(); }
    @Column(name = "released_by", length = 120) public String releasedBy;
    @Column(name = "released_on") public LocalDate releasedOn;
    @Column(name = "release_ref", length = 120) public String releaseRef;

    /** Where to send the answer when it was asked for on the request form, besides the employee's own address. */
    @Column(name = "contact_email", length = 160) public String contactEmail;

    public String getState() { return approvalStatus == null ? "RELEASED" : approvalStatus; }
    public boolean isReleased() { return "RELEASED".equals(getState()); }
    public boolean isWaiting() { return getState().startsWith("WAIT_"); }
    public boolean isApproved() { return "APPROVED".equals(approvalStatus); }
    /** Loans and cash advances are money given out, so they are approved and released first. */
    public boolean isMoneyOut() { return "LOAN".equals(kind) || "CASH_ADVANCE".equals(kind); }
    public String getStateLabel() {
        return switch (getState()) {
            case "WAIT_PM" -> "Waiting for PM"; case "WAIT_OM" -> "Waiting for OM"; case "WAIT_CEO" -> "Waiting for CEO";
            case "APPROVED" -> "Approved, to release"; case "RETURNED" -> "Not approved";
            default -> active ? "Deducting" : balance != null && balance.signum() <= 0 ? "Paid" : "Stopped";
        };
    }
    public String getStateClass() {
        return switch (getState()) {
            case "WAIT_PM", "WAIT_OM", "WAIT_CEO" -> "status-sent"; case "APPROVED" -> "status-accepted"; case "RETURNED" -> "status-rejected";
            default -> active ? "status-new" : balance != null && balance.signum() <= 0 ? "status-accepted" : "";
        };
    }

    public boolean isOpenEnded() { return totalAmount == null; }

    public Long getId() { return id; }
    public Long getEmployeeId() { return employeeId; }
    public void setEmployeeId(Long v) { employeeId = v; }
    public String getKind() { return kind; }
    public void setKind(String v) { kind = v; }
    public String getDescription() { return description; }
    public void setDescription(String v) { description = v; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public void setTotalAmount(BigDecimal v) { totalAmount = v; }
    public BigDecimal getPerCutoff() { return perCutoff; }
    public void setPerCutoff(BigDecimal v) { perCutoff = v; }
    public BigDecimal getBalance() { return balance; }
    public void setBalance(BigDecimal v) { balance = v; }
    public LocalDate getStartDate() { return startDate; }
    public void setStartDate(LocalDate v) { startDate = v; }
    public boolean isActive() { return active; }
    public void setActive(boolean v) { active = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
