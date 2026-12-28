package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** A year whose usual Philippine holidays were already added, so one that HR removes doesn't come back. */
@Entity
@Table(name = "hr_holiday_year")
public class HolidayYear {
    @Id @Column(name = "cal_year") public Integer year;
    @Column(name = "filled_at") public LocalDateTime filledAt = LocalDateTime.now();
    public HolidayYear() {}
    public HolidayYear(Integer year) { this.year = year; }
}
