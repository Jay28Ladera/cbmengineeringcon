package com.asmsi.admin_system.service;

import org.apache.poi.ss.usermodel.*;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.*;

/**
 * Reads CBM's performance appraisal workbook: one tab per rater (criteria across, employees down) and an OVERALL tab
 * with the raters' weights for each group of employees.
 */
public final class AppraisalFile {
    private AppraisalFile() {}

    public record Criterion(String name, BigDecimal weight) {}
    /** One employee on a rater's tab. Scores are empty when the row is not filled in. */
    public record Entry(String name, List<BigDecimal> scores, String remarks) {}
    public record Tab(String name, List<Criterion> criteria, List<Entry> entries) {}
    public record Rater(String label, BigDecimal site, BigDecimal office) {}
    /** Names per group; the first block of the OVERALL tab is the site team, the second the office team. */
    public record Overall(String title, List<Rater> raters, List<String> site, List<String> office) {}
    public record Book(List<Tab> tabs, Overall overall) {}

    public static Book read(InputStream in) throws IOException {
        try (Workbook wb = WorkbookFactory.create(in)) {
            List<Tab> tabs = new ArrayList<>(); Overall overall = null;
            for (Sheet s : wb) {
                Tab t = tab(s);
                if (t != null) tabs.add(t); else if (overall == null) overall = overall(s);
            }
            if (tabs.isEmpty()) throw new IllegalArgumentException("No rater's tab was found. The tab needs a row with RATERS WEIGHT, the criteria and TOTAL.");
            return new Book(tabs, overall);
        } catch (IllegalArgumentException e) { throw e;
        } catch (RuntimeException e) { throw new IllegalArgumentException("Couldn't read the Excel file."); }
    }

    private static Tab tab(Sheet s) {
        for (int r = s.getFirstRowNum(); r <= Math.min(s.getLastRowNum(), 15); r++) {
            Row head = s.getRow(r); if (head == null) continue;
            int names = -1, total = -1, remarks = -1; boolean rater = false;
            for (int c = 0; c < head.getLastCellNum(); c++) {
                String v = text(head, c).toUpperCase(Locale.ROOT);
                if (v.equals("RATER")) rater = true; else if (v.equals("RATERS WEIGHT")) names = c;
                else if (v.equals("TOTAL")) total = c; else if (v.startsWith("GENERAL REMARKS")) remarks = c;
            }
            if (!rater || names < 0 || total <= names + 1) continue;
            List<Criterion> criteria = new ArrayList<>(); Row weights = s.getRow(r + 1);
            for (int c = names + 1; c < total; c++) criteria.add(new Criterion(text(head, c), percent(weights == null ? null : number(weights, c))));
            List<Entry> entries = new ArrayList<>(); boolean list = false;
            for (int i = r + 2; i <= s.getLastRowNum(); i++) {
                Row row = s.getRow(i); if (row == null) continue;
                if (!list) { for (int c = 0; c <= names; c++) if (text(row, c).equalsIgnoreCase("EMPLOYEES")) list = true; continue; }
                String name = text(row, names); if (name.isEmpty()) continue;
                List<BigDecimal> scores = new ArrayList<>();
                for (int c = names + 1; c < total; c++) scores.add(number(row, c));
                entries.add(new Entry(name, scores.stream().allMatch(Objects::isNull) ? List.of() : scores, remarks < 0 ? "" : text(row, remarks)));
            }
            return new Tab(s.getSheetName().trim(), criteria, entries);
        }
        return null;
    }

    private static Overall overall(Sheet s) {
        List<List<String>> groups = new ArrayList<>(); List<Map<String, BigDecimal>> weights = new ArrayList<>();
        int names = -1; Row labels = null; List<String> group = null;
        for (int i = s.getFirstRowNum(); i <= s.getLastRowNum(); i++) {
            Row row = s.getRow(i); if (row == null) continue;
            if (labels != null) {
                Map<String, BigDecimal> w = new LinkedHashMap<>();
                for (int c = names + 1; c < labels.getLastCellNum(); c++) {
                    String l = text(labels, c); BigDecimal n = number(row, c);
                    if (!l.isEmpty() && !l.equalsIgnoreCase("RATERS TOTAL") && n != null) w.put(l, percent(n));
                }
                weights.add(w); group = new ArrayList<>(); groups.add(group); labels = null; continue;
            }
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String v = text(row, c).toUpperCase(Locale.ROOT);
                if (v.equals("EMPLOYEES")) { names = c; group = null; }
                else if (v.equals("RATERS TOTAL") && names >= 0) labels = row;
            }
            if (group == null || labels != null) continue;
            String name = text(row, names);
            if (name.toUpperCase(Locale.ROOT).startsWith("CRITERIA")) group = null; else if (!name.isEmpty()) group.add(name);
        }
        if (groups.isEmpty()) return null;
        Map<String, BigDecimal> site = weights.get(0), office = weights.size() > 1 ? weights.get(1) : site;
        List<Rater> raters = new ArrayList<>();
        site.forEach((l, w) -> raters.add(new Rater(l, w, find(office, l))));
        office.forEach((l, w) -> { if (raters.stream().noneMatch(x -> key(x.label()).equals(key(l)))) raters.add(new Rater(l, BigDecimal.ZERO, w)); });
        String t = s.getSheetName().replaceFirst("(?i)^\\s*overall[\\s-]*", "").trim();
        return new Overall(t, raters, groups.get(0), groups.size() > 1 ? groups.get(1) : List.of());
    }

    private static BigDecimal find(Map<String, BigDecimal> m, String label) {
        for (var e : m.entrySet()) if (key(e.getKey()).equals(key(label))) return e.getValue();
        return BigDecimal.ZERO;
    }

    /** The rater a tab belongs to: all words of the tab's name are in the label, with the fewest words left over ("HR" is "HR-Anne", not "HR & F-GM-Joan"). */
    public static int raterOf(String tab, List<String> labels) {
        int best = -1, extra = Integer.MAX_VALUE; Set<String> t = words(tab);
        for (int i = 0; i < labels.size(); i++) {
            Set<String> l = words(labels.get(i));
            if (!t.isEmpty() && l.containsAll(t) && l.size() - t.size() < extra) { best = i; extra = l.size() - t.size(); }
        }
        return best;
    }

    /** Whether "DELA CRUZ, JUAN PEDRO" can be "Juan P. Dela Cruz": 0 = no, higher = more of the first names agree. */
    public static int sameName(String listed, String fullName) {
        String[] p = listed.split(",", 2); Set<String> have = words(fullName), last = words(p[0]);
        if (p.length < 2) return !last.isEmpty() && have.equals(last) ? 9 : 0;
        List<String> first = new ArrayList<>(words(p[1]));
        if (last.isEmpty() || first.isEmpty() || !have.containsAll(last) || !have.contains(first.get(0))) return 0;
        return 1 + (int) first.stream().filter(have::contains).count();
    }

    public static Set<String> words(String s) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toUpperCase(Locale.ROOT).split("[^A-Z0-9]+"))
            if (!w.isEmpty() && !w.equals("JR") && !w.equals("SR")) out.add(w);
        return out;
    }
    public static String key(String s) { return String.join(" ", words(s)); }

    private static BigDecimal percent(BigDecimal n) {
        if (n == null) return BigDecimal.ZERO;
        return (n.compareTo(BigDecimal.ONE) <= 0 ? n.movePointRight(2) : n).setScale(2, RoundingMode.HALF_UP);
    }
    private static String text(Row r, int c) {
        Cell x = r.getCell(c); if (x == null) return "";
        CellType t = x.getCellType() == CellType.FORMULA ? x.getCachedFormulaResultType() : x.getCellType();
        return t == CellType.STRING ? x.getStringCellValue().replace('\u00a0', ' ').replaceAll("\\s+", " ").trim() : "";
    }
    private static BigDecimal number(Row r, int c) {
        Cell x = r.getCell(c); if (x == null) return null;
        CellType t = x.getCellType() == CellType.FORMULA ? x.getCachedFormulaResultType() : x.getCellType();
        if (t == CellType.NUMERIC) return BigDecimal.valueOf(x.getNumericCellValue()).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
        try { return t == CellType.STRING && !x.getStringCellValue().isBlank() ? new BigDecimal(x.getStringCellValue().trim()) : null; } catch (NumberFormatException e) { return null; }
    }
}
