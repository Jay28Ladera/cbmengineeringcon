package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Leave filed by HR for an employee. It counts on the pay sheet only after an admin approves it:
 * paid leave pays daily-rate staff one day's rate per leave day, and keeps monthly staff from being
 * marked absent. Unpaid leave only records the reason for the absence.
 */
@Entity
@Table(name = "hr_leave_request", indexes = @Index(columnList = "employee_id"))
public class LeaveRequest {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "employee_id", nullable = false) private Long employeeId;
    /** SIL · VACATION · SICK · EMERGENCY · BEREAVEMENT · MATERNITY · PATERNITY · SOLO_PARENT · UNPAID · OTHER */
    @Column(nullable = false, length = 20) private String kind = "SIL";
    @Column(name = "start_date", nullable = false) private LocalDate startDate;
    @Column(name = "end_date", nullable = false) private LocalDate endDate;
    /** A one-day leave taken as half a day. */
    @Column(name = "half_day") private Boolean halfDay = Boolean.FALSE;
    /** Working days the leave covers (worked out when filed). */
    @Column(precision = 6, scale = 2) private BigDecimal days = BigDecimal.ZERO;
    @Column(nullable = false) private boolean paid = true;
    @Column(length = 600) private String reason;
    /** PENDING · APPROVED · REJECTED · CANCELLED */
    @Column(nullable = false, length = 12) private String status = "PENDING";
    @Column(name = "filed_by", length = 120) private String filedBy;
    @Column(name = "filed_at") private LocalDateTime filedAt;
    @Column(name = "decided_by", length = 120) private String decidedBy;
    @Column(name = "decided_at") private LocalDateTime decidedAt;
    @Column(name = "decision_note", length = 400) private String decisionNote;

    /** Where to send the answer when it was filed on the request form, besides the employee's own address. */
    @Column(name = "contact_email", length = 160) public String contactEmail;

    public boolean isApproved() { return "APPROVED".equals(status); }
    public boolean isPending() { return "PENDING".equals(status); }
    public boolean isHalfDay() { return halfDay != null && halfDay; }
    /** Part of the day covered on a date: ½ for a half-day leave, else 1. */
    public BigDecimal fractionFor(LocalDate d) { return isHalfDay() ? new BigDecimal("0.5") : BigDecimal.ONE; }
    public boolean covers(LocalDate d) { return !d.isBefore(startDate) && !d.isAfter(endDate); }

    public Long getId() { return id; }
    public Long getEmployeeId() { return employeeId; }
    public void setEmployeeId(Long v) { employeeId = v; }
    public String getKind() { return kind; }
    public void setKind(String v) { kind = v; }
    public LocalDate getStartDate() { return startDate; }
    public void setStartDate(LocalDate v) { startDate = v; }
    public LocalDate getEndDate() { return endDate; }
    public void setEndDate(LocalDate v) { endDate = v; }
    public Boolean getHalfDay() { return halfDay; }
    public void setHalfDay(Boolean v) { halfDay = v; }
    public BigDecimal getDays() { return days; }
    public void setDays(BigDecimal v) { days = v; }
    public boolean isPaid() { return paid; }
    public void setPaid(boolean v) { paid = v; }
    public String getReason() { return reason; }
    public void setReason(String v) { reason = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { status = v; }
    public String getFiledBy() { return filedBy; }
    public void setFiledBy(String v) { filedBy = v; }
    public LocalDateTime getFiledAt() { return filedAt; }
    public void setFiledAt(LocalDateTime v) { filedAt = v; }
    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String v) { decidedBy = v; }
    public LocalDateTime getDecidedAt() { return decidedAt; }
    public void setDecidedAt(LocalDateTime v) { decidedAt = v; }
    public String getDecisionNote() { return decisionNote; }
    public void setDecisionNote(String v) { decisionNote = v; }
}
