package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** A memorandum, notice to explain or written warning from HR. Each employee it goes to has an HrMemoCopy. */
@Entity
@Table(name = "hr_memo")
public class HrMemo {
    public static final Map<String, String> KINDS = new LinkedHashMap<>();
    static {
        KINDS.put("MEMO", "Memorandum");
        KINDS.put("EXPLAIN", "Notice to explain");
        KINDS.put("WARNING_1", "First written warning");
        KINDS.put("WARNING_2", "Second written warning");
        KINDS.put("WARNING_3", "Final written warning");
    }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(nullable = false, length = 12) public String kind = "MEMO";
    @Column(nullable = false, length = 200) public String subject;
    @Column(nullable = false, length = 10000) public String body;
    /** When the offense happened. Only for notices and warnings. */
    @Column(name = "incident_date") public LocalDate incidentDate;
    /** Written explanation is expected until this day. */
    @Column(name = "reply_by") public LocalDate replyBy;
    /** "All employees", a department, or null when the people were picked. */
    @Column(length = 160) public String audience;
    /** DRAFT, ISSUED or CANCELLED */
    @Column(nullable = false, length = 10) public String status = "DRAFT";
    @Column(name = "prepared_by", length = 160) public String preparedBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    @Column(name = "issued_by", length = 160) public String issuedBy;
    @Column(name = "issued_title", length = 160) public String issuedTitle;
    @Column(name = "issued_at") public LocalDateTime issuedAt;
    @Column(name = "issuer_sig", columnDefinition = "bytea") public byte[] issuerSig;
    @Column(name = "cancelled_by", length = 160) public String cancelledBy;
    @Column(name = "cancel_reason", length = 300) public String cancelReason;

    public Long getId() { return id; }
    public String getKindLabel() { return KINDS.getOrDefault(kind, kind); }
    public boolean isGeneral() { return "MEMO".equals(kind); }
    public boolean isDraft() { return "DRAFT".equals(status); }
    public boolean isIssued() { return "ISSUED".equals(status); }
    public String getIssuerSigUrl() { return png(issuerSig); }
    static String png(byte[] b) { return b == null ? null : "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(b); }
}
