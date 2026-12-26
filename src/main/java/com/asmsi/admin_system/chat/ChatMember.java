package com.asmsi.admin_system.chat;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** A person in a group chat, and the last message they have read there. */
@Entity
@Table(name = "chat_member", uniqueConstraints = @UniqueConstraint(columnNames = {"group_id", "user_id"}),
        indexes = @Index(name = "ix_chat_member_user", columnList = "user_id"))
public class ChatMember {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "group_id", nullable = false) public Long groupId;
    @Column(name = "user_id", nullable = false) public Long userId;
    @Column(name = "last_read_id", nullable = false) public long lastReadId;
    @Column(name = "joined_at", nullable = false) public LocalDateTime joinedAt = LocalDateTime.now();
}
