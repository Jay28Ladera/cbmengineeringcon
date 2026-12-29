package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** Something Sales did: a call, meeting, site visit or post, for a prospect or in general. */
@Entity
@Table(name = "sales_activity", indexes = {@Index(columnList = "lead_id"), @Index(columnList = "done_on")})
public class SalesActivity {
    public static final Map<String, String> KINDS = new LinkedHashMap<>();
    static {
        KINDS.put("CALL", "Call"); KINDS.put("MESSAGE", "Message or email"); KINDS.put("MEETING", "Meeting"); KINDS.put("VISIT", "Site or client visit");
        KINDS.put("PRESENT", "Presentation"); KINDS.put("MARKETING", "Marketing (post, ad, flyers)"); KINDS.put("OTHER", "Other");
    }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "lead_id") public Long leadId;
    @Column(name = "done_on", nullable = false) public LocalDate doneOn;
    @Column(nullable = false, length = 10) public String kind;
    @Column(nullable = false, length = 2000) public String notes;
    @Column(name = "by_id") public Long byId;
    @Column(name = "by_name", length = 160) public String byName;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    public Long getId() { return id; }
    public String getKindLabel() { return KINDS.getOrDefault(kind, kind); }
}
