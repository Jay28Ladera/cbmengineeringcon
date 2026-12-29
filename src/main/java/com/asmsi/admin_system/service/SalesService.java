package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.function.Predicate;

/** The figures of the sales reports, and what a client's answer to a quotation does to the prospect it came from. */
@Service
public class SalesService {

    /** A calendar week (Monday to Sunday), month or year. */
    public record Period(String kind, LocalDate from, LocalDate to) {
        private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH), DY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH), M = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
        public static Period of(String kind, LocalDate on) {
            return switch (kind == null ? "" : kind) {
                case "year" -> new Period("year", on.withDayOfYear(1), on.with(TemporalAdjusters.lastDayOfYear()));
                case "month" -> new Period("month", on.withDayOfMonth(1), on.with(TemporalAdjusters.lastDayOfMonth()));
                default -> { LocalDate m = on.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); yield new Period("week", m, m.plusDays(6)); }
            };
        }
        public LocalDate getBefore() { return from.minusDays(1); }
        public LocalDate getAfter() { return to.plusDays(1); }
        public boolean has(LocalDate d) { return d != null && !d.isBefore(from) && !d.isAfter(to); }
        public String getLabel() { return kind.equals("year") ? "" + from.getYear() : kind.equals("month") ? M.format(from) : D.format(from) + " – " + DY.format(to); }
        public String getTitle() { return kind.equals("year") ? "Yearly" : kind.equals("month") ? "Monthly" : "Weekly"; }
        /** The rows of the summary: days of a week, weeks of a month, months of a year. */
        List<Period> parts() {
            List<Period> out = new ArrayList<>();
            for (LocalDate d = from; !d.isAfter(to); ) {
                LocalDate end = kind.equals("year") ? d.with(TemporalAdjusters.lastDayOfMonth()) : kind.equals("month") ? d.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)) : d;
                if (end.isAfter(to)) end = to;
                out.add(new Period("part", d, end)); d = end.plusDays(1);
            }
            return out;
        }
    }

    /** One row of figures: a day, week, month, person or the total. */
    public record Line(String label, long prospects, long activities, long meetings, long quoted, BigDecimal quotedAmount, long won, BigDecimal wonAmount, long lost) {}
    public record Count(String label, long count, BigDecimal amount) {}
    public record Quoted(SalesLead lead, Quotation quote, LocalDate on, BigDecimal amount) {}
    public record Report(Period period, Line total, Line previous, List<Line> parts, List<Line> people, List<Count> kinds, List<Count> sources, List<Count> pipeline,
                         List<SalesLead> newLeads, List<SalesLead> won, List<SalesLead> lost, List<Quoted> quoted, List<SalesActivity> activities, Map<Long, String> names) {}

    private final SalesLeadRepository leads;
    private final SalesActivityRepository activities;
    private final QuotationRepository quotations;

    public SalesService(SalesLeadRepository leads, SalesActivityRepository activities, QuotationRepository quotations) {
        this.leads = leads; this.activities = activities; this.quotations = quotations;
    }

    /** The client accepted the quotation of an inquiry: the prospect behind it is won, at the quoted amount. */
    @Transactional
    public void quotationAccepted(Quotation q) {
        if (q.getInquiry() == null) return;
        for (SalesLead l : leads.findByInquiryId(q.getInquiry().getId())) {
            if ("WON".equals(l.stage)) continue;
            l.stage = "WON"; l.closedOn = LocalDate.now(); l.value = q.getGrandTotal(); l.lostReason = null; l.followUpOn = null;
            leads.save(l);
        }
    }

    /** The quotation of each of these prospects, by prospect id. */
    @Transactional(readOnly = true)
    public Map<Long, Quotation> quotesOf(Collection<SalesLead> list) {
        Map<Long, Long> byInquiry = new HashMap<>();
        for (SalesLead l : list) if (l.inquiryId != null) byInquiry.put(l.inquiryId, l.id);
        Map<Long, Quotation> out = new HashMap<>();
        if (byInquiry.isEmpty()) return out;
        List<Long> ids = quotations.findByInquiryIds(byInquiry.keySet()).stream().map(Quotation::getId).toList();
        if (!ids.isEmpty()) for (Quotation q : quotations.findByIdIn(ids)) out.put(byInquiry.get(q.getInquiry().getId()), q);
        return out;
    }

    /** @param person only this sales person, or null for everyone */
    @Transactional(readOnly = true)
    public Report report(Period p, Long person) {
        List<SalesLead> all = leads.findAllByOrderByIdDesc();
        Map<Long, String> names = new HashMap<>();
        all.forEach(l -> names.put(l.id, l.name));
        List<Quoted> quotes = new ArrayList<>();
        Map<Long, Quotation> q = quotesOf(all);
        for (SalesLead l : all) { Quotation x = q.get(l.id); if (x != null) quotes.add(new Quoted(l, x, x.getCreatedAt().toLocalDate(), x.getGrandTotal())); }
        Period before = Period.of(p.kind(), p.getBefore());
        List<SalesActivity> acts = activities.findByDoneOnBetweenOrderByDoneOnDescIdDesc(before.from(), p.to());
        Predicate<Long> who = id -> person == null || person.equals(id);

        Line total = line("Total", p, all, acts, quotes, who), prev = line(before.getLabel(), before, all, acts, quotes, who);
        DateTimeFormatter day = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH), d = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH), m = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH);
        List<Line> parts = p.parts().stream().map(x -> line(p.kind().equals("year") ? m.format(x.from()) : p.kind().equals("week") || x.from().equals(x.to()) ? day.format(x.from()) : d.format(x.from()) + " – " + d.format(x.to()), x, all, acts, quotes, who)).toList();

        Map<Long, String> people = new LinkedHashMap<>();
        all.forEach(l -> { if (l.ownerId != null) people.putIfAbsent(l.ownerId, l.ownerName); });
        acts.forEach(a -> { if (a.byId != null) people.putIfAbsent(a.byId, a.byName); });
        List<Line> byPerson = people.entrySet().stream().filter(e -> who.test(e.getKey())).map(e -> line(e.getValue(), p, all, acts, quotes, e.getKey()::equals))
                .filter(l -> l.prospects() + l.activities() + l.quoted() + l.won() + l.lost() > 0).sorted(Comparator.comparing(Line::wonAmount).thenComparing(Line::activities).reversed()).toList();

        List<SalesLead> mine = all.stream().filter(l -> who.test(l.ownerId)).toList();
        List<SalesLead> fresh = mine.stream().filter(l -> p.has(l.createdOn)).toList();
        List<SalesActivity> done = acts.stream().filter(a -> p.has(a.doneOn) && who.test(a.byId)).toList();
        List<Count> kinds = SalesActivity.KINDS.entrySet().stream().map(k -> new Count(k.getValue(), done.stream().filter(a -> a.kind.equals(k.getKey())).count(), null)).filter(c -> c.count() > 0).toList();
        Map<String, List<SalesLead>> src = new TreeMap<>();
        fresh.forEach(l -> src.computeIfAbsent(l.source == null ? "Not stated" : l.source, k -> new ArrayList<>()).add(l));
        List<Count> sources = src.entrySet().stream().map(e -> new Count(e.getKey(), e.getValue().size(), sum(e.getValue()))).sorted(Comparator.comparing(Count::count).reversed()).toList();
        List<Count> pipeline = SalesLead.STAGES.entrySet().stream().filter(s -> !s.getKey().equals("WON") && !s.getKey().equals("LOST")).map(s -> { List<SalesLead> in = mine.stream().filter(l -> l.stage.equals(s.getKey())).toList(); return new Count(s.getValue(), in.size(), sum(in)); }).toList();
        return new Report(p, total, prev, parts, byPerson, kinds, sources, pipeline, fresh,
                mine.stream().filter(l -> "WON".equals(l.stage) && p.has(l.closedOn)).toList(), mine.stream().filter(l -> "LOST".equals(l.stage) && p.has(l.closedOn)).toList(),
                quotes.stream().filter(x -> p.has(x.on()) && who.test(x.lead().ownerId)).toList(), done, names);
    }

    private static Line line(String label, Period p, List<SalesLead> leads, List<SalesActivity> acts, List<Quoted> quotes, Predicate<Long> who) {
        List<SalesLead> l = leads.stream().filter(x -> who.test(x.ownerId)).toList();
        List<SalesLead> won = l.stream().filter(x -> "WON".equals(x.stage) && p.has(x.closedOn)).toList();
        List<SalesActivity> a = acts.stream().filter(x -> who.test(x.byId) && p.has(x.doneOn)).toList();
        List<Quoted> q = quotes.stream().filter(x -> who.test(x.lead().ownerId) && p.has(x.on())).toList();
        return new Line(label, l.stream().filter(x -> p.has(x.createdOn)).count(), a.size(), a.stream().filter(x -> Set.of("MEETING", "VISIT", "PRESENT").contains(x.kind)).count(),
                q.size(), q.stream().map(Quoted::amount).reduce(BigDecimal.ZERO, BigDecimal::add), won.size(), sum(won), l.stream().filter(x -> "LOST".equals(x.stage) && p.has(x.closedOn)).count());
    }
    private static BigDecimal sum(List<SalesLead> l) { return l.stream().map(SalesLead::amount).reduce(BigDecimal.ZERO, BigDecimal::add); }
}
