package com.asmsi.admin_system.website;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** Someone who applied for a job on the website. Résumé, cover letter and picture are its files (Owner.APPLICANT). */
@Entity @Table(name = "web_job_application")
public class JobApplication {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "full_name", nullable = false, length = 160) public String fullName;
    @Column(nullable = false, length = 300) public String address;
    @Column(nullable = false, length = 40) public String phone;
    @Column(length = 160) public String email;
    @Column(name = "job_id") public Long jobId;
    /** The position as it was when they applied. */
    @Column(nullable = false, length = 160) public String position;
    @Column(length = 1500) public String message;
    /** NEW, REVIEW, INTERVIEW, HIRED or DECLINED. */
    @Column(nullable = false, length = 12) public String status = "NEW";
    @Column(length = 1500) public String notes;
    @Column(name = "applied_at", nullable = false) public LocalDateTime appliedAt = LocalDateTime.now();
    @Column(name = "updated_by", length = 120) public String updatedBy;
    @Column(name = "updated_at") public LocalDateTime updatedAt;
    public Long getId() { return id; }
}
