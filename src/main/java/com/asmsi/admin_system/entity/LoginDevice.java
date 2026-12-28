package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** A browser where a person entered their sign-in code, so it isn't asked again until expiresAt. */
@Entity
@Table(name = "sys_login_device", indexes = @Index(columnList = "user_id"))
public class LoginDevice {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "user_id", nullable = false) public Long userId;
    /** Hash of the browser's cookie with the account's password, email and code method: changing any of them ends it. */
    @Column(name = "token_hash", nullable = false, length = 64) public String tokenHash;
    @Column(name = "expires_at", nullable = false) public LocalDateTime expiresAt;
}
