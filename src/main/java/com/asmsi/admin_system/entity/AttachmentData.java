package com.asmsi.admin_system.entity;

import jakarta.persistence.*;

/** The bytes of an {@link Attachment}, apart so that listing files never loads them. */
@Entity
@Table(name = "sys_attachment_data")
public class AttachmentData {
    @Id @Column(name = "attachment_id") public Long attachmentId;
    @Column(nullable = false, columnDefinition = "bytea") public byte[] data;

    public AttachmentData() {}
    public AttachmentData(Long attachmentId, byte[] data) { this.attachmentId = attachmentId; this.data = data; }
}
