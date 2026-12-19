package com.asmsi.admin_system.accounting;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** The books are closed through this date: nothing can be posted on or before it (one row). */
@Entity
@Table(name = "acc_period_lock")
public class PeriodLock {
    @Id public Long id = 1L;
    @Column(name = "locked_through") public LocalDate lockedThrough;
    @Column(name = "locked_by", length = 120) public String lockedBy;
    @Column(name = "locked_at") public LocalDateTime lockedAt;

    /** Override by the General Manager: from this date on, closed dates accept postings until openUntil. */
    @Column(name = "open_from") public LocalDate openFrom;
    @Column(name = "open_until") public LocalDateTime openUntil;
    @Column(name = "open_by", length = 120) public String openBy;
    @Column(name = "open_reason", length = 300) public String openReason;

    public boolean isOverridden() { return openUntil != null && openFrom != null && LocalDateTime.now().isBefore(openUntil); }
    /** Whether a posting on this date is refused. */
    public boolean blocks(LocalDate date) {
        return lockedThrough != null && date != null && !date.isAfter(lockedThrough) && !(isOverridden() && !date.isBefore(openFrom));
    }
    public void clearOverride() { openFrom = null; openUntil = null; openBy = null; openReason = null; }
}
