package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;

/** Paid leave days an employee is entitled to for one kind of leave in one year. */
@Entity
@Table(name = "hr_leave_credit", uniqueConstraints = @UniqueConstraint(columnNames = {"employee_id", "leave_year", "kind"}))
public class LeaveCredit {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "employee_id", nullable = false) private Long employeeId;
    @Column(name = "leave_year", nullable = false) private Integer year;
    @Column(nullable = false, length = 20) private String kind;
    @Column(precision = 6, scale = 2) private BigDecimal days = BigDecimal.ZERO;

    public Long getId() { return id; }
    public Long getEmployeeId() { return employeeId; }
    public void setEmployeeId(Long v) { employeeId = v; }
    public Integer getYear() { return year; }
    public void setYear(Integer v) { year = v; }
    public String getKind() { return kind; }
    public void setKind(String v) { kind = v; }
    public BigDecimal getDays() { return days; }
    public void setDays(BigDecimal v) { days = v; }
}
