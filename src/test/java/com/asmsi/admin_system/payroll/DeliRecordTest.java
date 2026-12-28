package com.asmsi.admin_system.payroll;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Deli's "Employee Attendance Record", and repeated scans. */
class DeliRecordTest {

    private static List<String> row(String... c) { return Arrays.asList(c); }
    private static LocalDateTime at(String s) { return LocalDateTime.parse(s); }

    @Test
    void readsEachPersonAndDayOnce() {
        var p = AttendanceService.deliRecord(List.of(
                row("", "Employee Attendance Record"),
                row("", "", "", "Attendance date:2026-12-30~2027-01-02"),
                row("", "User ID:", "1001", "Name:", "ana reyes", "Department:", "COMPANY"),
                row("", "30", "31", "1", "2"),
                row("", "05:50\n05:50", "", "06:01\n17:04", "18:10\n     "),
                row("", "05:50\n17:55", "", "17:04\n17:05", ""),
                row("", "User ID:", "1002", "Name:", "ben cruz", "Department:", "COMPANY"),
                row("", "30", "31", "1", "2"),
                row("", "User ID:", "1003", "Name:", "", "Department:", "COMPANY"),
                row("", "30", "31", "1", "2"),
                row("", "", "07:00", "", "")));
        assertEquals(List.of(at("2026-12-30T05:50"), at("2026-12-30T17:55"), at("2027-01-01T06:01"), at("2027-01-01T17:04"),
                        at("2027-01-01T17:05"), at("2027-01-02T18:10")),
                p.stream().filter(x -> x.pin().equals("1001")).map(AttendanceService.Punch::time).sorted().toList());
        assertEquals("ana reyes", p.get(0).name());
        assertEquals(List.of(at("2026-12-31T07:00")), p.stream().filter(x -> x.pin().equals("1003")).map(AttendanceService.Punch::time).toList());
        assertEquals(7, p.size());
    }

    @Test
    void otherFilesAreLeftToTheOtherReader() {
        assertNull(AttendanceService.deliRecord(List.of(row("User ID", "Name", "Date/Time"), row("15", "Ana", "2026-12-11 07:58"))));
    }

    @Test
    void repeatedScansCountOnce() {
        assertEquals(List.of(at("2026-12-11T06:04")), AttendanceService.scans(List.of(at("2026-12-11T06:05"), at("2026-12-11T06:04"))));
        assertEquals(List.of(at("2026-12-11T05:50"), at("2026-12-11T17:01")),
                AttendanceService.scans(List.of(at("2026-12-11T05:50"), at("2026-12-11T17:00"), at("2026-12-11T17:01"))));
    }

    @Test
    void aSecondScanOnTheWayOutDoesNotTakeTheNextMorning() {
        LocalDate a = LocalDate.of(2026, 12, 11), b = a.plusDays(1);
        var days = AttendanceService.pairOvernight(Map.of(
                a, List.of(at("2026-12-11T05:50"), at("2026-12-11T17:00"), at("2026-12-11T17:01")),
                b, List.of(at("2026-12-12T05:51"), at("2026-12-12T17:00"), at("2026-12-12T17:01"))), false);
        assertEquals(at("2026-12-11T17:01"), days.get(a).get(1));
        assertEquals(at("2026-12-12T05:51"), days.get(b).get(0));
    }
}
