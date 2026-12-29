package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** A possible client that Sales is working on, before (and after) it becomes an inquiry. */
@Entity
@Table(name = "sales_lead", indexes = {@Index(columnList = "inquiry_id"), @Index(columnList = "owner_id")})
public class SalesLead {
    public static final Map<String, String> STAGES = new LinkedHashMap<>();
    static {
        STAGES.put("NEW", "New"); STAGES.put("CONTACTED", "Contacted"); STAGES.put("MEETING", "Meeting or visit"); STAGES.put("PROPOSAL", "Quoting");
        STAGES.put("WON", "Won"); STAGES.put("LOST", "Lost");
    }
    public static final java.util.List<String> SOURCES = java.util.List.of("Referral", "Existing client", "Facebook / social media", "Website", "Cold call or visit", "Event or expo", "Bidding", "Walk-in", "Other");

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    /** Company or person. */
    @Column(nullable = false, length = 160) public String name;
    @Column(name = "contact_person", length = 160) public String contactPerson;
    @Column(length = 60) public String phone;
    @Column(length = 160) public String email;
    @Column(length = 200) public String location;
    @Column(length = 40) public String source;
    /** What they need. */
    @Column(length = 600) public String need;
    @Column(name = "est_value", precision = 16, scale = 2) public BigDecimal value;
    @Column(nullable = false, length = 12) public String stage = "NEW";
    @Column(name = "owner_id") public Long ownerId;
    @Column(name = "owner_name", length = 160) public String ownerName;
    @Column(name = "follow_up_on") public LocalDate followUpOn;
    @Column(name = "inquiry_id") public Long inquiryId;
    @Column(name = "created_on", nullable = false) public LocalDate createdOn = LocalDate.now();
    /** The day it was won or lost. */
    @Column(name = "closed_on") public LocalDate closedOn;
    @Column(name = "lost_reason", length = 300) public String lostReason;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();

    public Long getId() { return id; }
    public boolean isOpen() { return !"WON".equals(stage) && !"LOST".equals(stage); }
    public boolean isDue() { return isOpen() && followUpOn != null && !followUpOn.isAfter(LocalDate.now()); }
    public String getStageLabel() { return STAGES.getOrDefault(stage, stage); }
    public BigDecimal amount() { return value == null ? BigDecimal.ZERO : value; }
}
