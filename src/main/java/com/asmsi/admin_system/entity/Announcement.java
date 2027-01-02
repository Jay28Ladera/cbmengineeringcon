package com.asmsi.admin_system.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * A pop-up announcement shown after signing in (e.g. from the Admin Office).
 * People close it only with "Okay", which is recorded in {@link AnnouncementAck}.
 */
@Entity
@Table(name = "portal_announcements")
public class Announcement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    /** Who it is from, e.g. "Admin Office". */
    @Column(name = "from_office", length = 150)
    private String fromOffice;

    /** Formatted text, already cleaned to an allow-list on save. */
    @Column(name = "body_html", columnDefinition = "TEXT")
    private String bodyHtml;

    /** The poster's own HTML and CSS, shown in a sandboxed frame in place of the formatted text, or null. */
    @Column(name = "code_html", columnDefinition = "TEXT")
    private String codeHtml;

    /** The attached picture (sys_attachment), or null. */
    @Column(name = "picture_id")
    private Long pictureId;

    /** Department keys that see it, one per line. Empty = everyone signed in. */
    @Column(name = "audience", columnDefinition = "TEXT")
    private String audience;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "starts_at")
    private LocalDateTime startsAt;

    @Column(name = "ends_at")
    private LocalDateTime endsAt;

    /** Raised when the poster asks everyone to press Okay again after an edit. */
    @Column(nullable = false)
    private int revision = 1;

    @Column(name = "created_by", length = 150)
    private String createdBy;

    @Column(name = "created_by_name", length = 150)
    private String createdByName;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_by", length = 150)
    private String updatedBy;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    /** ACTIVE, SCHEDULED, ENDED or HIDDEN. */
    public String state(LocalDateTime now) {
        if (!active) return "HIDDEN";
        if (startsAt != null && now.isBefore(startsAt)) return "SCHEDULED";
        if (endsAt != null && !now.isBefore(endsAt)) return "ENDED";
        return "ACTIVE";
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getFromOffice() { return fromOffice; }
    public void setFromOffice(String fromOffice) { this.fromOffice = fromOffice; }
    public String getBodyHtml() { return bodyHtml; }
    public void setBodyHtml(String bodyHtml) { this.bodyHtml = bodyHtml; }
    public String getCodeHtml() { return codeHtml; }
    public void setCodeHtml(String codeHtml) { this.codeHtml = codeHtml; }
    public Long getPictureId() { return pictureId; }
    public void setPictureId(Long pictureId) { this.pictureId = pictureId; }
    public String getAudience() { return audience; }
    public void setAudience(String audience) { this.audience = audience; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public LocalDateTime getStartsAt() { return startsAt; }
    public void setStartsAt(LocalDateTime startsAt) { this.startsAt = startsAt; }
    public LocalDateTime getEndsAt() { return endsAt; }
    public void setEndsAt(LocalDateTime endsAt) { this.endsAt = endsAt; }
    public int getRevision() { return revision; }
    public void setRevision(int revision) { this.revision = revision; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public String getCreatedByName() { return createdByName; }
    public void setCreatedByName(String createdByName) { this.createdByName = createdByName; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
