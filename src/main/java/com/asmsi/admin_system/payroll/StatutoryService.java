package com.asmsi.admin_system.payroll;

import com.asmsi.admin_system.entity.StatutoryRates;
import com.asmsi.admin_system.repository.StatutoryRatesRepository;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

/** Keeps {@link Statutory} in step with the figures typed in Pay rules. */
@Service
public class StatutoryService {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private final StatutoryRatesRepository repo;
    public StatutoryService(StatutoryRatesRepository repo) { this.repo = repo; }

    @EventListener(ApplicationReadyEvent.class)
    public void load() { Statutory.use(repo.findById(1L).map(StatutoryService::toRates).orElse(Statutory.DEFAULTS)); }

    public Optional<StatutoryRates> saved() { return repo.findById(1L); }

    /** Checks and saves the figures. Percentages are as typed (5 = 5%); taxRows are {over, base, percent}. */
    public void save(StatutoryRates r, List<BigDecimal[]> taxRows, String by) {
        for (BigDecimal pct : new BigDecimal[]{r.sssEe, r.sssEr, r.phRate, r.piRate, r.piLowRate})
            if (pct == null || pct.signum() <= 0 || pct.compareTo(HUNDRED) > 0) throw new IllegalArgumentException("Contribution percentages must be above 0 and up to 100.");
        for (BigDecimal v : new BigDecimal[]{r.sssMin, r.sssMax, r.ecLow, r.ecHigh, r.ecThreshold, r.phFloor, r.phCeiling, r.piCap, r.piLow, r.benefitsCeiling})
            if (v == null || v.signum() < 0) throw new IllegalArgumentException("Fill in every amount of the contribution tables (0 or more).");
        if (r.sssMax.compareTo(r.sssMin) < 0 || r.phCeiling.compareTo(r.phFloor) < 0) throw new IllegalArgumentException("A maximum can't be lower than its minimum.");
        List<BigDecimal[]> rows = new ArrayList<>(taxRows);
        rows.sort(Comparator.comparing(a -> a[0]));
        if (rows.isEmpty()) throw new IllegalArgumentException("The tax table needs at least one line.");
        StringBuilder sb = new StringBuilder();
        BigDecimal prev = null;
        for (BigDecimal[] t : rows) {
            if (t[0].signum() < 0 || t[1].signum() < 0 || t[2].signum() < 0 || t[2].compareTo(HUNDRED) > 0) throw new IllegalArgumentException("Check the tax table: amounts can't be negative and percentages go up to 100.");
            if (prev != null && prev.compareTo(t[0]) == 0) throw new IllegalArgumentException("The tax table has two lines for the same income.");
            prev = t[0];
            if (sb.length() > 0) sb.append(';');
            sb.append(t[0].toPlainString()).append('|').append(t[1].toPlainString()).append('|').append(t[2].toPlainString());
        }
        if (sb.length() > 1000) throw new IllegalArgumentException("The tax table has too many lines.");
        r.id = 1L; r.taxTable = sb.toString(); r.updatedBy = by; r.updatedAt = LocalDateTime.now();
        Statutory.Rates x = toRates(r);
        repo.save(r);
        Statutory.use(x);
    }

    /** Back to the figures built into the portal. */
    public void reset() { repo.findById(1L).ifPresent(repo::delete); Statutory.use(Statutory.DEFAULTS); }

    static Statutory.Rates toRates(StatutoryRates r) {
        List<Statutory.Bracket> t = new ArrayList<>();
        for (String l : r.taxTable.split(";")) {
            String[] p = l.split("\\|");
            t.add(new Statutory.Bracket(new BigDecimal(p[0]), new BigDecimal(p[1]), pct(new BigDecimal(p[2]))));
        }
        return new Statutory.Rates(pct(r.sssEe), pct(r.sssEr), r.sssMin, r.sssMax, r.ecLow, r.ecHigh, r.ecThreshold, pct(r.phRate), r.phFloor, r.phCeiling,
                pct(r.piRate), pct(r.piLowRate), r.piCap, r.piLow, r.benefitsCeiling, List.copyOf(t));
    }
    private static BigDecimal pct(BigDecimal v) { return v.divide(HUNDRED, 8, RoundingMode.HALF_UP); }
}
