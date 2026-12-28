package com.asmsi.admin_system.payroll;

import com.asmsi.admin_system.entity.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Lates are deducted per minute; from 30 minutes late (Pay rules) the working day counts as absent. No database needed. */
class LateAbsenceTest {

    private static final LocalDate MON = LocalDate.of(2026, 12, 14);
    private final PayrollSettings rules = new PayrollSettings();
    private final Employee e = new Employee();

    LateAbsenceTest() {
        ReflectionTestUtils.setField(e, "id", 1L);
        e.setFullName("Test"); e.setRateType("DAILY"); e.setDailyRate(new BigDecimal("800")); e.setTaxStatus("NONE");
    }

    private static TimeEntry day(LocalDate d, String reg, String ot, Integer late) {
        TimeEntry t = new TimeEntry();
        t.setEmployeeId(1L); t.setWorkDate(d); t.setRegHours(new BigDecimal(reg)); t.setOtHours(ot == null ? null : new BigDecimal(ot)); t.setLateMinutes(late);
        return t;
    }

    private PayLine pay(List<TimeEntry> days, List<Holiday> holidays, List<LeaveRequest> leaves) {
        PayrollPeriod p = new PayrollPeriod();
        p.setStartDate(MON); p.setEndDate(MON.plusDays(6)); p.setStatus("OPEN");
        return new PayrollCalculator().compute(new PayrollCalculator.Input(p, List.of(e), days, List.of(), List.of(), holidays, List.of(), rules, leaves)).get(0);
    }

    private static void money(String expected, BigDecimal actual) { assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + " but was " + actual); }

    @Test void under30MinutesIsDeductedPerMinuteAfterGrace() {
        PayLine l = pay(List.of(day(MON, "8", null, 29)), List.of(), List.of());
        money("800", l.basicPay);
        assertEquals(14, l.lateMinutes);
        money("30.33", l.lateAmount); // 14 min × ₱100/60 × 1.3
    }

    @Test void from30MinutesTheDayIsAbsentWithNoLateDeductionOnTop() {
        PayLine l = pay(List.of(day(MON, "8", "2", 30), day(MON.plusDays(1), "8", null, null)), List.of(), List.of());
        money("800", l.basicPay); // Tuesday only
        money("0", l.lateAmount);
        money("250", l.otPay);    // approved overtime is still paid
        money("5", l.absentDays); // Monday, and Wednesday to Saturday
        assertTrue(l.warnings.stream().anyMatch(w -> w.contains("2026-12-14")));
    }

    @Test void monthlyStaffLoseTheDay() {
        e.setRateType("MONTHLY"); e.setMonthlyRate(new BigDecimal("20866.67")); e.setDailyRate(null);
        List<TimeEntry> week = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) week.add(day(MON.plusDays(i), "8", null, i == 0 ? 45 : null));
        PayLine l = pay(week, List.of(), List.of());
        money("1", l.absentDays);
        money("800", l.absentAmount);
        money("0", l.lateAmount);
    }

    @Test void sundaysHolidaysAndLeaveStayPerMinute() {
        Holiday h = new Holiday(); h.setDate(MON); h.setType("REGULAR"); h.setName("Holiday");
        PayLine l = pay(List.of(day(MON, "8", null, 40), day(MON.plusDays(6), "8", null, 40)), List.of(h), List.of());
        money("800", l.basicPay); money("800", l.regularHolPay); money("1040", l.sunPay);
        assertEquals(50, l.lateMinutes);

        LeaveRequest leave = new LeaveRequest();
        leave.setEmployeeId(1L); leave.setStartDate(MON); leave.setEndDate(MON); leave.setHalfDay(true); leave.setStatus("APPROVED"); leave.setPaid(false);
        money("400", pay(List.of(day(MON, "4", null, 120)), List.of(), List.of(leave)).basicPay);
    }

    @Test void saturdayIsARestDayOnAFiveDayWeek() {
        e.setWorkDaysPerWeek(5);
        money("800", pay(List.of(day(MON.plusDays(5), "8", null, 40)), List.of(), List.of()).basicPay);
    }

    @Test void zeroTurnsItOffAndTheDefaultIs30() {
        assertEquals(30, rules.getLateAbsentMinutes());
        rules.setLateAbsentMinutes(null);
        assertEquals(30, rules.getLateAbsentMinutes()); // rows saved before this rule existed
        rules.setLateAbsentMinutes(0);
        PayLine l = pay(List.of(day(MON, "8", null, 60)), List.of(), List.of());
        money("800", l.basicPay);
        assertEquals(45, l.lateMinutes);
    }
}
