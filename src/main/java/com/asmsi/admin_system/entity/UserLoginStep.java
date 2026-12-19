package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** The optional second step at sign-in of one account. No row, or no method = password only. */
@Entity
@Table(name = "sys_user_login_step")
public class UserLoginStep {
    public static final String APP = "APP", EMAIL = "EMAIL";

    @Id @Column(name = "user_id") public Long userId;
    /** APP (authenticator app) or EMAIL (code by email); null = off. */
    @Column(length = 10) public String method;
    /** Base32 key shared with the authenticator app. */
    @Column(length = 64) public String secret;
    /** Key shown as a QR code but not confirmed yet. */
    @Column(name = "pending_secret", length = 64) public String pendingSecret;
    /** Time step of the last code used, so one code can't be used twice. */
    @Column(name = "last_step") public Long lastStep;
    /** Wrong codes in a row; after {@code LoginStepService.MAX_TRIES} codes are refused until lockedUntil. */
    @Column(name = "failed_tries") public Integer failedTries;
    @Column(name = "locked_until") public LocalDateTime lockedUntil;
    @Column(name = "turned_on_at") public LocalDateTime turnedOnAt;

    public boolean isOn() { return method != null; }
    public boolean isApp() { return APP.equals(method); }
    public boolean isEmail() { return EMAIL.equals(method); }
}
