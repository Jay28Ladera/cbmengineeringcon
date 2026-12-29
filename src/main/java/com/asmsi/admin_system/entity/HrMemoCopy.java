package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** One employee's copy of a memo: when they opened it, their signature that they received it, and their explanation. */
@Entity
@Table(name = "hr_memo_copy", indexes = {@Index(columnList = "memo_id"), @Index(columnList = "employee_id")})
public class HrMemoCopy {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "memo_id", nullable = false) public Long memoId;
    @Column(name = "employee_id", nullable = false) public Long employeeId;
    @Column(name = "employee_name", nullable = false, length = 160) public String employeeName;
    @Column(length = 160) public String position;
    @Column(length = 120) public String department;
    /** The random link to this copy. */
    @Column(name = "public_token", nullable = false, unique = true, length = 64) public String publicToken;
    @Column(name = "seen_at") public LocalDateTime seenAt;
    @Column(name = "signed_at") public LocalDateTime signedAt;
    @Column(columnDefinition = "bytea") public byte[] signature;
    /** How it was signed: own account, the link, someone else's screen or paper. */
    @Column(name = "signed_how", length = 200) public String signedHow;
    @Column(length = 5000) public String reply;
    @Column(name = "replied_at") public LocalDateTime repliedAt;
    /** Set when the employee would not sign: who was there. */
    @Column(name = "refused_note", length = 300) public String refusedNote;
    @Column(name = "refused_at") public LocalDateTime refusedAt;
    @Column(name = "refused_by", length = 160) public String refusedBy;

    public Long getId() { return id; }
    public boolean isSigned() { return signedAt != null; }
    public boolean isRefused() { return refusedAt != null && signedAt == null; }
    public String getSignatureUrl() { return HrMemo.png(signature); }
}
