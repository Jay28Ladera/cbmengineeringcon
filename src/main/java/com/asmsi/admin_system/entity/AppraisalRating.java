package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** One rater's scores for one employee. */
@Entity @Table(name = "hr_appraisal_rating", indexes = @Index(columnList = "appraisal_id"))
public class AppraisalRating {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "appraisal_id", nullable = false) public Long appraisalId;
    @Column(name = "rater_id", nullable = false) public Long raterId;
    @Column(name = "employee_id", nullable = false) public Long employeeId;
    /** Scores of 1 to 10 in the order of the appraisal's criteria, separated by commas. */
    @Column(nullable = false, length = 400) public String scores;
    /** Weighted by the criteria, out of 10. */
    @Column(nullable = false, precision = 5, scale = 2) public BigDecimal total;
    @Column(length = 1500) public String remarks;
    @Column(name = "rated_by", length = 160) public String ratedBy;
    @Column(name = "updated_at") public LocalDateTime updatedAt;
    public Long getId() { return id; }
}
