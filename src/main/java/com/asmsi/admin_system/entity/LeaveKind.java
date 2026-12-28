package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;

/** A type of leave, editable on the Leave page. The starting list is added when the table is empty. */
@Entity
@Table(name = "hr_leave_kind")
public class LeaveKind {
    /** Kept on the leave records, so it never changes. */
    @Id @Column(length = 20) public String code;
    @Column(nullable = false, length = 80) public String label;
    @Column(nullable = false) public boolean paid = true;
    /** Draws from yearly credits; the other kinds have no limit. */
    @Column(name = "uses_credits", nullable = false) public boolean usesCredits;
    /** Days a year given by "Give to everyone". */
    @Column(name = "days_per_year", precision = 6, scale = 2) public BigDecimal daysPerYear;
    /** File at least this many days before the first day. 0 or empty = no notice needed. */
    @Column(name = "notice_days") public Integer noticeDays;
    /** Approved only once a certificate is attached (sick leave, on return to duty). */
    @Column(name = "needs_certificate") public Boolean needsCertificate;
    @Column(nullable = false) public boolean active = true;
    @Column(name = "sort_order", nullable = false) public int sortOrder;

    public int getNotice() { return noticeDays == null ? 0 : Math.max(0, noticeDays); }
    public boolean isCertificateNeeded() { return Boolean.TRUE.equals(needsCertificate); }
}
