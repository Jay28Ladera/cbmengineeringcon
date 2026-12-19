package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** A supervisor's PIN for approving at the till (hashed). Locked for a while after repeated wrong tries. */
@Entity @Table(name = "pos_pin")
public class PosPin {
    @Id @Column(name = "user_id") public Long userId;
    @Column(name = "pin_hash", nullable = false, length = 100) public String pinHash;
    @Column(nullable = false) public int failed;
    @Column(name = "locked_until") public LocalDateTime lockedUntil;
}
