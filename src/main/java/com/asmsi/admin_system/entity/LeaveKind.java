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
    @Column(nullable = false) public boolean active = true;
    @Column(name = "sort_order", nullable = false) public int sortOrder;
}
