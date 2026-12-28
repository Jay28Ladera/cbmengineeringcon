package com.asmsi.admin_system.entity;

import jakarta.persistence.*;

/** An employee included in an appraisal, and which weights of the raters apply to them. */
@Entity @Table(name = "hr_appraisal_member", indexes = @Index(columnList = "appraisal_id"))
public class AppraisalMember {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "appraisal_id", nullable = false) public Long appraisalId;
    @Column(name = "employee_id", nullable = false) public Long employeeId;
    @Column(nullable = false) public boolean office;
    public Long getId() { return id; }
}
