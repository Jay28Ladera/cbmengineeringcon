package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** The PIN an employee types to see their own pay in My HR. No row, or no hash = not set yet. */
@Entity
@Table(name = "sys_user_pay_pin")
public class UserPayPin {
    @Id @Column(name = "user_id") public Long userId;
    @Column(name = "pin_hash", length = 100) public String pinHash;
    /** Wrong tries in a row (PIN, password or emailed code); see {@code PayPinService.MAX_TRIES}. */
    @Column(name = "failed_tries") public Integer failedTries;
    @Column(name = "locked_until") public LocalDateTime lockedUntil;
    @Column(name = "updated_at") public LocalDateTime updatedAt;
}
