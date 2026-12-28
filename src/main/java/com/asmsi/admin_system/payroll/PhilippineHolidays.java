package com.asmsi.admin_system.payroll;

import com.asmsi.admin_system.entity.Holiday;
import com.asmsi.admin_system.entity.HolidayYear;
import com.asmsi.admin_system.repository.HolidayRepository;
import com.asmsi.admin_system.repository.HolidayYearRepository;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/**
 * The usual Philippine holidays of a year. A year without any holiday yet is filled once; HR can add and remove after that.
 * Eid'l Fitr, Eid'l Adha, local holidays and moved dates come from the yearly proclamation and are added by hand.
 */
@Service
public class PhilippineHolidays {

    public record Day(LocalDate date, String name, boolean regular) {}

    private static final Map<Integer, String> CHINESE_NEW_YEAR = Map.ofEntries(Map.entry(2025, "01-29"), Map.entry(2026, "02-17"), Map.entry(2027, "02-06"),
            Map.entry(2028, "01-26"), Map.entry(2029, "02-13"), Map.entry(2030, "02-03"), Map.entry(2031, "01-23"), Map.entry(2032, "02-11"),
            Map.entry(2033, "01-31"), Map.entry(2034, "02-19"), Map.entry(2035, "02-08"));

    private final HolidayRepository holidays;
    private final HolidayYearRepository years;

    public PhilippineHolidays(HolidayRepository holidays, HolidayYearRepository years) { this.holidays = holidays; this.years = years; }

    public static List<Day> of(int y) {
        List<Day> d = new ArrayList<>();
        LocalDate easter = easter(y);
        d.add(new Day(LocalDate.of(y, 1, 1), "New Year's Day", true));
        if (CHINESE_NEW_YEAR.containsKey(y)) d.add(new Day(LocalDate.parse(y + "-" + CHINESE_NEW_YEAR.get(y)), "Chinese New Year", false));
        d.add(new Day(easter.minusDays(3), "Maundy Thursday", true));
        d.add(new Day(easter.minusDays(2), "Good Friday", true));
        d.add(new Day(easter.minusDays(1), "Black Saturday", false));
        d.add(new Day(LocalDate.of(y, 4, 9), "Araw ng Kagitingan", true));
        d.add(new Day(LocalDate.of(y, 5, 1), "Labor Day", true));
        d.add(new Day(LocalDate.of(y, 6, 12), "Independence Day", true));
        d.add(new Day(LocalDate.of(y, 8, 21), "Ninoy Aquino Day", false));
        d.add(new Day(LocalDate.of(y, 8, 1).with(TemporalAdjusters.lastInMonth(DayOfWeek.MONDAY)), "National Heroes Day", true));
        d.add(new Day(LocalDate.of(y, 11, 1), "All Saints' Day", false));
        d.add(new Day(LocalDate.of(y, 11, 2), "All Souls' Day", false));
        d.add(new Day(LocalDate.of(y, 11, 30), "Bonifacio Day", true));
        d.add(new Day(LocalDate.of(y, 12, 8), "Feast of the Immaculate Conception", false));
        d.add(new Day(LocalDate.of(y, 12, 24), "Christmas Eve", false));
        d.add(new Day(LocalDate.of(y, 12, 25), "Christmas Day", true));
        d.add(new Day(LocalDate.of(y, 12, 30), "Rizal Day", true));
        d.add(new Day(LocalDate.of(y, 12, 31), "Last Day of the Year", false));
        Map<LocalDate, Day> one = new TreeMap<>(); // two on the same date: the regular one counts
        for (Day x : d) one.merge(x.date(), x, (a, b) -> a.regular() ? a : b);
        return new ArrayList<>(one.values());
    }

    static LocalDate easter(int y) {
        int a = y % 19, b = y / 100, c = y % 100, d = b / 4, e = b % 4, f = (b + 8) / 25, g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30, i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7, m = (a + 11 * h + 22 * l) / 451;
        return LocalDate.of(y, (h + l - 7 * m + 114) / 31, (h + l - 7 * m + 114) % 31 + 1);
    }

    /** Fills a year the first time it is needed. A year where HR already entered holidays is left as it is. */
    @Transactional
    public void ensure(int year) {
        if (year < LocalDate.now().getYear() || year > LocalDate.now().getYear() + 5 || years.existsById(year)) return;
        if (holidays.findByDateBetweenOrderByDateAsc(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31)).isEmpty()) addMissing(year);
        else years.save(new HolidayYear(year));
    }

    /** Adds the usual holidays whose date has none yet. Returns how many were added. */
    @Transactional
    public int addMissing(int year) {
        int n = 0;
        for (Day d : of(year)) {
            if (holidays.existsByDate(d.date())) continue;
            Holiday h = new Holiday();
            h.setDate(d.date()); h.setName(d.name()); h.setType(d.regular() ? "REGULAR" : "SPECIAL");
            holidays.save(h);
            n++;
        }
        if (!years.existsById(year)) years.save(new HolidayYear(year));
        return n;
    }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.sync.SyncSite site;

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void onStart() { if (site.isOffice()) return; ensure(LocalDate.now().getYear()); ensure(LocalDate.now().getYear() + 1); }
}
