package com.asmsi.admin_system.pos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Component;

/** Formats amounts and quantities for the POS pages, e.g. ${@posFmt.m(x)}; also reads form values. */
@Component("posFmt")
public class PosFmt {
    public String m(BigDecimal v) { return v == null ? "0.00" : String.format(Locale.ENGLISH, "%,.2f", v); }
    public String p(BigDecimal v) { return v != null && v.signum() < 0 ? "-₱" + m(v.negate()) : "₱" + m(v); }
    public String q(BigDecimal v) { return v == null ? "0" : v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString(); }
    public String method(String m) { return PosMethod.label(m); }

    static BigDecimal r2(BigDecimal v) { return v == null ? BigDecimal.ZERO.setScale(2) : v.setScale(2, RoundingMode.HALF_UP); }
    static boolean blank(String s) { return s == null || s.isBlank(); }
    static String cut(String s, int n) { if (blank(s)) return null; s = s.trim(); return s.length() <= n ? s : s.substring(0, n); }
    static BigDecimal num(String s) {
        if (blank(s)) return null;
        try { BigDecimal v = new BigDecimal(s.replace(",", "").replace("₱", "").trim()); return v.abs().compareTo(new BigDecimal("99999999")) > 0 || v.scale() > 8 || v.scale() < -8 ? null : v; }
        catch (NumberFormatException e) { return null; }
    }
    static Long id(String s) { try { return blank(s) ? null : Long.valueOf(s.trim()); } catch (NumberFormatException e) { return null; } }
    static LocalDate date(String s) { try { return blank(s) ? null : LocalDate.parse(s.trim()); } catch (RuntimeException e) { return null; } }
    /** Every value of a repeated field. A List parameter would split a single "1,000" at the comma. */
    static List<String> all(jakarta.servlet.http.HttpServletRequest r, String name) { String[] v = r.getParameterValues(name); return v == null ? List.of() : List.of(v); }
    static String at(List<String> l, int i) { return l == null || i >= l.size() ? null : l.get(i); }
}
