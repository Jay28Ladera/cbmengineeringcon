package com.asmsi.admin_system.payroll;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Leave: HR files it, an admin approves it, and only then does it count on the pay sheet.
 * Paid leave uses the employee's leave credits for the year (when credits are set for that kind).
 */
@Service
public class LeaveService {

    /** The starting list: code, name, uses yearly credits. Editable on the Leave page after that. */
    private static final String[][] START = {
            {"SIL", "Service incentive leave", "Y"}, {"VACATION", "Vacation leave", "Y"}, {"SICK", "Sick leave", "Y"},
            {"EMERGENCY", "Emergency leave", "Y"}, {"BEREAVEMENT", "Bereavement leave", ""}, {"MATERNITY", "Maternity leave", ""},
            {"PATERNITY", "Paternity leave", ""}, {"SOLO_PARENT", "Solo parent leave", ""}, {"UNPAID", "Leave without pay", ""},
            {"OTHER", "Other leave", ""}};

    /** Leave kinds in the order shown, kept in memory. */
    private static volatile Map<String, LeaveKind> kinds = start();

    private static Map<String, LeaveKind> start() {
        Map<String, LeaveKind> m = new LinkedHashMap<>();
        for (String[] s : START) {
            LeaveKind k = new LeaveKind();
            k.code = s[0]; k.label = s[1]; k.usesCredits = !s[2].isEmpty(); k.paid = !"UNPAID".equals(s[0]);
            k.daysPerYear = "SIL".equals(s[0]) ? BigDecimal.valueOf(5) : null; k.sortOrder = m.size();
            m.put(k.code, k);
        }
        return m;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private LeaveKindRepository kindRepo;

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void loadKinds() {
        if (kindRepo.count() == 0) kindRepo.saveAll(start().values());
        Map<String, LeaveKind> m = new LinkedHashMap<>();
        for (LeaveKind k : kindRepo.findAllByOrderBySortOrderAscLabelAsc()) m.put(k.code, k);
        kinds = m;
    }

    public static Collection<LeaveKind> allKinds() { return kinds.values(); }

    /** Kinds that can be filed: code → name. */
    public static Map<String, String> activeKinds() {
        Map<String, String> m = new LinkedHashMap<>();
        for (LeaveKind k : kinds.values()) if (k.active) m.put(k.code, k.label);
        return m;
    }

    /** Adds a kind (blank code) or changes one. */
    public void saveKind(String code, String label, boolean paid, boolean usesCredits, BigDecimal daysPerYear, boolean active) {
        if (label == null || label.isBlank()) throw new IllegalArgumentException("Enter the name of the leave.");
        if (daysPerYear != null && (daysPerYear.signum() < 0 || daysPerYear.compareTo(BigDecimal.valueOf(366)) > 0)) throw new IllegalArgumentException("Days per year must be between 0 and 366.");
        LeaveKind k;
        if (code == null || code.isBlank()) {
            String base = label.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_+|_+$", "");
            base = base.isEmpty() ? "LEAVE" : cut(base, 16);
            String c = base;
            for (int i = 2; kindRepo.existsById(c); i++) c = base + "_" + i;
            k = new LeaveKind(); k.code = c; k.sortOrder = kinds.size() + 1;
        } else k = kindRepo.findById(code).orElseThrow(() -> new IllegalArgumentException("That leave type no longer exists."));
        k.label = cut(label.trim(), 80); k.paid = paid; k.usesCredits = paid && usesCredits;
        k.daysPerYear = daysPerYear == null || daysPerYear.signum() == 0 ? null : daysPerYear; k.active = active;
        kindRepo.save(k);
        loadKinds();
    }

    public record Balance(String kind, String label, BigDecimal credits, BigDecimal used, BigDecimal pending) {
        public BigDecimal getLeft() { return credits.subtract(used); }
    }

    private final LeaveRequestRepository requests;
    private final LeaveCreditRepository credits;
    private final EmployeeRepository employees;
    private final HolidayRepository holidays;

    public LeaveService(LeaveRequestRepository requests, LeaveCreditRepository credits, EmployeeRepository employees,
                        HolidayRepository holidays) {
        this.requests = requests; this.credits = credits; this.employees = employees; this.holidays = holidays;
    }

    public static String label(String kind) { LeaveKind k = kinds.get(kind); return k == null ? kind : k.label; }

    /** Working days from start to end for this employee: Sundays (and Saturdays for a 5-day week) and holidays left out. */
    public BigDecimal workingDays(Employee e, LocalDate start, LocalDate end, boolean halfDay) {
        Set<LocalDate> hol = new HashSet<>();
        for (Holiday h : holidays.findByDateBetweenOrderByDateAsc(start, end)) hol.add(h.getDate());
        int n = 0;
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1))
            if (PayrollCalculator.isWorkday(d, e.isFiveDayWeek()) && !hol.contains(d)) n++;
        if (halfDay && n == 1) return new BigDecimal("0.5");
        return BigDecimal.valueOf(n);
    }

    @Transactional
    public LeaveRequest file(Long employeeId, String kind, LocalDate start, LocalDate end, boolean halfDay, String reason, String by) {
        Employee e = employees.findById(employeeId).orElseThrow(() -> new IllegalArgumentException("Choose the employee."));
        LeaveKind type = kinds.get(kind);
        if (type == null || !type.active) throw new IllegalArgumentException("Choose the kind of leave.");
        if (start == null) throw new IllegalArgumentException("Enter the first day of the leave.");
        if (end == null) end = start;
        if (end.isBefore(start)) throw new IllegalArgumentException("The last day can't be before the first day.");
        if (start.until(end).toTotalMonths() > 6) throw new IllegalArgumentException("A leave can't be longer than six months; file it in parts.");
        if (halfDay && !start.equals(end)) throw new IllegalArgumentException("A half-day leave is for one day only.");
        BigDecimal days = workingDays(e, start, end, halfDay);
        if (days.signum() == 0) throw new IllegalArgumentException("Those dates have no working days (Sundays, rest days or holidays only).");
        for (LeaveRequest o : requests.overlapping(start, end)) {
            if (o.getEmployeeId().equals(employeeId) && (o.isPending() || o.isApproved()))
                throw new IllegalArgumentException(e.getFullName() + " already has leave filed from " + o.getStartDate() + " to " + o.getEndDate() + ".");
        }
        LeaveRequest l = new LeaveRequest();
        l.setEmployeeId(employeeId);
        l.setKind(kind);
        l.setStartDate(start);
        l.setEndDate(end);
        l.setHalfDay(halfDay);
        l.setDays(days);
        l.setPaid(type.paid);
        l.setReason(reason == null || reason.isBlank() ? null : cut(reason.trim(), 600));
        l.setFiledBy(by);
        l.setFiledAt(LocalDateTime.now());
        return requests.save(l);
    }

    /** Approves or rejects a pending leave. Paid leave can't go over the credits set for that kind and year. */
    @Transactional
    public void decide(LeaveRequest l, boolean approve, String note, String by) {
        if (!l.isPending()) throw new IllegalStateException("Only a pending leave can be approved or rejected.");
        if (approve && l.isPaid()) {
            Balance b = balance(l.getEmployeeId(), l.getStartDate().getYear(), l.getKind());
            if (b.credits().signum() > 0 && b.used().add(l.getDays()).compareTo(b.credits()) > 0)
                throw new IllegalStateException("Not enough " + label(l.getKind()).toLowerCase() + " credits: " + b.getLeft().stripTrailingZeros().toPlainString()
                        + " day(s) left for " + l.getStartDate().getYear() + ". Reject it, or add credits first.");
            if (b.credits().signum() == 0 && hasCreditsSet(l.getEmployeeId(), l.getStartDate().getYear()) && isCreditKind(l.getKind()))
                throw new IllegalStateException("No " + label(l.getKind()).toLowerCase() + " credits are set for this employee in " + l.getStartDate().getYear() + ".");
        }
        l.setStatus(approve ? "APPROVED" : "REJECTED");
        l.setDecidedBy(by);
        l.setDecidedAt(LocalDateTime.now());
        l.setDecisionNote(note == null || note.isBlank() ? null : cut(note.trim(), 400));
        requests.save(l);
    }

    /** Cancels a leave that was filed by mistake (pending), or takes back an approved leave not yet in a locked payroll. */
    @Transactional
    public void cancel(LeaveRequest l, String by, boolean inLockedPayroll) {
        if (inLockedPayroll) throw new IllegalStateException("This leave is already in a locked payroll. Unlock that payroll first.");
        if (!l.isPending() && !l.isApproved()) throw new IllegalStateException("This leave is already " + l.getStatus().toLowerCase() + ".");
        l.setStatus("CANCELLED");
        l.setDecidedBy(by);
        l.setDecidedAt(LocalDateTime.now());
        requests.save(l);
    }

    /** Kinds that draw from yearly credits. Credits belong to one year: unused days aren't carried over or paid in cash. */
    public static boolean isCreditKind(String kind) { LeaveKind k = kinds.get(kind); return k != null && k.usesCredits; }

    private boolean hasCreditsSet(Long employeeId, int year) {
        for (LeaveCredit c : credits.findByYear(year)) if (c.getEmployeeId().equals(employeeId) && c.getDays() != null && c.getDays().signum() > 0) return true;
        return false;
    }

    public Balance balance(Long employeeId, int year, String kind) {
        BigDecimal cr = credits.findByEmployeeIdAndYearAndKind(employeeId, year, kind).map(LeaveCredit::getDays).orElse(BigDecimal.ZERO);
        BigDecimal used = BigDecimal.ZERO, pending = BigDecimal.ZERO;
        for (LeaveRequest l : requests.overlapping(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))) {
            if (!l.getEmployeeId().equals(employeeId) || !kind.equals(l.getKind()) || l.getStartDate().getYear() != year) continue;
            if (l.isApproved()) used = used.add(nz(l.getDays()));
            else if (l.isPending()) pending = pending.add(nz(l.getDays()));
        }
        return new Balance(kind, label(kind), nz(cr), used, pending);
    }

    /** Credits per employee and kind for a year: {employeeId → {kind → days}}. */
    public Map<Long, Map<String, BigDecimal>> creditsFor(int year) {
        Map<Long, Map<String, BigDecimal>> out = new HashMap<>();
        for (LeaveCredit c : credits.findByYear(year)) out.computeIfAbsent(c.getEmployeeId(), k -> new HashMap<>()).put(c.getKind(), nz(c.getDays()));
        return out;
    }

    /** Approved days used per employee and kind for a year. */
    public Map<Long, Map<String, BigDecimal>> usedFor(int year) {
        Map<Long, Map<String, BigDecimal>> out = new HashMap<>();
        for (LeaveRequest l : requests.overlapping(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))) {
            if (!l.isApproved() || l.getStartDate().getYear() != year) continue;
            out.computeIfAbsent(l.getEmployeeId(), k -> new HashMap<>()).merge(l.getKind(), nz(l.getDays()), BigDecimal::add);
        }
        return out;
    }

    /** Sets one employee's credits for a year (blank or 0 removes that kind). */
    @Transactional
    public void setCredits(Long employeeId, int year, Map<String, BigDecimal> days) {
        if (!employees.existsById(employeeId)) throw new IllegalArgumentException("Choose the employee.");
        for (String kind : kinds.keySet()) {
            if (!isCreditKind(kind)) continue;
            BigDecimal v = days.get(kind);
            Optional<LeaveCredit> cur = credits.findByEmployeeIdAndYearAndKind(employeeId, year, kind);
            if (v == null || v.signum() <= 0) { cur.ifPresent(credits::delete); continue; }
            if (v.compareTo(BigDecimal.valueOf(366)) > 0) throw new IllegalArgumentException("Credits can't be more than 366 days.");
            LeaveCredit c = cur.orElseGet(LeaveCredit::new);
            c.setEmployeeId(employeeId); c.setYear(year); c.setKind(kind); c.setDays(v);
            credits.save(c);
        }
    }

    /** Gives every active employee without credits of this kind for the year the given number of days. */
    @Transactional
    public int giveToAll(int year, String kind, BigDecimal days) {
        int n = 0;
        for (Employee e : employees.findAll()) {
            if (!e.isActive()) continue;
            if (credits.findByEmployeeIdAndYearAndKind(e.getId(), year, kind).isPresent()) continue;
            LeaveCredit c = new LeaveCredit();
            c.setEmployeeId(e.getId()); c.setYear(year); c.setKind(kind); c.setDays(days);
            credits.save(c);
            n++;
        }
        return n;
    }

    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
    private static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }
}
