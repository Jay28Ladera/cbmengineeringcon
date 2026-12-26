package com.asmsi.admin_system.accounting;

import jakarta.persistence.*;

/**
 * The job order an employee works on: their place in that job's crew (set on the job order page) and where their pay is
 * charged when payroll is posted (direct labor), or the office when there is none. One job order per employee at a time.
 */
@Entity
@Table(name = "acc_employee_job", indexes = @Index(name = "ix_employee_job_job", columnList = "job_order_id"))
public class EmployeeJob {
    @Id @Column(name = "employee_id") public Long employeeId;
    @Column(name = "job_order_id") public Long jobOrderId;
    /** Set when someone put the employee on the crew from the job order page; empty when payroll only remembered a choice. */
    @Column(name = "assigned_at") public java.time.LocalDateTime assignedAt;
    @Column(name = "assigned_by", length = 120) public String assignedBy;
    public EmployeeJob() {}
    public EmployeeJob(Long employeeId, Long jobOrderId) { this.employeeId = employeeId; this.jobOrderId = jobOrderId; }
    public boolean isOnCrew() { return assignedAt != null && jobOrderId != null; }
}
