package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * A toolbox meeting or a safety inspection on a job order. What an inspection finds unsafe is also a problem report
 * (JobIssue, SAFETY), where it is followed until fixed. Photos are attachments of kind SAFETY.
 */
@Entity
@Table(name = "job_safety_record", indexes = @Index(columnList = "job_order_id"))
public class SafetyRecord {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    /** 0 = a general meeting, not for one job order. */
    @Column(name = "job_order_id", nullable = false) public Long jobOrderId;
    public static final Long GENERAL = 0L;
    /** TOOLBOX or INSPECTION */
    @Column(nullable = false, length = 12) public String kind;
    @Column(name = "held_on", nullable = false) public LocalDate heldOn;
    @Column(length = 200) public String topic;
    @Column(length = 2000) public String notes;
    /** Names, one per line. */
    @Column(length = 8000) public String attendees;
    /** An inspection's answers, one per line: result, item, what to fix; separated by tabs. */
    @Column(length = 20000) public String results;
    @Column(name = "unsafe_count") public Integer unsafeCount;
    @Column(name = "recorded_by", length = 160) public String recordedBy;
    @Column(name = "recorded_by_id") public Long recordedById;
    @Column(name = "recorded_at") public LocalDateTime recordedAt = LocalDateTime.now();

    /** result: OK, BAD or NA */
    public record Answer(String result, String item, String fix) {
        public String label() { return switch (result) { case "OK" -> "OK"; case "BAD" -> "Not OK"; default -> "Not applicable"; }; }
    }

    public Long getId() { return id; }
    public boolean isGeneral() { return GENERAL.equals(jobOrderId); }
    public boolean isInspection() { return "INSPECTION".equals(kind); }
    public String getKindLabel() { return isInspection() ? "Safety inspection" : "Toolbox meeting"; }
    public int getUnsafe() { return unsafeCount == null ? 0 : unsafeCount; }
    public List<String> getPeople() { return attendees == null || attendees.isBlank() ? List.of() : attendees.lines().toList(); }
    public List<Answer> getAnswers() {
        List<Answer> out = new ArrayList<>();
        if (results != null) results.lines().forEach(l -> { String[] p = l.split("\t", -1); if (p.length > 1) out.add(new Answer(p[0], p[1], p.length > 2 ? p[2] : "")); });
        return out;
    }
}
