package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** A problem someone reported, on a job order or in general. Its photos are attachments of kind ISSUE. */
@Entity
@Table(name = "job_issue", indexes = @Index(columnList = "job_order_id"))
public class JobIssue {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "job_order_id") public Long jobOrderId;
    @Column(nullable = false, length = 200) public String title;
    @Column(nullable = false, length = 3000) public String details;
    /** SAFETY, MATERIAL, MANPOWER, CLIENT, QUALITY, PORTAL or OTHER */
    @Column(nullable = false, length = 12) public String category = "OTHER";
    @Column(nullable = false) public boolean urgent;
    /** OPEN or RESOLVED */
    @Column(nullable = false, length = 10) public String status = "OPEN";
    @Column(name = "reported_by", length = 160) public String reportedBy;
    @Column(name = "reported_by_id") public Long reportedById;
    @Column(name = "reported_at") public LocalDateTime reportedAt = LocalDateTime.now();
    @Column(name = "resolved_by", length = 160) public String resolvedBy;
    @Column(name = "resolved_at") public LocalDateTime resolvedAt;
    @Column(length = 2000) public String resolution;
    public Long getId() { return id; }
    public boolean isOpen() { return "OPEN".equals(status); }
    public String getCategoryLabel() {
        return switch (category) { case "SAFETY" -> "Safety"; case "MATERIAL" -> "Materials"; case "MANPOWER" -> "Manpower"; case "CLIENT" -> "Client";
            case "QUALITY" -> "Quality of work"; case "PORTAL" -> "Portal / system"; default -> "Other"; };
    }
}
