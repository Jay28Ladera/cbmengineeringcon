package com.asmsi.admin_system.chat;

import jakarta.persistence.*;

/** The bytes of a file sent in chat, apart so that loading messages never loads them. */
@Entity
@Table(name = "chat_file")
public class ChatFile {
    @Id @Column(name = "message_id") public Long messageId;
    @Column(nullable = false, columnDefinition = "bytea") public byte[] data;
    /** A small JPEG preview of a picture, or null. */
    @Column(columnDefinition = "bytea") public byte[] thumb;

    public ChatFile() {}
    public ChatFile(Long messageId, byte[] data, byte[] thumb) { this.messageId = messageId; this.data = data; this.thumb = thumb; }
}
