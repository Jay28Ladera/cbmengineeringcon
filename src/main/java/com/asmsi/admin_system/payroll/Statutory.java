package com.asmsi.admin_system.payroll;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Philippine statutory rates used by payroll (rates in force from January 2025).
 * <ul>
 *   <li><b>SSS</b> (RA 11199): 15% of the monthly salary credit (MSC ₱5,000 – ₱35,000, in ₱500 steps):
 *       employee 5%, employer 10%, plus employer EC ₱10 (MSC below ₱15,000) or ₱30.</li>
 *   <li><b>PhilHealth</b>: 5% of the monthly basic salary (floor ₱10,000, ceiling ₱100,000), shared equally.</li>
 *   <li><b>Pag-IBIG</b>: 2% each of the monthly compensation up to ₱10,000 (employee 1% when ₱1,500 or less).</li>
 *   <li><b>Withholding tax on compensation</b> (TRAIN, 2023 onward): the annual table below, applied per
 *       pay period by annualising the period's taxable pay.</li>
 * </ul>
 * The figures above are the starting values; an administrator can change them in Pay rules
 * (see {@link StatutoryService}). Everything else reads the current ones from here.
 */
public final class Statutory {
    private Statutory() {}

    static final BigDecimal ZERO = BigDecimal.ZERO;
    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** One line of the annual tax table: on income over {@code over}, {@code base} plus {@code rate} of the excess. */
    public record Bracket(BigDecimal over, BigDecimal base, BigDecimal rate) {}

    public record Rates(BigDecimal sssEe, BigDecimal sssEr, BigDecimal sssMin, BigDecimal sssMax, BigDecimal ecLow, BigDecimal ecHigh,
                        BigDecimal ecThreshold, BigDecimal phRate, BigDecimal phFloor, BigDecimal phCeiling, BigDecimal piRate,
                        BigDecimal piLowRate, BigDecimal piCap, BigDecimal piLow, BigDecimal benefitsCeiling, List<Bracket> tax) {
        /** 0.05 → 5, for the Pay rules form. */
        public String percent(BigDecimal v) { return v.movePointRight(2).stripTrailingZeros().toPlainString(); }
        public String plain(BigDecimal v) { return v.stripTrailingZeros().toPlainString(); }
    }

    public static final Rates DEFAULTS = new Rates(new BigDecimal("0.05"), new BigDecimal("0.10"), n(5000), n(35000), n(10), n(30), n(15000),
            new BigDecimal("0.05"), n(10000), n(100000), new BigDecimal("0.02"), new BigDecimal("0.01"), n(10000), n(1500), n(90000),
            List.of(new Bracket(n(0), n(0), ZERO), new Bracket(n(250_000), n(0), new BigDecimal("0.15")),
                    new Bracket(n(400_000), n(22_500), new BigDecimal("0.20")), new Bracket(n(800_000), n(102_500), new BigDecimal("0.25")),
                    new Bracket(n(2_000_000), n(402_500), new BigDecimal("0.30")), new Bracket(n(8_000_000), n(2_202_500), new BigDecimal("0.35"))));

    private static volatile Rates current = DEFAULTS;
    public static Rates rates() { return current; }
    static void use(Rates r) { current = r; }
    private static BigDecimal n(long v) { return BigDecimal.valueOf(v); }

    /** Yearly ceiling of non-taxable 13th month pay and other benefits. */
    public static BigDecimal benefitsCeiling() { return current.benefitsCeiling(); }

    /** Employee and employer share of one contribution (employer share includes EC for SSS). */
    public record Share(BigDecimal ee, BigDecimal er, BigDecimal ec) {
        public BigDecimal getEmployerTotal() { return er.add(ec); }
    }

    // ---------------------------------------------------------------- contribution tables (monthly)

    /** SSS monthly salary credit for a monthly compensation. */
    public static BigDecimal sssMsc(BigDecimal monthly) {
        if (monthly == null || monthly.signum() <= 0) return ZERO;
        BigDecimal msc = monthly.divide(BigDecimal.valueOf(500), 0, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(500));
        return msc.max(current.sssMin()).min(current.sssMax());
    }

    public static Share sss(BigDecimal monthly) {
        BigDecimal msc = sssMsc(monthly);
        if (msc.signum() == 0) return new Share(ZERO, ZERO, ZERO);
        return new Share(m(msc.multiply(current.sssEe())), m(msc.multiply(current.sssEr())), msc.compareTo(current.ecThreshold()) < 0 ? current.ecLow() : current.ecHigh());
    }

    public static Share philhealth(BigDecimal monthly) {
        if (monthly == null || monthly.signum() <= 0) return new Share(ZERO, ZERO, ZERO);
        BigDecimal base = monthly.max(current.phFloor()).min(current.phCeiling());
        BigDecimal half = m(base.multiply(current.phRate()).divide(BigDecimal.valueOf(2), 6, RoundingMode.HALF_UP));
        return new Share(half, half, ZERO);
    }

    public static Share pagibig(BigDecimal monthly) {
        if (monthly == null || monthly.signum() <= 0) return new Share(ZERO, ZERO, ZERO);
        BigDecimal base = monthly.min(current.piCap());
        BigDecimal ee = m(base.multiply(monthly.compareTo(current.piLow()) <= 0 ? current.piLowRate() : current.piRate()));
        return new Share(ee, m(base.multiply(current.piRate())), ZERO);
    }

    /**
     * Employer share that goes with an employee deduction actually taken (which may have been typed in
     * by hand). {@code fraction} is the part of the month this cut-off carries: 1, or 0.5 when the
     * contribution is split over both cut-offs.
     */
    public static Share employerFor(String kind, BigDecimal ee, BigDecimal fraction) {
        if (ee == null || ee.signum() <= 0) return new Share(ZERO, ZERO, ZERO);
        if (fraction == null || fraction.signum() <= 0) fraction = BigDecimal.ONE;
        switch (kind) {
            case "SSS": {
                BigDecimal mscPart = ee.divide(current.sssEe(), 6, RoundingMode.HALF_UP);
                BigDecimal fullMsc = mscPart.divide(fraction, 6, RoundingMode.HALF_UP);
                BigDecimal ec = (fullMsc.compareTo(current.ecThreshold()) < 0 ? current.ecLow() : current.ecHigh()).multiply(fraction);
                return new Share(ee, m(mscPart.multiply(current.sssEr())), m(ec));
            }
            case "PHILHEALTH": return new Share(ee, ee, ZERO);
            case "PAGIBIG": {
                // 1% employee rate only applies at ₱1,500 a month or less (₱15); the employer always pays 2%.
                BigDecimal fullEe = ee.divide(fraction, 6, RoundingMode.HALF_UP);
                return new Share(ee, fullEe.compareTo(current.piLow().multiply(current.piLowRate())) <= 0 ? m(ee.multiply(current.piRate()).divide(current.piLowRate(), 6, RoundingMode.HALF_UP)) : ee, ZERO);
            }
            default: return new Share(ee, ZERO, ZERO);
        }
    }

    // ---------------------------------------------------------------- withholding tax on compensation

    /** Annual income tax on compensation (the annual table in Pay rules). */
    public static BigDecimal annualTax(BigDecimal taxable) {
        if (taxable == null || taxable.signum() <= 0) return ZERO;
        BigDecimal tax = ZERO;
        for (Bracket b : current.tax()) {
            if (taxable.compareTo(b.over()) <= 0) break; // lines go from the lowest income up
            tax = b.base().add(taxable.subtract(b.over()).multiply(b.rate()));
        }
        return m(tax);
    }

    /** Tax to withhold on one pay period's taxable pay, with {@code periodsPerYear} periods (24 = semi-monthly). */
    public static BigDecimal periodTax(BigDecimal taxable, int periodsPerYear) {
        if (taxable == null || taxable.signum() <= 0) return ZERO;
        BigDecimal n = BigDecimal.valueOf(periodsPerYear);
        return m(annualTax(taxable.multiply(n)).divide(n, 6, RoundingMode.HALF_UP));
    }

    public static BigDecimal m(BigDecimal v) { return (v == null ? ZERO : v).setScale(2, RoundingMode.HALF_UP); }
}
