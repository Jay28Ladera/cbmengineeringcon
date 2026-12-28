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
            companyRules(k);
            m.put(k.code, k);
        }
        return m;
    }

    /**
     * The company's leave rules (Dec 2026): vacation 5 days a year, filed a week ahead; sick 5 days, with a certificate on
     * return to duty. Set once, while the columns are still empty, so later edits on the Leave page are kept.
     */
    private static boolean companyRules(LeaveKind k) {
        if (k.noticeDays != null || k.needsCertificate != null) return false;
        boolean vacation = "VACATION".equals(k.code), sick = "SICK".equals(k.code);
        k.noticeDays = vacation ? 7 : 0;
        k.needsCertificate = sick;
        if ((vacation || sick) && k.daysPerYear == null) k.daysPerYear = BigDecimal.valueOf(5);
        return true;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private LeaveKindRepository kindRepo;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.sync.SyncSite site;

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void loadKinds() {
        if (site.isOffice()) { // the list comes from the website; only read it
            Map<String, LeaveKind> got = new LinkedHashMap<>();
            for (LeaveKind k : kindRepo.findAllByOrderBySortOrderAscLabelAsc()) got.put(k.code, k);
            if (!got.isEmpty()) kinds = got;
            return;
        }
        if (kindRepo.count() == 0) kindRepo.saveAll(start().values());
        Map<String, LeaveKind> m = new LinkedHashMap<>();
        for (LeaveKind k : kindRepo.findAllByOrderBySortOrderAscLabelAsc()) m.put(k.code, companyRules(k) ? kindRepo.save(k) : k);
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
    public void saveKind(String code, String label, boolean paid, boolean usesCredits, BigDecimal daysPerYear, boolean active,
                         Integer noticeDays, boolean needsCertificate) {
        if (noticeDays != null && (noticeDays < 0 || noticeDays > 90)) throw new IllegalArgumentException("Days of notice must be between 0 and 90.");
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
        k.noticeDays = noticeDays == null ? 0 : noticeDays; k.needsCertificate = needsCertificate;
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

    /** Short notice or too few days left doesn't stop a leave from being filed: it is marked, and whoever approves it decides. */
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

    /** Approves or rejects a pending leave. The approver may accept short notice or more days than are left, with or without pay. */
    @Transactional
    public void decide(LeaveRequest l, boolean approve, boolean withoutPay, String note, String by) {
        if (approve && withoutPay) l.setPaid(false);
        if (!l.isPending()) throw new IllegalStateException("Only a pending leave can be approved or rejected.");
        if (approve && l.isPaid() && needsCertificate(l.getKind()) && files.list("LEAVE", l.getId()).isEmpty())
            throw new IllegalStateException(label(l.getKind()) + " needs a certificate when the employee returns to duty. Attach it to this leave first, then approve.");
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

    public static boolean needsCertificate(String kind) { LeaveKind k = kinds.get(kind); return k != null && k.isCertificateNeeded(); }

    /** What to know before filing, one line per leave type that has a rule. */
    public static List<String> filingRules() {
        List<String> out = new ArrayList<>();
        for (LeaveKind k : kinds.values()) {
            if (!k.active) continue;
            if (k.getNotice() > 0) out.add(k.label + ": file at least " + k.getNotice() + " days ahead. Later than that, the approver decides.");
            if (k.isCertificateNeeded()) out.add(k.label + ": a certificate is required on return to duty, before it can be approved.");
        }
        return out;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.asmsi.admin_system.service.AttachmentService files;

    /** Days a year for everyone who has no credits of their own set for this kind: the leave type's "Days per year". */
    public static BigDecimal standardDays(String kind) {
        LeaveKind k = kinds.get(kind);
        return k == null || !k.usesCredits || k.daysPerYear == null ? BigDecimal.ZERO : k.daysPerYear;
    }

    /** Filed later than the leave type asks for: how many days ahead it was filed, or null when it was on time. */
    public static Long shortNotice(LeaveRequest l) {
        LeaveKind k = kinds.get(l.getKind());
        if (k == null || k.getNotice() == 0 || l.getFiledAt() == null) return null;
        long ahead = java.time.temporal.ChronoUnit.DAYS.between(l.getFiledAt().toLocalDate(), l.getStartDate());
        return ahead < k.getNotice() ? Long.valueOf(Math.max(0, ahead)) : null;
    }

    /** What the date fields check while a leave is being filed (js/leave.js). Without an employee, only the rules. */
    @Transactional(readOnly = true)
    public Map<String, Object> filingInfo(Employee e) {
        Map<String, Object> out = new LinkedHashMap<>(), rules = new LinkedHashMap<>(), left = new LinkedHashMap<>();
        LocalDate now = LocalDate.now();
        for (LeaveKind k : kinds.values()) if (k.active) rules.put(k.code, Map.of("label", k.label, "notice", k.getNotice()));
        out.put("today", now.toString()); out.put("rules", rules); out.put("left", left);
        if (e == null) return out;
        for (int y = now.getYear(); y <= now.getYear() + 1; y++) {
            Map<String, Object> of = new LinkedHashMap<>();
            for (LeaveKind k : kinds.values()) {
                if (!k.active || !k.usesCredits) continue;
                Balance b = balance(e.getId(), y, k.code);
                if (b.credits().signum() > 0) of.put(k.code, Map.of("credits", b.credits().stripTrailingZeros(), "left", b.getLeft().stripTrailingZeros(), "pending", b.pending().stripTrailingZeros()));
            }
            left.put(String.valueOf(y), of);
        }
        out.put("fiveDay", e.isFiveDayWeek());
        out.put("holidays", holidays.findByDateBetweenOrderByDateAsc(LocalDate.of(now.getYear(), 1, 1), LocalDate.of(now.getYear() + 1, 12, 31)).stream().map(h -> h.getDate().toString()).toList());
        return out;
    }

    public String filingJson(Employee e) {
        try { return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(filingInfo(e)); }
        catch (com.fasterxml.jackson.core.JsonProcessingException x) { return "{}"; }
    }

    public Balance balance(Long employeeId, int year, String kind) {
        BigDecimal cr = credits.findByEmployeeIdAndYearAndKind(employeeId, year, kind).map(LeaveCredit::getDays).orElseGet(() -> standardDays(kind));
        BigDecimal used = BigDecimal.ZERO, pending = BigDecimal.ZERO;
        for (LeaveRequest l : requests.overlapping(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))) {
            if (!l.getEmployeeId().equals(employeeId) || !kind.equals(l.getKind()) || l.getStartDate().getYear() != year) continue;
            if (!l.isPaid()) continue; // approved without pay: takes no credits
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
            if (!l.isApproved() || !l.isPaid() || l.getStartDate().getYear() != year) continue;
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
