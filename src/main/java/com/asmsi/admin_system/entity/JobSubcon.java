package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** A subcontractor working on a job order: all of it, or a part beside CBM's own crew. The price and billings are in Accounting (SubconContract). */
@Entity
@Table(name = "job_subcon", indexes = @Index(name = "ix_job_subcon_job", columnList = "job_order_id"))
public class JobSubcon {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "job_order_id", nullable = false) public Long jobOrderId;
    @Column(name = "supplier_id", nullable = false) public Long supplierId;
    /** True when the whole project is subcontracted to them. */
    @Column(name = "whole_project", nullable = false) public boolean wholeProject;
    @Column(length = 600) public String scope;
    @Column(name = "added_by", length = 120) public String addedBy;
    @Column(name = "added_at") public LocalDateTime addedAt = LocalDateTime.now();
    public Long getId() { return id; }
}
