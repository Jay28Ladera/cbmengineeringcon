package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** Office staff looking after a job order. Unlike site crew they can have many at once, and their pay stays an admin expense. */
@Entity
@Table(name = "job_office_staff", uniqueConstraints = @UniqueConstraint(columnNames = {"job_order_id", "employee_id"}))
public class JobStaff {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "job_order_id", nullable = false) public Long jobOrderId;
    @Column(name = "employee_id", nullable = false) public Long employeeId;
    @Column(name = "assigned_by", length = 120) public String assignedBy;
    @Column(name = "assigned_at") public LocalDateTime assignedAt = LocalDateTime.now();
    public Long getId() { return id; }
}
