package com.asmsi.admin_system.website;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** A job posted on the public website's "Be part of our team" section. HR and administrators keep it. */
@Entity
@Table(name = "web_job_opening")
public class JobOpening {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, length = 120) public String title;
    /** The line under the title, e.g. "Air-conditioning services". */
    @Column(length = 120) public String team;
    @Column(nullable = false) public int openings = 1;
    @Column(length = 120) public String location;
    /** Full-time, Part-time, Contract or Project-based. */
    @Column(name = "employment_type", length = 40) public String employmentType;
    /** Duties and qualifications, shown with its line breaks. */
    @Column(length = 3000) public String details;
    /** Shown on the website only while true and not past closesOn. */
    @Column(nullable = false) public boolean active = true;
    @Column(name = "closes_on") public LocalDate closesOn;
    @Column(name = "sort_order", nullable = false) public int sortOrder;
    @Column(name = "updated_at") public LocalDateTime updatedAt;
    @Column(name = "updated_by", length = 120) public String updatedBy;

    public boolean isClosed() { return closesOn != null && closesOn.isBefore(LocalDate.now()); }
    public boolean isShown() { return active && !isClosed(); }
    public String getOpeningsText() { return openings + (openings == 1 ? " opening" : " openings"); }
}
