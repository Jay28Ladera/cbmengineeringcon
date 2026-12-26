package com.asmsi.admin_system.entity;

import jakarta.persistence.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** What was done on site for a job order on one day. Its photos are attachments of kind SITE_REPORT. */
@Entity
@Table(name = "job_site_report", indexes = {@Index(columnList = "job_order_id, report_date"), @Index(columnList = "report_date")})
public class SiteReport {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "job_order_id", nullable = false) public Long jobOrderId;
    @Column(name = "report_date", nullable = false) public LocalDate reportDate;
    @Column(name = "work_done", nullable = false, length = 2000) public String workDone;
    /** How far along the whole job is, 0 to 100, as the reporter sees it. */
    @Column(name = "progress_pct") public Integer progressPct;
    @Column(name = "manpower") public Integer manpower;
    @Column(length = 1000) public String issues;
    @Column(name = "next_plan", length = 1000) public String nextPlan;
    @Column(name = "created_by", length = 160) public String createdBy;
    @Column(name = "created_by_id") public Long createdById;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();

    public Long getId() { return id; }
    public boolean hasIssues() { return issues != null && !issues.isBlank(); }
}
