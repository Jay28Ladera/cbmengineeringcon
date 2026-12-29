package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** What a sales person writes on their report of a week, month or year. The figures are counted from the records. */
@Entity
@Table(name = "sales_report", uniqueConstraints = @UniqueConstraint(columnNames = {"period", "starts_on", "by_id"}))
public class SalesReport {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    /** week, month or year */
    @Column(nullable = false, length = 6) public String period;
    @Column(name = "starts_on", nullable = false) public LocalDate startsOn;
    @Column(name = "by_id", nullable = false) public Long byId;
    @Column(name = "by_name", length = 160) public String byName;
    @Column(length = 3000) public String highlights;
    @Column(length = 3000) public String problems;
    @Column(length = 3000) public String plans;
    @Column(name = "submitted_at") public LocalDateTime submittedAt;
    public Long getId() { return id; }
}
