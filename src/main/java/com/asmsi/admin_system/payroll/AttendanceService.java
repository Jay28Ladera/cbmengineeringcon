package com.asmsi.admin_system.payroll;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.*;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Biometric punches: saving them (from a device, a file or by hand), matching them to employees,
 * turning a day's punches into REG / OT / late, and writing those into the time sheet.
 */
@Service
public class AttendanceService {

    public record Punch(String pin, LocalDateTime time, Integer state, String name) {}

    public record SaveResult(int added, int duplicates, int skipped, Set<String> pins) {
        public int total() { return added + duplicates; }
    }

    /** A day's attendance for one employee, worked out from the punches. */
    public record Day(LocalDate date, List<LocalDateTime> punches, LocalTime in, LocalTime out,
                      BigDecimal reg, BigDecimal ot, int late, String status, BigDecimal ndReg, BigDecimal ndOt) {
        Day(LocalDate date, List<LocalDateTime> punches, LocalTime in, LocalTime out, BigDecimal reg, BigDecimal ot, int late, String status) {
            this(date, punches, in, out, reg, ot, late, status, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        /** Timed out after midnight. */
        public boolean nextDay() { return !punches.isEmpty() && punches.get(punches.size() - 1).toLocalDate().isAfter(date); }
        public String ndText() { BigDecimal n = ndReg.add(ndOt); return n.signum() == 0 ? "" : n.stripTrailingZeros().toPlainString(); }
        public boolean usable() { return "PRESENT".equals(status) || "LATE".equals(status); }
        public String regText() { return reg == null || reg.signum() == 0 ? "" : reg.stripTrailingZeros().toPlainString(); }
        public String otText() { return ot == null || ot.signum() == 0 ? "" : ot.stripTrailingZeros().toPlainString(); }
    }

    public record ApplyResult(int employees, int daysWritten, int daysKept, int daysIncomplete, int unmatchedPins) {}

    private final AttendanceLogRepository logs;
    private final EmployeeRepository employees;
    private final BiometricUserRepository users;
    private final TimeEntryRepository entries;
    private final PayrollService payroll;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public AttendanceService(AttendanceLogRepository logs, EmployeeRepository employees, BiometricUserRepository users,
                             TimeEntryRepository entries, PayrollService payroll, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.logs = logs; this.employees = employees; this.users = users; this.entries = entries; this.payroll = payroll; this.jdbc = jdbc;
    }

    // ================================================================ saving

    /** Saves punches, skipping ones already stored (same device ID and time). Remembers device user names. */
    @Transactional
    public SaveResult save(List<Punch> punches, String source, Long deviceId, String by) {
        int added = 0, dup = 0, skipped = 0;
        Set<String> pins = new TreeSet<>();
        if (punches.isEmpty()) return new SaveResult(0, 0, 0, pins);
        // Repeats inside this batch are skipped here; ones already in the database by "on conflict".
        Set<String> existing = new HashSet<>();
        Map<String, String> names = new HashMap<>();
        LocalDateTime tooNew = LocalDateTime.now().plusDays(2);
        List<Object[]> batch = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (Punch p : punches) {
            String pin = cleanPin(p.pin());
            if (pin == null || p.time() == null || p.time().getYear() < 2000 || p.time().isAfter(tooNew)) { skipped++; continue; }
            LocalDateTime t = p.time().withNano(0);
            if (!existing.add(pin + "|" + t)) { dup++; continue; }
            batch.add(new Object[]{pin, java.sql.Timestamp.valueOf(t), p.state(), source, deviceId, by, java.sql.Timestamp.valueOf(now)});
            pins.add(pin);
            if (p.name() != null && !p.name().isBlank()) names.put(pin, p.name().trim());
        }
        // One batched statement instead of one query per punch: a machine's first upload can hold
        // tens of thousands of punches.
        for (int i = 0; i < batch.size(); i += 1000) {
            int[] counts = jdbc.batchUpdate(
                    "insert into hr_attendance_log (pin, punch_time, punch_state, source, device_id, created_by, created_at) " +
                    "values (?, ?, ?, ?, ?, ?, ?) on conflict (pin, punch_time) do nothing",
                    batch.subList(i, Math.min(i + 1000, batch.size())));
            for (int c : counts) { if (c == 0) dup++; else added++; }
        }
        if (!names.isEmpty()) {
            Map<String, BiometricUser> known = new HashMap<>();
            for (BiometricUser u : users.findAll()) known.put(u.getPin(), u);
            names.forEach((pin, name) -> {
                BiometricUser u = known.get(pin);
                if (u != null && name.equals(u.getName())) return;
                rememberUser(pin, name, deviceId);
            });
        }
        return new SaveResult(added, dup, skipped, pins);
    }

    @Transactional
    public void rememberUser(String pin, String name, Long deviceId) {
        pin = cleanPin(pin);
        if (pin == null || name == null || name.isBlank()) return;
        BiometricUser u = users.findByPin(pin).orElseGet(BiometricUser::new);
        u.setPin(pin);
        u.setName(name.trim().length() > 120 ? name.trim().substring(0, 120) : name.trim());
        if (deviceId != null) u.setDeviceId(deviceId);
        u.setUpdatedAt(LocalDateTime.now());
        users.save(u);
    }

    /** Device IDs are kept as text without leading zeros, so "0015" and "15" are the same person. */
    public static String cleanPin(String pin) {
        if (pin == null) return null;
        String p = pin.trim();
        if (p.isEmpty() || p.length() > 32) return null;
        if (p.matches("\\d+")) p = p.replaceFirst("^0+(?=\\d)", "");
        return p;
    }

    // ================================================================ file import

    /** Reads an attendance export: ZKTeco attlog.dat / .txt, CSV, Excel (.xlsx / .xls), or Deli's attendance record (.xls). */
    public List<Punch> parse(String filename, InputStream in) throws Exception {
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        List<List<String>> rows = new ArrayList<>();
        if (name.endsWith(".xlsx") || name.endsWith(".xls")) {
            DataFormatter fmt = new DataFormatter();
            try (Workbook wb = WorkbookFactory.create(in)) {
                for (int s = 0; s < wb.getNumberOfSheets(); s++) {
                    for (Row r : wb.getSheetAt(s)) {
                        List<String> cells = new ArrayList<>();
                        for (int c = 0; c < Math.max(0, r.getLastCellNum()); c++) {
                            Cell cell = r.getCell(c);
                            if (cell == null) { cells.add(""); continue; }
                            if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                                LocalDateTime dt = cell.getLocalDateTimeCellValue();
                                double v = cell.getNumericCellValue();
                                if (v < 1) cells.add(dt.toLocalTime().toString());           // time only
                                else if (v == Math.floor(v)) cells.add(dt.toLocalDate().toString()); // date only
                                else cells.add(dt.toLocalDate() + " " + dt.toLocalTime());
                            } else cells.add(fmt.formatCellValue(cell).trim());
                        }
                        rows.add(cells);
                    }
                }
            }
        } else {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                line = line.replace("﻿", "");
                if (line.isBlank()) continue;
                if (line.indexOf('\t') >= 0) rows.add(trimAll(line.split("\t", -1)));
                else if (line.indexOf(',') >= 0) rows.add(csv(line));
                else if (line.indexOf(';') >= 0) rows.add(trimAll(line.split(";", -1)));
                else rows.add(Arrays.asList(line.trim().split("\\s+")));
            }
        }
        List<Punch> deli = deliRecord(rows);
        return deli != null ? deli : toPunches(rows);
    }

    private static final Pattern DELI_PERIOD = Pattern.compile("(\\d{4}[-/]\\d{1,2}[-/]\\d{1,2})\\s*[~～]\\s*(\\d{4}[-/]\\d{1,2}[-/]\\d{1,2})");
    private static final Pattern DELI_TIME = Pattern.compile("(?<!\\d)([01]?\\d|2[0-3]):([0-5]\\d)(?!\\d)");

    /**
     * Deli's "Employee Attendance Record": the period on top ("Attendance date:2026-12-11~2026-12-23"), then for
     * each person a line with "User ID:" and "Name:", a line of day numbers, and the times under each day. A cell
     * can hold several times, and the machine repeats them; each time is taken once. Null when it isn't this layout.
     */
    static List<Punch> deliRecord(List<List<String>> rows) {
        LocalDate from = null, to = null;
        String pin = null, name = null;
        Map<Integer, LocalDate> days = new HashMap<>();
        Set<Punch> out = new LinkedHashSet<>();
        boolean found = false;
        for (List<String> r : rows) {
            String id = labelled(r, "user id");
            if (id == null) for (String c : r) {
                var m = c == null ? null : DELI_PERIOD.matcher(c);
                if (m == null || !m.find()) continue;
                from = isoDate(m.group(1)); to = isoDate(m.group(2)); pin = null; days.clear();
            }
            if (from == null || to == null) continue;
            if (id != null) { pin = id; name = labelled(r, "name"); days.clear(); found = true; continue; }
            if (pin == null || pin.isEmpty()) continue;
            List<String> filled = r.stream().filter(c -> c != null && !c.isBlank()).toList();
            if (filled.isEmpty()) continue;
            if (filled.stream().allMatch(c -> c.trim().matches("\\d{1,2}"))) {
                // day numbers run in order through the period, also across a month end (… 30, 31, 1, 2 …)
                days.clear();
                LocalDate d = from;
                for (int c = 0; c < r.size(); c++) {
                    if (cell(r, c).isEmpty()) continue;
                    int n = Integer.parseInt(cell(r, c));
                    LocalDate x = d;
                    while (!x.isAfter(to) && x.getDayOfMonth() != n) x = x.plusDays(1);
                    if (x.isAfter(to)) throw new IllegalArgumentException("day " + n + " of ID " + pin + " is outside the attendance dates " + from + " to " + to + ".");
                    days.put(c, x);
                    d = x.plusDays(1);
                }
                continue;
            }
            for (var e : days.entrySet()) {
                var m = DELI_TIME.matcher(cell(r, e.getKey()));
                while (m.find()) out.add(new Punch(pin, e.getValue().atTime(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))), null, name));
            }
        }
        return found ? new ArrayList<>(out) : null;
    }

    /** The value beside a label such as "User ID:" (in the same cell or the next filled one); null when the label isn't there. */
    private static String labelled(List<String> r, String label) {
        for (int c = 0; c < r.size(); c++) {
            String v = cell(r, c);
            int colon = v.indexOf(':');
            if (colon < 0 || !v.substring(0, colon).trim().equalsIgnoreCase(label)) continue;
            String rest = v.substring(colon + 1).trim();
            if (!rest.isEmpty()) return rest;
            for (int n = c + 1; n < r.size(); n++) if (!cell(r, n).isEmpty()) return cell(r, n).endsWith(":") ? "" : cell(r, n);
            return "";
        }
        return null;
    }

    private static LocalDate isoDate(String s) {
        String[] p = s.split("[-/]");
        return LocalDate.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
    }

    /** Scans within this many minutes of each other are one time-in or time-out. */
    static final int SAME_SCAN_MINUTES = 5;

    /** The day's punches in order, repeated scans counted once: the first scan of the time-in, the last scan of the others. */
    static List<LocalDateTime> scans(Collection<LocalDateTime> raw) {
        List<LocalDateTime> p = new ArrayList<>();
        LocalDateTime before = null;
        for (LocalDateTime t : raw == null ? List.<LocalDateTime>of() : raw.stream().sorted().toList()) {
            if (before == null || Duration.between(before, t).toSeconds() >= SAME_SCAN_MINUTES * 60L) p.add(t);
            else if (p.size() > 1) p.set(p.size() - 1, t);
            before = t;
        }
        return p;
    }

    private static final Pattern PIN_HEAD = Pattern.compile("^(ac-?no\\.?|no\\.?|user ?id|userid|pin|enroll(ment)? ?(no\\.?|number|id)|id|emp(loyee)? ?(id|no\\.?|number|code)|badge( ?no\\.?)?|person ?id|card ?no\\.?|ac no\\.?|acno)$");
    private static final Pattern NAME_HEAD = Pattern.compile("^(name|employee ?name|full ?name|user ?name|first ?name)$");

    private List<Punch> toPunches(List<List<String>> rows) {
        int pinCol = -1, nameCol = -1, dtCol = -1, dateCol = -1, timeCol = -1, stateCol = -1, start = 0;
        for (int i = 0; i < Math.min(rows.size(), 15) && pinCol < 0; i++) {
            List<String> r = rows.get(i);
            int p = -1, n = -1, dt = -1, d = -1, t = -1, st = -1;
            for (int c = 0; c < r.size(); c++) {
                String h = r.get(c).trim().toLowerCase(Locale.ROOT).replace("_", " ");
                if (p < 0 && PIN_HEAD.matcher(h).matches()) p = c;
                else if (n < 0 && NAME_HEAD.matcher(h).matches()) n = c;
                else if (dt < 0 && (h.equals("date/time") || h.equals("datetime") || h.equals("date time") || h.equals("check time")
                        || h.equals("checktime") || h.equals("punch time") || h.equals("time stamp") || h.equals("timestamp") || h.equals("att time"))) dt = c;
                else if (d < 0 && (h.equals("date") || h.equals("att date") || h.equals("punch date"))) d = c;
                else if (t < 0 && (h.equals("time") || h.equals("att time") || h.equals("punch time"))) t = c;
                else if (st < 0 && (h.equals("state") || h.equals("status") || h.equals("check type") || h.equals("punch state") || h.equals("in/out"))) st = c;
            }
            if (p >= 0 && (dt >= 0 || d >= 0 || t >= 0)) {
                pinCol = p; nameCol = n; dtCol = dt; dateCol = d; timeCol = t; stateCol = st; start = i + 1;
                if (dtCol < 0 && dateCol < 0) { dtCol = timeCol; timeCol = -1; }   // a single "Time" column holding date and time
            }
        }
        List<Punch> out = new ArrayList<>();
        for (int i = start; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            if (pinCol >= 0) {
                String pin = cell(r, pinCol);
                LocalDateTime t = dtCol >= 0 ? parseDateTime(cell(r, dtCol))
                        : parseDateTime(cell(r, dateCol) + " " + cell(r, timeCol));
                if (t == null && dtCol >= 0 && timeCol >= 0) t = parseDateTime(cell(r, dtCol) + " " + cell(r, timeCol));
                if (t == null || pin.isEmpty()) continue;
                out.add(new Punch(pin, t, stateFrom(cell(r, stateCol)), nameCol >= 0 ? cell(r, nameCol) : null));
            } else {
                // No header: ZKTeco attlog.dat — PIN, date time, status, verify, ...
                List<String> t = new ArrayList<>();
                for (String s : r) if (!s.isBlank()) t.add(s.trim());
                if (t.size() < 2) continue;
                LocalDateTime dt = parseDateTime(t.get(1));
                int next = 2;
                if (dt == null && t.size() >= 3) { dt = parseDateTime(t.get(1) + " " + t.get(2)); next = 3; }
                if (dt == null && t.size() >= 4) { dt = parseDateTime(t.get(1) + " " + t.get(2) + " " + t.get(3)); next = 4; }
                if (dt == null) continue;
                Integer state = t.size() > next ? stateFrom(t.get(next)) : null;
                out.add(new Punch(t.get(0), dt, state, null));
            }
        }
        return out;
    }

    private static Integer stateFrom(String s) {
        if (s == null || s.isBlank()) return null;
        String v = s.trim().toLowerCase(Locale.ROOT);
        if (v.matches("\\d{1,2}")) return Integer.valueOf(v);
        if (v.startsWith("c/in") || v.equals("check in") || v.equals("in") || v.equals("checkin")) return 0;
        if (v.startsWith("c/out") || v.equals("check out") || v.equals("out") || v.equals("checkout")) return 1;
        if (v.startsWith("overtime in") || v.equals("ot in") || v.equals("ot-in")) return 4;
        if (v.startsWith("overtime out") || v.equals("ot out") || v.equals("ot-out")) return 5;
        if (v.startsWith("break out")) return 2;
        if (v.startsWith("break in")) return 3;
        return null;
    }

    private static final List<DateTimeFormatter> FORMATS = new ArrayList<>();
    static {
        String[] patterns = {
                "yyyy-M-d H:mm[:ss][.SSS]", "yyyy/M/d H:mm[:ss]", "yyyy-M-d'T'H:mm[:ss]",
                "M/d/yyyy H:mm[:ss]", "M/d/yyyy h:mm[:ss] a", "M/d/yyyy h:mm[:ss]a",
                "M/d/yy H:mm[:ss]", "M/d/yy h:mm[:ss] a",
                "d-MMM-yyyy H:mm[:ss]", "d-MMM-yyyy h:mm[:ss] a", "MMM d, yyyy h:mm[:ss] a", "MMM d yyyy h:mm[:ss] a",
                "yyyy-M-d h:mm[:ss] a", "yyyyMMddHHmmss", "yyyyMMdd HHmmss", "yyyy-M-d"
        };
        for (String p : patterns) FORMATS.add(new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(p).toFormatter(Locale.ENGLISH));
    }

    static LocalDateTime parseDateTime(String raw) {
        if (raw == null) return null;
        String s = raw.trim().replaceAll("\\s+", " ").replace("a.m.", "AM").replace("p.m.", "PM");
        if (s.isEmpty()) return null;
        for (DateTimeFormatter f : FORMATS) {
            try {
                var parsed = f.parseBest(s, LocalDateTime::from, LocalDate::from);
                if (parsed instanceof LocalDateTime dt) return dt;
            } catch (Exception ignore) { /* next format */ }
        }
        return null;
    }

    private static List<String> trimAll(String[] a) { List<String> l = new ArrayList<>(); for (String s : a) l.add(s.trim()); return l; }

    private static List<String> csv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') { if (q && i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; } else q = !q; }
            else if (ch == ',' && !q) { out.add(cur.toString().trim()); cur.setLength(0); }
            else cur.append(ch);
        }
        out.add(cur.toString().trim());
        return out;
    }

    private static String cell(List<String> r, int i) { return i < 0 || i >= r.size() || r.get(i) == null ? "" : r.get(i).trim(); }

    // ================================================================ matching and days

    /** Employee for each Biometric ID. */
    public Map<String, Employee> byPin() {
        Map<String, Employee> m = new HashMap<>();
        for (Employee e : employees.findAll()) if (e.getBiometricId() != null && !e.getBiometricId().isBlank()) m.put(cleanPin(e.getBiometricId()), e);
        return m;
    }

    /** Employee a punch belongs to, or null if its device ID isn't linked to anyone yet. */
    public static Long employeeOf(AttendanceLog a, Map<String, Employee> pins) {
        if (a.getEmployeeId() != null) return a.getEmployeeId();
        Employee e = a.getPin() == null ? null : pins.get(a.getPin());
        return e == null ? null : e.getId();
    }

    /**
     * Punch times per employee per working day in [from, to]. A time-out after midnight belongs to the day
     * the work started (see {@link #pairOvernight}).
     */
    public Map<Long, Map<LocalDate, List<LocalDateTime>>> punchesBy(LocalDate from, LocalDate to) {
        Map<Long, Map<LocalDate, List<LocalDateTime>>> raw = punchesByDate(from.minusDays(8), to.plusDays(1));
        Set<Long> drivers = new HashSet<>();
        for (Employee e : employees.findAll()) if (e.isDriver()) drivers.add(e.getId());
        Map<Long, Map<LocalDate, List<LocalDateTime>>> out = new HashMap<>();
        for (var en : raw.entrySet()) {
            Map<LocalDate, List<LocalDateTime>> days = pairOvernight(en.getValue(), drivers.contains(en.getKey()));
            days.keySet().removeIf(d -> d.isBefore(from) || d.isAfter(to) || days.get(d).isEmpty());
            if (!days.isEmpty()) out.put(en.getKey(), days);
        }
        return out;
    }

    /**
     * Moves the first punch of a day to the day before when it closes work that ran past midnight: the day
     * before has a time-in without a time-out (an odd number of punches), and
     * <ul>
     *   <li>the punch is before 6 AM, within 20 hours, and the rest of its own day is complete without it; or</li>
     *   <li>for drivers (around the clock): the punch is before noon and within 12 hours, or within 16 hours
     *       when the rest of its own day is complete without it.</li>
     * </ul>
     */
    static Map<LocalDate, List<LocalDateTime>> pairOvernight(Map<LocalDate, List<LocalDateTime>> byDate, boolean driver) {
        TreeMap<LocalDate, List<LocalDateTime>> days = new TreeMap<>();
        for (var en : byDate.entrySet()) {
            days.put(en.getKey(), scans(en.getValue()));
        }
        for (LocalDate d : new ArrayList<>(days.keySet())) {
            List<LocalDateTime> today = days.get(d), next = days.get(d.plusDays(1));
            if (today.size() % 2 == 0 || next == null || next.isEmpty()) continue;
            LocalDateTime first = next.get(0);
            long gap = Duration.between(today.get(today.size() - 1), first).toMinutes();
            boolean restComplete = next.size() % 2 == 1;
            boolean take = first.getHour() < 6 && gap <= 20 * 60 && restComplete;
            if (driver && first.getHour() < 12) take = take || gap <= 12 * 60 || (gap <= 16 * 60 && restComplete);
            if (take) today.add(next.remove(0));
        }
        return days;
    }

    /** Punch times per employee per calendar date. */
    private Map<Long, Map<LocalDate, List<LocalDateTime>>> punchesByDate(LocalDate from, LocalDate to) {
        Map<String, Employee> pins = byPin();
        Map<Long, Map<LocalDate, List<LocalDateTime>>> out = new HashMap<>();
        for (AttendanceLog a : logs.findByPunchTimeBetweenOrderByPunchTimeAsc(from.atStartOfDay(), to.plusDays(1).atStartOfDay().minusNanos(1))) {
            Long emp = employeeOf(a, pins);
            if (emp == null) continue;
            out.computeIfAbsent(emp, k -> new TreeMap<>()).computeIfAbsent(a.getPunchTime().toLocalDate(), k -> new ArrayList<>()).add(a.getPunchTime());
        }
        return out;
    }

    /**
     * Works out a day from its punches with the work schedule in Pay rules:
     * first punch = time in, last punch = time out (repeated scans count once, see {@link #scans}).
     * <ul>
     *   <li>Late = minutes after the shift start, when arriving before the lunch break (lates are charged
     *       separately, so they don't also reduce REG).</li>
     *   <li>REG = hours within the shift, less the break, in half-hours, up to the hours per day.
     *       Leaving early (undertime) reduces REG.</li>
     *   <li>OT = time after the shift end, in whole blocks (30 min by default).</li>
     * </ul>
     */
    public static Day compute(LocalDate date, List<LocalDateTime> raw, PayrollSettings s) {
        return compute(date, raw, s, false);
    }

    /**
     * Same, for one employee. Drivers work around the clock: their hours are first punch to last punch
     * less the lunch break (when the day spans it), not limited to the shift; up to the hours per day is
     * REG, the rest is OT in whole blocks; no lates.
     * Night differential hours (10 PM – 6 AM, in half-hours) are kept apart for REG and for OT, because the
     * OT part is only paid once the OT is approved.
     */
    public static Day compute(LocalDate date, List<LocalDateTime> raw, PayrollSettings s, boolean driver) {
        List<LocalDateTime> p = scans(raw);
        if (p.isEmpty()) return new Day(date, p, null, null, BigDecimal.ZERO, BigDecimal.ZERO, 0, "NONE");
        LocalTime in = p.get(0).toLocalTime();
        if (p.size() == 1) return new Day(date, p, in, null, BigDecimal.ZERO, BigDecimal.ZERO, 0, "INCOMPLETE");
        LocalTime out = p.get(p.size() - 1).toLocalTime();

        if (driver) {
            int i0 = since(date, p.get(0)), o0 = since(date, p.get(p.size() - 1)), b1 = min(s.getBreakStart()), b2 = Math.max(min(s.getBreakEnd()), b1);
            int workedMin = Math.max(0, (o0 - i0) - overlap(i0, o0, b1, b2) - overlap(i0, o0, b1 + 1440, b2 + 1440));
            int hpd = (s.getHoursPerDay() == null ? 8 : s.getHoursPerDay()) * 60;
            int regM = (Math.min(hpd, workedMin) / 30) * 30;
            int otM = s.isOtFromLogs() ? Math.max(0, workedMin - hpd) : 0;
            otM = (otM / s.getOtBlockMinutes()) * s.getOtBlockMinutes();
            BigDecimal r = BigDecimal.valueOf(regM).divide(BigDecimal.valueOf(60), 2, RoundingMode.DOWN).stripTrailingZeros();
            BigDecimal o = BigDecimal.valueOf(otM).divide(BigDecimal.valueOf(60), 2, RoundingMode.DOWN).stripTrailingZeros();
            int regEnd = advance(i0, regM, b1, b2), otEnd = advance(regEnd, otM, b1, b2);
            return new Day(date, p, in, out, r, o, 0, r.signum() == 0 && o.signum() == 0 ? "CHECK" : "PRESENT", night(i0, regEnd), night(regEnd, otEnd));
        }
        int ss = min(s.getShiftStart()), se = min(s.getShiftEnd()), bs = min(s.getBreakStart()), be = min(s.getBreakEnd());
        int i = since(date, p.get(0)), o = since(date, p.get(p.size() - 1));
        if (be < bs) be = bs;
        int worked = overlap(i, o, ss, se) - overlap(i, o, bs, be);
        int late = (i > ss && i < bs) ? i - ss : 0;
        int shift = Math.max(0, (se - ss) - overlap(ss, se, bs, be));
        int regMin = Math.min(shift, Math.max(0, worked + late));
        int hpdMin = (s.getHoursPerDay() == null ? 8 : s.getHoursPerDay()) * 60;
        regMin = Math.min(regMin, hpdMin);
        BigDecimal reg = BigDecimal.valueOf((regMin / 30) * 30).divide(BigDecimal.valueOf(60), 2, RoundingMode.DOWN).stripTrailingZeros();
        int otMin = s.isOtFromLogs() && o > se ? o - Math.max(se, i) : 0;
        int block = s.getOtBlockMinutes();
        otMin = (otMin / block) * block;
        BigDecimal ot = BigDecimal.valueOf(otMin).divide(BigDecimal.valueOf(60), 2, RoundingMode.DOWN).stripTrailingZeros();
        String status = reg.signum() == 0 && ot.signum() == 0 ? "CHECK" : (late > 0 ? "LATE" : "PRESENT");
        int otFrom = Math.max(se, i);
        return new Day(date, p, in, out, reg, ot, late, status, night(Math.max(i, ss), Math.min(o, se)), night(otFrom, otFrom + otMin));
    }

    /** Minutes since the start of the work day (over 1440 after midnight). */
    private static int since(LocalDate date, LocalDateTime t) { return (int) Duration.between(date.atStartOfDay(), t).toMinutes(); }

    /** The time reached after working {@code minutes} from {@code start}, the lunch break left out. */
    private static int advance(int start, int minutes, int b1, int b2) {
        int t = start, left = minutes;
        for (int[] b : new int[][]{{b1, b2}, {b1 + 1440, b2 + 1440}}) {
            if (t >= b[1] || b[1] <= b[0]) continue;
            if (t >= b[0]) t = b[1];
            else if (left > b[0] - t) { left -= b[0] - t; t = b[1]; }
            else return t + left;
        }
        return t + left;
    }

    /** Hours between 10 PM and 6 AM inside [a, b], in half-hours. */
    private static BigDecimal night(int a, int b) {
        if (b <= a) return BigDecimal.ZERO;
        int m = overlap(a, b, 0, 360) + overlap(a, b, 1320, 1800) + overlap(a, b, 2760, 3240);
        return BigDecimal.valueOf((m / 30) * 30L).divide(BigDecimal.valueOf(60), 2, RoundingMode.DOWN).stripTrailingZeros();
    }

    private static String hm(LocalTime t) { return t == null ? null : t.toString().substring(0, 5); }

    // ================================================================ OT approval

    /**
     * Files overtime from the employee's form (encoded by HR) or online. It waits for the approver; nothing
     * is paid before that.
     */
    @Transactional
    public OtRequest fileOt(Long employeeId, LocalDate date, BigDecimal hours, LocalTime in, LocalTime out, String reason, boolean special, String source, String by) {
        return fileOt(employeeId, date, hours, null, in, out, reason, special, source, by);
    }

    /** {@code night}: hours worked between 10 PM and 6 AM, for the night differential. Can be filed with overtime or alone. */
    @Transactional
    public OtRequest fileOt(Long employeeId, LocalDate date, BigDecimal hours, BigDecimal night, LocalTime in, LocalTime out, String reason,
                            boolean special, String source, String by) {
        Employee e = employeeId == null ? null : employees.findById(employeeId).orElse(null);
        if (e == null) throw new IllegalArgumentException("Choose the employee.");
        if (date == null) throw new IllegalArgumentException("Enter the date of the overtime.");
        boolean nd = night != null && night.signum() != 0;
        if (nd && (night.signum() < 0 || night.compareTo(BigDecimal.valueOf(8)) > 0)) throw new IllegalArgumentException("Night hours are from 10 PM to 6 AM, so at most 8.");
        if (nd && hours == null) hours = BigDecimal.ZERO;
        if (hours == null || hours.signum() < 0 || (hours.signum() == 0 && !nd) || hours.compareTo(BigDecimal.valueOf(24)) > 0) throw new IllegalArgumentException("Enter the overtime hours (more than 0, up to 24), or the night hours.");
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("Enter the reason or the project for the overtime.");
        PayrollPeriod p = periods.findAllByOrderByStartDateDesc().stream().filter(x -> !date.isBefore(x.getStartDate()) && !date.isAfter(x.getEndDate())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There's no payroll period for " + date + " yet. HR adds it under Payroll Periods."));
        if (p.isLocked()) throw new IllegalArgumentException("The payroll for " + p.getLabel() + " is already locked.");
        OtRequest r = otRequests.findByPeriodIdAndEmployeeIdAndWorkDate(p.getId(), employeeId, date).orElseGet(OtRequest::new);
        if ("APPROVED".equals(r.getStatus())) throw new IllegalArgumentException(e.getFullName() + " already has approved overtime on " + date + ".");
        r.setPeriodId(p.getId()); r.setEmployeeId(employeeId); r.setWorkDate(date);
        r.setHours(hours.setScale(2, RoundingMode.HALF_UP));
        if (nd) { r.setNdHours(night.setScale(2, RoundingMode.HALF_UP)); r.ndFiled = true; }
        else if (r.isNdFiled()) { r.setNdHours(null); r.ndFiled = null; }
        if (in != null) r.setTimeIn(hm(in));
        if (out != null) r.setTimeOut(hm(out));
        String why = reason.trim();
        r.setReason(why.length() > 400 ? why.substring(0, 400) : why);
        r.setSpecial(special); r.setSource(source); r.setFiledBy(by); r.setFiledAt(LocalDateTime.now());
        r.setStatus("PENDING"); r.setDecidedBy(null); r.setDecidedAt(null);
        return otRequests.save(r);
    }

    /** Result of {@link #holdTypedOt}: what may be saved now, and how many OT entries were sent for approval instead. */
    public record Held(PayrollService.TimesheetSave save, int count) {}

    /**
     * OT typed on the time sheet by someone who can't approve overtime waits for approval like the rest:
     * the sheet keeps the OT it had, and the typed hours become a request.
     */
    @Transactional
    public Held holdTypedOt(PayrollPeriod p, PayrollService.TimesheetSave data, String by) {
        if (p.isLocked() || data.cells() == null || !payroll.settings().isOtApproval()) return new Held(data, 0);
        Map<String, TimeEntry> existing = new HashMap<>();
        for (TimeEntry t : entries.findByPeriodId(p.getId())) existing.put(t.getEmployeeId() + "|" + t.getWorkDate(), t);
        Map<String, OtRequest> otBy = new HashMap<>();
        for (OtRequest r : otRequests.findByPeriodIdOrderByWorkDateAscEmployeeIdAsc(p.getId())) otBy.put(r.getEmployeeId() + "|" + r.getWorkDate(), r);
        Set<Long> known = new HashSet<>();
        for (Employee e : employees.findAll()) known.add(e.getId());
        List<PayrollService.CellInput> cells = new ArrayList<>();
        int n = 0;
        for (PayrollService.CellInput c : data.cells()) {
            String key = c.e() + "|" + c.d();
            TimeEntry t = existing.get(key);
            BigDecimal had = t == null || t.getOtHours() == null ? BigDecimal.ZERO : t.getOtHours();
            OtRequest r = otBy.get(key);
            BigDecimal approved = r != null && "APPROVED".equals(r.getStatus()) && r.getHours() != null ? r.getHours() : BigDecimal.ZERO;
            LocalDate d = null;
            try { d = LocalDate.parse(c.d()); } catch (RuntimeException ignore) { /* saveTimesheet skips it */ }
            boolean held = c.ot() != null && c.ot().compareTo(had.max(approved)) > 0 && c.ot().compareTo(BigDecimal.valueOf(24)) <= 0
                    && d != null && !d.isBefore(p.getStartDate()) && !d.isAfter(p.getEndDate()) && known.contains(c.e());
            if (!held) { cells.add(c); continue; }
            if (r == null) { r = new OtRequest(); r.setPeriodId(p.getId()); r.setEmployeeId(c.e()); r.setWorkDate(d); otBy.put(key, r); }
            if ("APPROVED".equals(r.getStatus())) { r.setNdHours(null); r.ndFiled = null; } // its night hours are on the sheet already
            r.setHours(c.ot()); r.setSource("SHEET"); r.setFiledBy(by); r.setFiledAt(LocalDateTime.now());
            r.setStatus("PENDING"); r.setDecidedBy(null); r.setDecidedAt(null);
            otRequests.save(r);
            cells.add(new PayrollService.CellInput(c.e(), c.d(), c.reg(), had.signum() == 0 ? null : had, c.late()));
            n++;
        }
        return new Held(new PayrollService.TimesheetSave(cells, data.rows()), n);
    }

    /**
     * Approves (or rejects) overtime; approved hours are written to the time sheet. {@code hours} holds the
     * hours the approver changed, by request id. Special-project overtime is decided by an administrator.
     */
    @Transactional
    public int decideOt(PayrollPeriod p, List<Long> ids, boolean approve, String by, boolean admin, Map<Long, BigDecimal> hours) {
        if (p.isLocked()) throw new IllegalStateException("This payroll is locked. Unlock it first.");
        Map<String, TimeEntry> existing = new HashMap<>();
        for (TimeEntry t : entries.findByPeriodId(p.getId())) existing.put(t.getEmployeeId() + "|" + t.getWorkDate(), t);
        List<PayrollService.CellInput> cells = new ArrayList<>();
        int n = 0;
        for (OtRequest r : otRequests.findAllById(ids)) {
            if (!p.getId().equals(r.getPeriodId())) continue;
            TimeEntry t = existing.get(r.getEmployeeId() + "|" + r.getWorkDate());
            boolean wasApproved = "APPROVED".equals(r.getStatus());
            if (r.isSpecial() && !admin) throw new IllegalStateException("Overtime on " + r.getWorkDate() + " is for a special project: the General Manager decides it.");
            BigDecimal changed = hours == null ? null : hours.get(r.getId());
            if (approve && changed != null) {
                if (changed.signum() < 0 || (changed.signum() == 0 && !r.isNdFiled()) || changed.compareTo(BigDecimal.valueOf(24)) > 0) throw new IllegalArgumentException("Approved hours must be more than 0, up to 24.");
                r.setHours(changed.setScale(2, RoundingMode.HALF_UP));
            }
            if (approve != wasApproved) {
                BigDecimal nd = r.isNdFiled() ? r.getNdHours().subtract(nightFromLogs(p, r)) : r.getNdHours();
                addNd(p.getId(), r.getEmployeeId(), nd == null || approve ? nd : nd.negate(), r.isNdFiled());
            }
            if (r.getHours().signum() == 0) { // night hours only: the overtime on the sheet stays as it is
            } else if (approve) {
                cells.add(new PayrollService.CellInput(r.getEmployeeId(), r.getWorkDate().toString(),
                        t == null ? null : t.getRegHours(), r.getHours(), t == null ? null : t.getLateMinutes()));
            } else if (wasApproved && t != null) {
                // taking back an approval removes the OT from the sheet
                cells.add(new PayrollService.CellInput(r.getEmployeeId(), r.getWorkDate().toString(), t.getRegHours(), null, t.getLateMinutes()));
            }
            r.setStatus(approve ? "APPROVED" : "REJECTED");
            r.setDecidedBy(by);
            r.setDecidedAt(java.time.LocalDateTime.now());
            n++;
        }
        if (!cells.isEmpty()) payroll.saveTimesheet(p, new PayrollService.TimesheetSave(cells, List.of()));
        return n;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private TimesheetRowRepository sheetRows;
    @org.springframework.beans.factory.annotation.Autowired
    private PayrollPeriodRepository periods;

    /** Adds night-differential hours to the employee's row, unless HR typed the ND hours by hand. */
    private void addNd(Long periodId, Long employeeId, BigDecimal hours, boolean filed) {
        if (hours == null || hours.signum() == 0 || !(filed || payroll.settings().isNdFromLogs())) return;
        TimesheetRow row = sheetRows.findByPeriodIdAndEmployeeId(periodId, employeeId).orElse(null);
        BigDecimal had = row == null || row.getNdHours() == null ? BigDecimal.ZERO : row.getNdHours();
        setNd(row, periodId, employeeId, had.add(hours).max(BigDecimal.ZERO));
    }

    /** Night hours of that day the time sheet already has from the time logs, so filed ones are not counted twice. */
    private BigDecimal nightFromLogs(PayrollPeriod p, OtRequest r) {
        PayrollSettings s = payroll.settings();
        TimesheetRow row = sheetRows.findByPeriodIdAndEmployeeId(p.getId(), r.getEmployeeId()).orElse(null);
        if (!s.isNdFromLogs() || row == null || row.getNdAuto() == null || row.getNdAuto().signum() == 0) return BigDecimal.ZERO;
        List<LocalDateTime> punches = punchesBy(r.getWorkDate(), r.getWorkDate()).getOrDefault(r.getEmployeeId(), new TreeMap<>()).get(r.getWorkDate());
        if (punches == null) return BigDecimal.ZERO;
        Day d = compute(r.getWorkDate(), punches, s, employees.findById(r.getEmployeeId()).map(Employee::isDriver).orElse(false));
        return !d.usable() ? BigDecimal.ZERO : s.isOtApproval() ? d.ndReg() : d.ndReg().add(d.ndOt());
    }

    private void setNd(TimesheetRow row, Long periodId, Long employeeId, BigDecimal nd) {
        if (row == null) {
            if (nd.signum() == 0) return;
            row = new TimesheetRow(); row.setPeriodId(periodId); row.setEmployeeId(employeeId);
        }
        if (!row.ndFromLogs()) return;
        row.setNdHours(nd.signum() == 0 ? null : nd); row.setNdAuto(nd);
        sheetRows.save(row);
    }

    private static boolean nightFiled(OtRequest r) { return r != null && "APPROVED".equals(r.getStatus()) && r.isNdFiled() && r.getNdHours() != null; }
    private static int min(LocalTime t) { return t.getHour() * 60 + t.getMinute(); }
    private static int overlap(int a1, int a2, int b1, int b2) { return Math.max(0, Math.min(a2, b2) - Math.max(a1, b1)); }

    // ================================================================ time sheet

    /**
     * Writes REG / OT / late worked out from the logs into an open period's time sheet.
     * With {@code replace} false only empty days are filled; days HR already typed are kept.
     * Days with a single punch (no time-out) are left for HR to check.
     */
    @org.springframework.beans.factory.annotation.Autowired
    private OtRequestRepository otRequests;

    @Transactional
    public ApplyResult applyToTimesheet(PayrollPeriod p, boolean replace, String group) {
        if (p.isLocked()) throw new IllegalStateException("This payroll is locked. Unlock it first.");
        PayrollSettings s = payroll.settings();
        Map<String, TimeEntry> existing = new HashMap<>();
        for (TimeEntry t : entries.findByPeriodId(p.getId())) existing.put(t.getEmployeeId() + "|" + t.getWorkDate(), t);
        Map<Long, Employee> emp = new HashMap<>();
        for (Employee e : employees.findAll()) emp.put(e.getId(), e);

        List<PayrollService.CellInput> cells = new ArrayList<>();
        int people = 0, kept = 0, incomplete = 0;
        boolean holdOt = s.isOtApproval();
        Map<String, OtRequest> otBy = new HashMap<>();
        Map<Long, List<OtRequest>> filedNight = new HashMap<>();
        for (OtRequest r : otRequests.findByPeriodIdOrderByWorkDateAscEmployeeIdAsc(p.getId())) {
            if (holdOt || nightFiled(r)) otBy.put(r.getEmployeeId() + "|" + r.getWorkDate(), r);
            if (nightFiled(r)) filedNight.computeIfAbsent(r.getEmployeeId(), k -> new ArrayList<>()).add(r);
        }
        List<OtRequest> otSave = new ArrayList<>();
        Map<Long, TimesheetRow> rowBy = new HashMap<>();
        for (TimesheetRow r : sheetRows.findByPeriodId(p.getId())) rowBy.put(r.getEmployeeId(), r);
        for (var en : punchesBy(p.getStartDate(), p.getEndDate()).entrySet()) {
            Employee e = emp.get(en.getKey());
            if (e == null) continue;
            if (group != null && !group.isBlank() && !group.equals(e.getPayGroup() == null || e.getPayGroup().isBlank() ? "No group" : e.getPayGroup().trim())) continue;
            boolean any = false;
            BigDecimal nd = BigDecimal.ZERO;
            Set<LocalDate> nightDone = new HashSet<>();
            for (var d : en.getValue().entrySet()) {
                Day day = compute(d.getKey(), d.getValue(), s, e.isDriver());
                if (!day.usable()) { if (!"NONE".equals(day.status())) incomplete++; continue; }
                TimeEntry t = existing.get(e.getId() + "|" + d.getKey());
                OtRequest req = otBy.get(e.getId() + "|" + d.getKey());
                if (nightFiled(req)) { nd = nd.add(req.getNdHours()); nightDone.add(d.getKey()); }
                else nd = nd.add(day.ndReg());
                if (nightDone.contains(d.getKey())) { /* the approved form already has all night hours of this day */ }
                else if (!holdOt || (req != null && "APPROVED".equals(req.getStatus()))) nd = nd.add(day.ndOt());
                // A day holding only approved OT (approved before the logs were applied) still gets its REG hours
                boolean onlyOt = t != null && t.getRegHours() == null && t.getLateMinutes() == null && req != null && "APPROVED".equals(req.getStatus());
                if (!replace && t != null && !t.isEmpty() && !onlyOt) { kept++; continue; }
                BigDecimal ot = day.ot().signum() == 0 ? null : day.ot();
                if (holdOt) {
                    // OT from the machine waits for approval; an OT already approved for this day stays on the sheet
                    OtRequest r = req;
                    if (r != null && !r.isFromLogs()) {
                        // Filed on a form: the hours stay as filed; the approver sees the machine's times beside them
                        r.setTimeIn(hm(day.in())); r.setTimeOut(hm(day.out())); if (r.isPending() && !r.isNdFiled()) r.setNdHours(day.ndOt());
                        if (r.isPending() && r.getHours().signum() == 0 && ot != null) r.setHours(ot); // only night hours were filed, but the machine has overtime too
                        otSave.add(r);
                    } else if (ot != null && (r == null || r.isPending())) {
                        if (r == null) { r = new OtRequest(); r.setPeriodId(p.getId()); r.setEmployeeId(e.getId()); r.setWorkDate(d.getKey()); }
                        r.setHours(ot); r.setTimeIn(hm(day.in())); r.setTimeOut(hm(day.out())); r.setNdHours(day.ndOt());
                        otSave.add(r);
                    } else if (ot == null && r != null && r.isPending()) {
                        otRequests.delete(r);
                    }
                    ot = r != null && "APPROVED".equals(r.getStatus()) ? (t == null ? r.getHours() : t.getOtHours()) : null;
                }
                cells.add(new PayrollService.CellInput(e.getId(), d.getKey().toString(), day.reg(),
                        ot, day.late() == 0 ? null : day.late()));
                any = true;
            }
            if (any) people++;
            for (OtRequest r : filedNight.getOrDefault(e.getId(), List.of())) if (!nightDone.contains(r.getWorkDate())) nd = nd.add(r.getNdHours());
            if (s.isNdFromLogs()) setNd(rowBy.get(e.getId()), p.getId(), e.getId(), nd);
        }
        payroll.saveTimesheet(p, new PayrollService.TimesheetSave(cells, List.of()));
        if (!otSave.isEmpty()) otRequests.saveAll(otSave);
        int unmatched = logs.unmatchedPins().size();
        return new ApplyResult(people, cells.size(), kept, incomplete, unmatched);
    }
}
