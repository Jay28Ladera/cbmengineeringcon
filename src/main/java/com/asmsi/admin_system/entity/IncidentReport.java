package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** The incident report form of Safety: an accident or near miss, its cause and what is done about it. Photos are attachments of kind INCIDENT. */
@Entity
@Table(name = "job_incident", indexes = @Index(columnList = "job_order_id"))
public class IncidentReport {
    public static final Map<String, String> KINDS = new LinkedHashMap<>(), SEVERITIES = new LinkedHashMap<>();
    static {
        KINDS.put("INJURY", "Injury or illness"); KINDS.put("NEAR_MISS", "Near miss"); KINDS.put("PROPERTY", "Property or equipment damage");
        KINDS.put("VEHICLE", "Vehicle accident"); KINDS.put("FIRE", "Fire or explosion"); KINDS.put("ENVIRONMENT", "Spill or environment"); KINDS.put("OTHER", "Other");
        SEVERITIES.put("NONE", "No injury"); SEVERITIES.put("FIRST_AID", "First aid only"); SEVERITIES.put("MEDICAL", "Medical treatment");
        SEVERITIES.put("LOST_TIME", "Lost time (could not work)"); SEVERITIES.put("FATAL", "Death");
    }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(name = "job_order_id") public Long jobOrderId;
    @Column(nullable = false, length = 200) public String place;
    @Column(name = "happened_at", nullable = false) public LocalDateTime happenedAt;
    @Column(nullable = false, length = 12) public String kind;
    @Column(nullable = false, length = 12) public String severity = "NONE";
    /** Who was hurt or involved and how, one per line. */
    @Column(length = 3000) public String people;
    @Column(name = "days_lost") public Integer daysLost;
    @Column(nullable = false, length = 5000) public String description;
    @Column(name = "action_taken", length = 3000) public String actionTaken;
    @Column(length = 3000) public String cause;
    @Column(length = 3000) public String prevention;
    @Column(name = "responsible", length = 160) public String responsible;
    @Column(name = "due_on") public LocalDate dueOn;
    @Column(length = 1000) public String witnesses;
    /** OPEN or CLOSED */
    @Column(nullable = false, length = 10) public String status = "OPEN";
    @Column(name = "reported_by", length = 160) public String reportedBy;
    @Column(name = "reported_by_id") public Long reportedById;
    @Column(name = "reported_at") public LocalDateTime reportedAt = LocalDateTime.now();
    @Column(name = "reporter_sig", columnDefinition = "bytea") public byte[] reporterSig;
    @Column(name = "closed_by", length = 160) public String closedBy;
    @Column(name = "closed_at") public LocalDateTime closedAt;
    @Column(name = "closing_note", length = 2000) public String closingNote;

    public Long getId() { return id; }
    public boolean isOpen() { return "OPEN".equals(status); }
    public boolean isSerious() { return "LOST_TIME".equals(severity) || "FATAL".equals(severity); }
    public boolean isLate() { return isOpen() && dueOn != null && dueOn.isBefore(LocalDate.now()); }
    public String getKindLabel() { return KINDS.getOrDefault(kind, kind); }
    public String getSeverityLabel() { return SEVERITIES.getOrDefault(severity, severity); }
    public String getReporterSigUrl() { return HrMemo.png(reporterSig); }
}
