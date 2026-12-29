package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Overtime waiting for approval: read from the biometric logs, encoded by HR from the employee's form,
 * or filed online by the employee. Only approved OT is written to the
 * time sheet and paid; rejected OT is kept for the record.
 */
@Entity
@Table(name = "hr_ot_request",
       uniqueConstraints = @UniqueConstraint(columnNames = {"period_id", "employee_id", "work_date"}),
       indexes = @Index(columnList = "period_id"))
public class OtRequest {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "period_id", nullable = false) private Long periodId;
    @Column(name = "employee_id", nullable = false) private Long employeeId;
    @Column(name = "work_date", nullable = false) private LocalDate workDate;
    @Column(precision = 5, scale = 2) private BigDecimal hours;
    /** Time in and out from the logs, for the approver. */
    @Column(name = "time_in", length = 8) private String timeIn;
    @Column(name = "time_out", length = 8) private String timeOut;
    /** PENDING · APPROVED · REJECTED */
    @Column(nullable = false, length = 10) private String status = "PENDING";
    /** Where it came from: LOGS (machine), FORM (HR encoded the employee's form), SELF (filed online) or SHEET (typed on the time sheet). Null = LOGS. */
    @Column(length = 10) private String source;
    @Column(length = 400) private String reason;
    @Column(name = "filed_by", length = 120) private String filedBy;
    @Column(name = "filed_at") private LocalDateTime filedAt;
    /** Night-differential hours inside this overtime (from the logs). */
    @Column(name = "nd_hours", precision = 5, scale = 2) private BigDecimal ndHours;
    /** The night hours were typed on the form: they count as filed, and the time logs leave them alone. */
    @Column(name = "nd_filed") public Boolean ndFiled;
    public boolean isNdFiled() { return Boolean.TRUE.equals(ndFiled); }
    /** Night hours to show, e.g. "2.5"; empty when there are none. */
    public String getNdText() { return ndHours == null || ndHours.signum() == 0 ? "" : ndHours.stripTrailingZeros().toPlainString(); }
    /** "3 h", "3 h + 2 h night" or "2 h night". */
    public String getHoursText() {
        String ot = hours == null || hours.signum() == 0 ? "" : hours.stripTrailingZeros().toPlainString() + " h", nd = isNdFiled() && !getNdText().isEmpty() ? getNdText() + " h night" : "";
        return ot.isEmpty() ? nd : nd.isEmpty() ? ot : ot + " + " + nd;
    }
    /** Special project or override of the usual rules: only the General Manager (an administrator) decides. */
    @Column(name = "special") private Boolean special;
    @Column(name = "decided_by", length = 120) private String decidedBy;
    @Column(name = "decided_at") private LocalDateTime decidedAt;

    /** Where to send the answer when it was filed on the request form, besides the employee's own address. */
    @Column(name = "contact_email", length = 160) public String contactEmail;

    public boolean isPending() { return "PENDING".equals(status); }

    public boolean isFromLogs() { return source == null || "LOGS".equals(source); }
    public String getSourceLabel() {
        return isFromLogs() ? "Biometric logs" : switch (source) { case "FORM" -> "OT form"; case "SELF" -> "Filed online"; default -> "Time sheet"; };
    }
    public String getSource() { return source; }
    public void setSource(String v) { source = v; }
    public String getReason() { return reason; }
    public void setReason(String v) { reason = v; }
    public String getFiledBy() { return filedBy; }
    public void setFiledBy(String v) { filedBy = v; }
    public LocalDateTime getFiledAt() { return filedAt; }
    public void setFiledAt(LocalDateTime v) { filedAt = v; }
    public BigDecimal getNdHours() { return ndHours; }
    public void setNdHours(BigDecimal v) { ndHours = v; }
    public boolean isSpecial() { return Boolean.TRUE.equals(special); }
    public void setSpecial(Boolean v) { special = v; }

    public Long getId() { return id; }
    public Long getPeriodId() { return periodId; }
    public void setPeriodId(Long v) { periodId = v; }
    public Long getEmployeeId() { return employeeId; }
    public void setEmployeeId(Long v) { employeeId = v; }
    public LocalDate getWorkDate() { return workDate; }
    public void setWorkDate(LocalDate v) { workDate = v; }
    public BigDecimal getHours() { return hours; }
    public void setHours(BigDecimal v) { hours = v; }
    public String getTimeIn() { return timeIn; }
    public void setTimeIn(String v) { timeIn = v; }
    public String getTimeOut() { return timeOut; }
    public void setTimeOut(String v) { timeOut = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { status = v; }
    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String v) { decidedBy = v; }
    public LocalDateTime getDecidedAt() { return decidedAt; }
    public void setDecidedAt(LocalDateTime v) { decidedAt = v; }
}
