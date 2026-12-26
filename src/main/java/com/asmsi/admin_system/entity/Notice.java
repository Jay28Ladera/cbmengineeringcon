package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** One line in a person's notification bell: something that happened that they should know about. */
@Entity
@Table(name = "sys_notice", indexes = @Index(columnList = "user_id, created_at"))
public class Notice {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "user_id", nullable = false) public Long userId;
    /** INQUIRY, APPROVAL, DECISION, ACCOUNT or INFO: picks the icon. */
    @Column(nullable = false, length = 12) public String kind = "INFO";
    @Column(nullable = false, length = 200) public String title;
    @Column(length = 300) public String body;
    /** Page inside the portal, e.g. /Quotations/12. */
    @Column(length = 300) public String link;
    @Column(name = "created_at", nullable = false) public LocalDateTime createdAt = LocalDateTime.now();
    @Column(name = "read_at") public LocalDateTime readAt;

    public Long getId() { return id; }
    public boolean isUnread() { return readAt == null; }
    /** Where opening it goes: its page, or the notifications page. */
    public String getTarget() { return link != null && link.startsWith("/") && !link.startsWith("//") ? link : "/Notifications"; }
    public String getIcon() {
        return switch (kind) {
            case "INQUIRY" -> "bi-inboxes";
            case "APPROVAL" -> "bi-check2-square";
            case "DECISION" -> "bi-patch-check";
            case "ACCOUNT" -> "bi-person-plus";
            default -> "bi-bell";
        };
    }
    /** "just now", "5 min ago", "3 h ago", "2 days ago", or the date. */
    public String getAgo() {
        long m = java.time.Duration.between(createdAt, LocalDateTime.now()).toMinutes();
        if (m < 1) return "just now";
        if (m < 60) return m + " min ago";
        if (m < 24 * 60) return (m / 60) + " h ago";
        long d = m / (24 * 60);
        if (d < 7) return d == 1 ? "yesterday" : d + " days ago";
        return createdAt.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy"));
    }
}
