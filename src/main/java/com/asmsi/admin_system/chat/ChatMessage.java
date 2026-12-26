package com.asmsi.admin_system.chat;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * One chat message: to one person (toUserId) or to a group (groupId). It may carry one picture or file.
 * Pictures are kept on Cloudinary (fileUrl); other files, and pictures when Cloudinary is not set up, in {@link ChatFile}.
 */
@Entity
@Table(name = "chat_message", indexes = {
        @Index(name = "ix_chat_to", columnList = "to_user_id, sender_id, id"),
        @Index(name = "ix_chat_from", columnList = "sender_id, to_user_id, id"),
        @Index(name = "ix_chat_group", columnList = "group_id, id")})
public class ChatMessage {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "sender_id", nullable = false) public Long senderId;
    @Column(name = "to_user_id") public Long toUserId;
    @Column(name = "group_id") public Long groupId;
    @Column(columnDefinition = "text") public String content;
    @Column(name = "sent_at", nullable = false) public LocalDateTime sentAt = LocalDateTime.now();
    /** When the other person read it (one-to-one chats only). */
    @Column(name = "seen_at") public LocalDateTime seenAt;
    /** A line such as "Ana added Ben" in a group, shown in the middle. */
    @Column(nullable = false) public boolean note;

    @Column(name = "file_name", length = 200) public String fileName;
    @Column(name = "file_type", length = 120) public String fileType;
    @Column(name = "file_size") public Long fileSize;
    @Column(name = "file_url", length = 400) public String fileUrl;
    @Column(name = "file_cloud_id", length = 200) public String fileCloudId;

    public boolean hasFile() { return fileName != null; }
    public boolean isImage() { return fileType != null && fileType.startsWith("image/"); }
}
