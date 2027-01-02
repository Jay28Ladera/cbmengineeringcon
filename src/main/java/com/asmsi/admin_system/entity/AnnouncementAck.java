package com.asmsi.admin_system.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * One person pressing "Okay" on one revision of an announcement. There is no unique constraint on purpose: the
 * website and the office server each record their own, and a double met by the sync only counts once.
 */
@Entity
@Table(name = "portal_announcement_acks", indexes = @Index(name = "ix_announcement_ack_user", columnList = "user_id"))
public class AnnouncementAck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "announcement_id", nullable = false) public Long announcementId;
    @Column(nullable = false) public int revision = 1;
    @Column(name = "user_id", nullable = false) public Long userId;
    @Column(name = "full_name", length = 150) public String fullName;
    @Column(name = "acked_at", nullable = false) public LocalDateTime ackedAt;

    protected AnnouncementAck() {}

    public AnnouncementAck(Long announcementId, int revision, Long userId, String fullName) {
        this.announcementId = announcementId; this.revision = revision; this.userId = userId; this.fullName = fullName;
        this.ackedAt = LocalDateTime.now();
    }
}
