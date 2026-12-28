package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** One round of performance appraisals, e.g. "June 2026": several raters score every employee, each with their own weight. */
@Entity @Table(name = "hr_appraisal")
public class Appraisal {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, length = 80) public String title;
    @Column(name = "appraised_on", nullable = false) public LocalDate appraisedOn;
    /** ANNUAL · REGULARIZATION · TRANSFER · PROMOTION */
    @Column(length = 20) public String purpose = "ANNUAL";
    /** The criteria and weights of this round, one per line: "Teamwork = 10". */
    @Column(nullable = false, length = 2000) public String criteria;
    /** OPEN while the raters score, DONE when the grades are on the employees' records. */
    @Column(nullable = false, length = 10) public String status = "OPEN";
    /** What the last uploaded file could not place, for HR to fix. */
    @Column(name = "import_note", length = 4000) public String importNote;
    @Column(name = "created_by", length = 160) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    @Column(name = "finished_by", length = 160) public String finishedBy;
    @Column(name = "finished_at") public LocalDateTime finishedAt;
    public Long getId() { return id; }
    public boolean isOpen() { return "OPEN".equals(status); }
}
