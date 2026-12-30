package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** An employment contract or a subcontract agreement: written from a template, signed on the portal or on paper. */
@Entity
@Table(name = "hr_contract", indexes = {@Index(columnList = "employee_id"), @Index(columnList = "supplier_id")})
public class HrContract {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    /** EMPLOYEE or SUBCON */
    @Column(nullable = false, length = 10) public String party;
    @Column(name = "employee_id") public Long employeeId;
    @Column(name = "supplier_id") public Long supplierId;
    @Column(name = "job_order_id") public Long jobOrderId;
    @Column(name = "party_name", nullable = false, length = 160) public String partyName;
    @Column(name = "party_email", length = 160) public String partyEmail;
    @Column(nullable = false, length = 200) public String title;
    @Column(nullable = false, columnDefinition = "text") public String body;
    @Column(name = "start_date") public LocalDate startDate;
    @Column(name = "end_date") public LocalDate endDate;
    /** DRAFT, SENT (CBM signed, waiting for the other side), SIGNED or CANCELLED */
    @Column(nullable = false, length = 10) public String status = "DRAFT";
    @Column(name = "public_token", unique = true, length = 64) public String publicToken;
    @Column(name = "prepared_by", length = 160) public String preparedBy;
    @Column(name = "prepared_by_id") public Long preparedById;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    @Column(name = "cbm_signer", length = 160) public String cbmSigner;
    @Column(name = "cbm_signer_title", length = 160) public String cbmSignerTitle;
    @Column(name = "cbm_sig", columnDefinition = "bytea") public byte[] cbmSig;
    @Column(name = "cbm_signed_at") public LocalDateTime cbmSignedAt;
    @Column(name = "seen_at") public LocalDateTime seenAt;
    @Column(name = "party_signer", length = 160) public String partySigner;
    @Column(name = "party_sig", columnDefinition = "bytea") public byte[] partySig;
    @Column(name = "signed_at") public LocalDateTime signedAt;
    @Column(name = "signed_how", length = 200) public String signedHow;
    @Column(name = "signed_ip", length = 64) public String signedIp;
    @Column(name = "cancelled_by", length = 160) public String cancelledBy;
    @Column(name = "cancel_reason", length = 300) public String cancelReason;

    public Long getId() { return id; }
    public boolean isDraft() { return "DRAFT".equals(status); }
    public boolean isSent() { return "SENT".equals(status); }
    public boolean isSigned() { return "SIGNED".equals(status); }
    public boolean isSubcontract() { return "SUBCON".equals(party); }
    public String getStatusLabel() { return switch (status) { case "DRAFT" -> "Draft"; case "SENT" -> "Waiting for signature"; case "SIGNED" -> "Signed"; default -> "Cancelled"; }; }
    /** Signed and ending within 30 days. */
    public boolean isEnding() { LocalDate t = LocalDate.now(); return isSigned() && endDate != null && !endDate.isBefore(t) && !endDate.isAfter(t.plusDays(30)); }
    public boolean isEnded() { return isSigned() && endDate != null && endDate.isBefore(LocalDate.now()); }
    public String getCbmSigUrl() { return HrMemo.png(cbmSig); }
    public String getPartySigUrl() { return HrMemo.png(partySig); }

    public record Line(boolean heading, String text) {}
    /** The text for printing: a short line such as "3. Pay" is a heading. */
    public List<Line> getLines() { return lines(body); }
    /** The same text for HR, who may not see the rate. */
    public List<Line> getLinesWithoutRates() { return lines(com.asmsi.admin_system.service.ContractTexts.hideRates(body)); }
    private static List<Line> lines(String body) {
        List<Line> out = new ArrayList<>();
        for (String l : body.split("\\R")) if (!l.isBlank()) out.add(new Line(l.trim().matches("\\d{1,2}\\.\\s\\S.{0,70}") && !l.trim().endsWith("."), l.trim()));
        return out;
    }
}
