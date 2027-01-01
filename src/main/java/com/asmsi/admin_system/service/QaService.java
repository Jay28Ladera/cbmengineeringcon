package com.asmsi.admin_system.service;

import com.asmsi.admin_system.accounting.ClientBillingService;
import com.asmsi.admin_system.entity.JobOrder;
import com.asmsi.admin_system.entity.QaProgress;
import com.asmsi.admin_system.inventory.Lookups;
import com.asmsi.admin_system.repository.JobOrderRepository;
import com.asmsi.admin_system.repository.QaProgressRepository;
import com.asmsi.admin_system.repository.SiteReportRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * QA's daily monitoring of every job order. The job orders, the progress of the site reports and the billing come from the
 * system; QA adds the progress per trade, the dates, what was submitted and the remarks.
 */
@Service
public class QaService {

    /** What needs someone, in the order it is shown. */
    public enum Flag {
        OVERDUE("Past turnover"), TO_BILL("Ready to bill"), TO_COLLECT("To collect"), TO_CLOSE("100%, not closed"), NO_UPDATE("No update"), MISMATCH("Site differs");
        public final String label;
        Flag(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    static final int QUIET_DAYS = 3;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100), GAP = BigDecimal.TEN;
    /** The fields of a line, in the order they are kept together in the form. Remarks stay last: they may hold any character. */
    public static final List<String> FIELDS = List.of("mech", "civil", "ducts", "overall", "submitted", "started", "turnover", "remarks");

    private final QaProgressRepository lines;
    private final JobOrderRepository jobs;
    private final SiteReportRepository reports;
    private final ClientBillingService billing;
    private final Lookups lookups;

    public QaService(QaProgressRepository lines, JobOrderRepository jobs, SiteReportRepository reports, ClientBillingService billing, Lookups lookups) {
        this.lines = lines; this.jobs = jobs; this.reports = reports; this.billing = billing; this.lookups = lookups;
    }

    /**
     * One job order on the sheet.
     * @param fromSite the progress is of a site report newer than QA's own line
     * @param money    null on the sheet of an earlier day: the billing is known only as it is now
     */
    public record Row(Lookups.JobRef job, QaProgress line, BigDecimal overall, boolean fromSite, Integer sitePct, LocalDate siteOn, LocalDate updated,
                      LocalDate started, LocalDate turnover, LocalDate finished, BigDecimal submitted, ClientBillingService.Summary money, LocalDate day, Set<Flag> flags) {
        public boolean paused() { return "ON_HOLD".equals(job.status()); }
        public boolean completed() { return "COMPLETED".equals(job.status()); }
        public boolean paid() { return money != null && money.isFullyPaid(); }
        public boolean done() { return completed() || overall != null && overall.compareTo(HUNDRED) >= 0; }
        public BigDecimal billedPct() { return money == null ? null : share(money.billed(), money.contract()); }
        public BigDecimal receivedPct() { return money == null ? null : share(money.collected(), money.contract()); }
        /** Only the downpayment was billed so far. */
        public boolean dpOnly() { return money != null && money.dpBilled().signum() > 0 && money.accomplished().signum() == 0; }
        public boolean hit() { return finished != null && turnover != null && !finished.isAfter(turnover); }
        /** Days late: of a finished job against its turnover date, of an open one against the day of the sheet. */
        public long late() { return turnover == null || paused() ? 0 : Math.max(0, ChronoUnit.DAYS.between(turnover, finished != null ? finished : day)); }
        /** The change since the line before, or null. */
        public BigDecimal moved() {
            if (line == null || fromSite || line.prevPct == null || overall == null) return null;
            BigDecimal d = overall.subtract(line.prevPct);
            return d.signum() == 0 ? null : d;
        }
        /** Keys of the flags, for the template. */
        public boolean has(String flag) { return flags.stream().anyMatch(f -> f.name().equals(flag)); }
        public String remarks() { return line == null ? null : line.remarks; }
    }

    private static BigDecimal share(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? BigDecimal.ZERO : part.multiply(HUNDRED).divide(whole, 1, RoundingMode.HALF_UP);
    }
    /** 88, 67.29, 100: a percentage without needless zeros. */
    public static String pct(BigDecimal n) { return n == null ? "" : n.signum() == 0 ? "0" : n.stripTrailingZeros().toPlainString(); }

    /** Every job order that is not cancelled, as it stood on the day. */
    @Transactional(readOnly = true)
    public List<Row> sheet(LocalDate day) {
        boolean now = !day.isBefore(LocalDate.now());
        Map<Long, QaProgress> line = new HashMap<>();
        for (QaProgress q : lines.newest(day)) line.put(q.jobOrderId, q);
        Map<Long, Object[]> site = new HashMap<>();
        for (Object[] r : reports.progressAsOf(day)) site.put((Long) r[0], r);
        Map<Long, LocalDate> first = new HashMap<>();
        for (Object[] r : reports.firstDates()) first.put((Long) r[0], (LocalDate) r[1]);
        Map<Long, LocalDate> last = new HashMap<>();
        if (now) for (Object[] r : reports.lastDates()) last.put((Long) r[0], (LocalDate) r[1]);
        List<JobOrder> orders = jobs.findAllByOrderByCreatedAtDesc().stream()
                .filter(j -> !"CANCELLED".equals(j.getStatus()) && (now || !j.getCreatedAt().toLocalDate().isAfter(day) || line.containsKey(j.getId()))).toList();
        Map<Long, Lookups.JobRef> refs = lookups.jobMap();
        Map<Long, ClientBillingService.Summary> money = now ? billing.summaries(orders.stream().map(JobOrder::getId).toList()) : Map.of();
        List<Row> out = new ArrayList<>();
        for (JobOrder j : orders) out.add(row(j, refs.get(j.getId()), line.get(j.getId()), site.get(j.getId()), first.get(j.getId()), last.get(j.getId()), money.get(j.getId()), day));
        return out;
    }

    private Row row(JobOrder j, Lookups.JobRef ref, QaProgress q, Object[] site, LocalDate firstReport, LocalDate lastReport, ClientBillingService.Summary m, LocalDate day) {
        Integer sitePct = site == null ? null : (Integer) site[2];
        LocalDate siteOn = site == null ? null : (LocalDate) site[1];
        boolean fromSite = sitePct != null && (q == null || q.overall == null || siteOn.isAfter(q.asOf));
        BigDecimal overall = fromSite ? BigDecimal.valueOf(sitePct) : q == null ? null : q.overall;
        LocalDate started = q != null && q.startedOn != null ? q.startedOn : firstReport != null && !firstReport.isAfter(day) ? firstReport : null;
        LocalDate closed = "COMPLETED".equals(j.getStatus()) && j.getCompletedAt() != null && !j.getCompletedAt().toLocalDate().isAfter(day) ? j.getCompletedAt().toLocalDate() : null;
        boolean full = overall != null && overall.compareTo(HUNDRED) >= 0;
        LocalDate reached = !full ? null : q != null && q.reachedOn != null ? q.reachedOn : fromSite ? siteOn : null;
        LocalDate finished = reached != null && (closed == null || reached.isBefore(closed)) ? reached : closed;
        LocalDate updated = java.util.stream.Stream.of(q == null ? null : q.asOf, siteOn, lastReport).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
        BigDecimal submitted = q != null && q.submitted != null ? q.submitted : m != null && m.pct() != null && m.pct().signum() > 0 ? m.pct() : null;
        Row r = new Row(ref, q, overall, fromSite, sitePct, siteOn, updated, started, q == null ? null : q.turnoverOn, finished, submitted, m, day, EnumSet.noneOf(Flag.class));
        boolean open = !r.completed();
        if (finished == null && r.late() > 0) r.flags.add(Flag.OVERDUE);
        if (m != null) {
            BigDecimal worked = r.completed() ? HUNDRED : overall == null ? BigDecimal.ZERO : overall;
            BigDecimal billed = m.getPctBilled().max(r.billedPct());
            if (!r.paid() && worked.subtract(billed).compareTo(GAP) >= 0) r.flags.add(Flag.TO_BILL);
            if (m.getBalance().signum() > 0) r.flags.add(Flag.TO_COLLECT);
        }
        if (open && full) r.flags.add(Flag.TO_CLOSE);
        if ("IN_PROGRESS".equals(ref.status()) && !full && (updated == null || ChronoUnit.DAYS.between(updated, day) >= QUIET_DAYS)) r.flags.add(Flag.NO_UPDATE);
        if (open && sitePct != null && q != null && q.overall != null && q.overall.subtract(BigDecimal.valueOf(sitePct)).abs().compareTo(GAP) >= 0) r.flags.add(Flag.MISMATCH);
        return r;
    }

    /** The last lines of one job order, newest first. */
    @Transactional(readOnly = true)
    public List<QaProgress> history(Long jobOrderId, int limit) { return lines.findByJobOrderIdOrderByAsOfDescIdDesc(jobOrderId, PageRequest.of(0, limit)); }

    // ---------------------------------------------------------------- saving the sheet

    /** The line as it is typed in the form. */
    public static Map<String, String> typed(Row r) {
        Map<String, String> v = new LinkedHashMap<>();
        QaProgress q = r.line();
        v.put("mech", q == null ? "" : pct(q.mechanical)); v.put("civil", q == null ? "" : pct(q.civil)); v.put("ducts", q == null ? "" : pct(q.ducts));
        v.put("overall", pct(r.overall())); v.put("submitted", pct(r.submitted()));
        v.put("started", r.started() == null ? "" : r.started().toString()); v.put("turnover", r.turnover() == null ? "" : r.turnover().toString());
        v.put("remarks", r.remarks() == null ? "" : r.remarks());
        return v;
    }
    public static String packed(Map<String, String> v) { return String.join("|", FIELDS.stream().map(v::get).toList()); }

    /** @param was what the form showed when it was opened, so that only what this person changed is saved */
    public record Input(Long jobOrderId, Map<String, String> values, String was) {}

    /**
     * Saves the changed lines under today's date. With {@code checkedAll} the others get today's date too, as checked without a change.
     * @return how many lines were changed
     */
    @Transactional
    public int save(List<Input> input, boolean checkedAll, String by) {
        LocalDate today = LocalDate.now();
        Map<Long, Row> now = new HashMap<>();
        for (Row r : sheet(today)) now.put(r.job().id(), r);
        int changed = 0;
        for (Input in : input) {
            Row r = now.get(in.jobOrderId());
            if (r == null) continue;
            String[] was = (in.was() == null ? "" : in.was()).split("\\|", FIELDS.size());
            Map<String, String> v = new LinkedHashMap<>(typed(r));
            boolean mine = false;
            for (int i = 0; i < FIELDS.size(); i++) {
                String f = FIELDS.get(i), t = clean(in.values().get(f));
                if (was.length == FIELDS.size() && !t.equals(was[i].trim())) { v.put(f, t); mine = true; }
            }
            if (!mine && !checkedAll) continue;
            write(r, v, today, by);
            if (mine) changed++;
        }
        return changed;
    }

    private static String clean(String s) { return s == null ? "" : s.trim(); }

    private void write(Row r, Map<String, String> v, LocalDate today, String by) {
        String job = r.job().number() + ": ";
        QaProgress old = r.line(), q = old != null && old.asOf.equals(today) ? old : new QaProgress();
        if (q != old) {
            q.jobOrderId = r.job().id(); q.asOf = today;
            if (old != null) { q.prevPct = old.overall; q.prevOn = old.asOf; }
        }
        q.mechanical = percent(v.get("mech"), job + "Mechanical"); q.civil = percent(v.get("civil"), job + "Civil"); q.ducts = percent(v.get("ducts"), job + "Ducts");
        q.overall = percent(v.get("overall"), job + "Progress"); q.submitted = percent(v.get("submitted"), job + "Submitted");
        q.startedOn = date(v.get("started"), job + "Started"); q.turnoverOn = date(v.get("turnover"), job + "Turnover");
        if (q.startedOn != null && q.turnoverOn != null && q.turnoverOn.isBefore(q.startedOn)) throw new IllegalArgumentException(job + "The turnover date is before the start date.");
        String m = v.get("remarks");
        q.remarks = m.isBlank() ? null : m.length() > 500 ? m.substring(0, 500) : m;
        boolean full = q.overall != null && q.overall.compareTo(HUNDRED) >= 0;
        q.reachedOn = !full ? null : r.finished() != null ? r.finished() : today;
        q.updatedBy = by; q.updatedAt = LocalDateTime.now();
        lines.save(q);
    }

    /** "88", "67.29%" or "X" (not part of the job, the same as empty). */
    private static BigDecimal percent(String s, String what) {
        String t = s.replace("%", "").trim();
        if (t.isEmpty() || t.equalsIgnoreCase("x") || t.equals("-")) return null;
        try {
            BigDecimal n = new BigDecimal(t).setScale(2, RoundingMode.HALF_UP);
            if (n.signum() >= 0 && n.compareTo(HUNDRED) <= 0) return n;
        } catch (NumberFormatException ignore) { }
        throw new IllegalArgumentException(what + " must be a percentage from 0 to 100, or X when it is not part of the job.");
    }

    private static LocalDate date(String s, String what) {
        if (s.isBlank()) return null;
        try { LocalDate d = LocalDate.parse(s); if (d.getYear() >= 2000 && d.getYear() <= 2100) return d; } catch (DateTimeParseException ignore) { }
        throw new IllegalArgumentException(what + " is not a correct date.");
    }
}
