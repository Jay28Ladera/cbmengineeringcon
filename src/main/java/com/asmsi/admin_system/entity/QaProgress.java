package com.asmsi.admin_system.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * What QA recorded for a job order on one day: one line of the daily monitoring sheet. A percentage left empty means that
 * trade is not part of the job. The newest line on or before a day is what the sheet of that day shows.
 */
@Entity
@Table(name = "qa_progress", indexes = {@Index(columnList = "job_order_id, as_of")})
public class QaProgress {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "job_order_id", nullable = false) public Long jobOrderId;
    @Column(name = "as_of", nullable = false) public LocalDate asOf;
    @Column(precision = 5, scale = 2) public BigDecimal mechanical;
    @Column(precision = 5, scale = 2) public BigDecimal civil;
    @Column(precision = 5, scale = 2) public BigDecimal ducts;
    /** The whole job, 0 to 100. */
    @Column(name = "overall_pct", precision = 5, scale = 2) public BigDecimal overall;
    /** How much of the work was submitted to the client for billing. */
    @Column(name = "submitted_pct", precision = 5, scale = 2) public BigDecimal submitted;
    @Column(name = "started_on") public LocalDate startedOn;
    @Column(name = "turnover_on") public LocalDate turnoverOn;
    @Column(length = 500) public String remarks;
    /** The progress on the line of the day before this one, to show the movement. */
    @Column(name = "prev_pct", precision = 5, scale = 2) public BigDecimal prevPct;
    @Column(name = "prev_on") public LocalDate prevOn;
    /** The day the job reached 100%. */
    @Column(name = "reached_on") public LocalDate reachedOn;
    @Column(name = "updated_by", length = 160) public String updatedBy;
    @Column(name = "updated_at") public LocalDateTime updatedAt = LocalDateTime.now();
    public Long getId() { return id; }
}
