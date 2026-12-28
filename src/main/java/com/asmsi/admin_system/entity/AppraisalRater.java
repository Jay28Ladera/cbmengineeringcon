package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;

/** Someone who scores the employees in an appraisal. Their weight differs for the site team and the office team. */
@Entity @Table(name = "hr_appraisal_rater", indexes = @Index(columnList = "appraisal_id"))
public class AppraisalRater {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "appraisal_id", nullable = false) public Long appraisalId;
    @Column(nullable = false, length = 80) public String label;
    /** The account that scores as this rater. Empty = HR types the scores. */
    @Column(name = "user_id") public Long userId;
    /** Percent of the overall score. */
    @Column(name = "weight_site", nullable = false, precision = 5, scale = 2) public BigDecimal weightSite = BigDecimal.ZERO;
    @Column(name = "weight_office", nullable = false, precision = 5, scale = 2) public BigDecimal weightOffice = BigDecimal.ZERO;
    public Long getId() { return id; }
    public BigDecimal weight(boolean office) { return office ? weightOffice : weightSite; }
}
