package com.asmsi.admin_system.chat;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** A group chat. Its people are {@link ChatMember}s. */
@Entity
@Table(name = "chat_group")
public class ChatGroup {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, length = 80) public String name;
    @Column(name = "created_by", nullable = false) public Long createdBy;
    @Column(name = "created_at", nullable = false) public LocalDateTime createdAt = LocalDateTime.now();
}
