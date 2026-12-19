package com.asmsi.admin_system.accounting;

import org.springframework.stereotype.Component;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

/** The one-click periods on every report: this week, month, quarter, year and the previous ones. */
@Component("periods")
public class ReportPeriods {

    public record Preset(String label, LocalDate from, LocalDate to) {
        public boolean is(LocalDate f, LocalDate t) { return from.equals(f) && to.equals(t); }
    }

    public List<Preset> all() { return all(LocalDate.now()); }

    static List<Preset> all(LocalDate today) {
        LocalDate week = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        YearMonth m = YearMonth.from(today), pm = m.minusMonths(1);
        LocalDate q = LocalDate.of(today.getYear(), (today.getMonthValue() - 1) / 3 * 3 + 1, 1);
        int y = today.getYear();
        return List.of(new Preset("This week", week, week.plusDays(6)), new Preset("Last week", week.minusDays(7), week.minusDays(1)),
                new Preset("This month", m.atDay(1), m.atEndOfMonth()), new Preset("Last month", pm.atDay(1), pm.atEndOfMonth()),
                new Preset("Quarter", q, q.plusMonths(3).minusDays(1)), new Preset("This year", LocalDate.of(y, 1, 1), LocalDate.of(y, 12, 31)),
                new Preset("Last year", LocalDate.of(y - 1, 1, 1), LocalDate.of(y - 1, 12, 31)));
    }
}
