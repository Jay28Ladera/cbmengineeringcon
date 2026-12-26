package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** A file kept with a record (job order, employee, quotation, billing…). Its bytes are in {@link AttachmentData}. */
@Entity
@Table(name = "sys_attachment", indexes = @Index(columnList = "owner_type, owner_id"))
public class Attachment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    /** AttachmentService.Owner name. */
    @Column(name = "owner_type", nullable = false, length = 20) public String ownerType;
    @Column(name = "owner_id", nullable = false) public Long ownerId;
    /** What the document is: JHA / safety, Permit, Report to client… */
    @Column(length = 60) public String category;
    @Column(name = "file_name", nullable = false, length = 200) public String fileName;
    @Column(name = "content_type", nullable = false, length = 100) public String contentType;
    @Column(nullable = false) public long size;
    @Column(length = 300) public String note;
    @Column(name = "uploaded_by", length = 160) public String uploadedBy;
    @Column(name = "uploaded_by_id") public Long uploadedById;
    @Column(name = "uploaded_at") public LocalDateTime uploadedAt;
    /** Pictures kept on Cloudinary: the picture's address there and its id (the bytes are then not in the database). */
    @Column(name = "cloud_url", length = 400) public String cloudUrl;
    @Column(name = "cloud_id", length = 200) public String cloudId;

    public Long getId() { return id; }
    public boolean isInCloud() { return cloudUrl != null && !cloudUrl.isBlank(); }
    /** A picture the browser can show (and that has a preview). */
    public boolean isImage() { return "image/jpeg".equals(contentType) || "image/png".equals(contentType) || "image/webp".equals(contentType) || "image/gif".equals(contentType); }
    public String getSizeText() { return size >= 1_048_576 ? String.format("%.1f MB", size / 1_048_576.0) : Math.max(1, size / 1024) + " KB"; }
    public String getIcon() {
        if (contentType == null) return "bi-file-earmark";
        if (contentType.startsWith("image/")) return "bi-file-earmark-image";
        if (contentType.equals("application/pdf")) return "bi-file-earmark-pdf";
        if (contentType.contains("sheet") || contentType.contains("excel")) return "bi-file-earmark-spreadsheet";
        if (contentType.contains("word")) return "bi-file-earmark-word";
        return "bi-file-earmark";
    }
}
