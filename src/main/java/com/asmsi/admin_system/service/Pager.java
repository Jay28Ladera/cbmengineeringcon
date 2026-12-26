package com.asmsi.admin_system.service;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * One page of a long list, for the pager under it (fragments/pager.html).
 * Links keep the other query parameters (filters, search) and change only "page".
 */
public record Pager(int page, int size, long total, String base, String param) {

    public static final int SIZE = 50;

    /** The page asked for in the address, from 1. */
    public static int page(String p) {
        try { return Math.max(1, Integer.parseInt(p == null ? "1" : p.trim())); } catch (NumberFormatException e) { return 1; }
    }

    /** A pager for this request; a page past the end is moved back to the last page. */
    public static Pager of(HttpServletRequest request, String page, long total) { return of(request, page, total, SIZE); }

    /** Loads the page asked for with one query; a page past the end loads the last page instead. */
    public static <T> org.springframework.data.domain.Page<T> load(String page, Sort sort, java.util.function.Function<Pageable, org.springframework.data.domain.Page<T>> query) {
        int p = page(page);
        var r = query.apply(PageRequest.of(p - 1, SIZE, sort));
        if (r.getContent().isEmpty() && p > 1 && r.getTotalElements() > 0) r = query.apply(PageRequest.of(r.getTotalPages() - 1, SIZE, sort));
        return r;
    }

    /** A pager for a page that was loaded. */
    public static Pager of(HttpServletRequest request, org.springframework.data.domain.Page<?> loaded) {
        return of(request, String.valueOf(loaded.getNumber() + 1), loaded.getTotalElements(), loaded.getSize());
    }

    public static Pager of(HttpServletRequest request, String page, long total, int size) { return of(request, "page", page, total, size); }

    /** For a second list on the same page, paged by its own parameter (e.g. "openPage"). */
    public static Pager of(HttpServletRequest request, String param, String page, long total, int size) {
        int pages = (int) Math.max(1, (total + size - 1) / size);
        int p = Math.min(page(page), pages);
        StringBuilder q = new StringBuilder();
        request.getParameterMap().forEach((k, vs) -> {
            if (k.equals(param) || k.startsWith("_")) return;
            for (String v : vs) {
                if (v == null || v.isEmpty()) continue;
                q.append(q.isEmpty() ? "?" : "&").append(enc(k)).append('=').append(enc(v));
            }
        });
        return new Pager(p, size, total, request.getRequestURI().substring(request.getContextPath().length()) + q, param);
    }

    public Pageable pageable(Sort sort) { return PageRequest.of(page - 1, size, sort); }
    public Pageable pageable() { return PageRequest.of(page - 1, size); }
    public int offset() { return (page - 1) * size; }

    public int getPages() { return (int) Math.max(1, (total + size - 1) / size); }
    public long getFrom() { return total == 0 ? 0 : (long) (page - 1) * size + 1; }
    public long getTo() { return Math.min(total, (long) page * size); }
    public boolean isHasPrev() { return page > 1; }
    public boolean isHasNext() { return page < getPages(); }
    public boolean isNeeded() { return total > size; }

    /** Page numbers to show: first, last and two either side of this one; 0 marks a gap. */
    public List<Integer> getWindow() {
        List<Integer> w = new ArrayList<>();
        int last = getPages();
        for (int i = 1; i <= last; i++) {
            if (i == 1 || i == last || Math.abs(i - page) <= 2) w.add(i);
            else if (!w.isEmpty() && w.get(w.size() - 1) != 0) w.add(0);
        }
        return w;
    }

    public String href(int n) { return base + (base.contains("?") ? "&" : "?") + param + "=" + n; }

    /** This page of a list already in memory (for lists whose totals need every row anyway). */
    public <T> List<T> slice(List<T> all) {
        int from = Math.min(all.size(), offset());
        return all.subList(from, Math.min(all.size(), from + size));
    }

    /** A search box value as a lower-case "%text%" pattern for a query, or null when empty. */
    public static String like(String q) {
        if (q == null || q.isBlank()) return null;
        String t = q.trim().toLowerCase(java.util.Locale.ROOT);
        return "%" + (t.length() > 100 ? t.substring(0, 100) : t) + "%";
    }

    /** Rows loaded by id, put back in the order of the page's ids. */
    public static <T> List<T> inOrder(List<Long> ids, java.util.Collection<T> rows, java.util.function.Function<T, Long> id) {
        java.util.Map<Long, T> m = new java.util.HashMap<>();
        for (T r : rows) m.putIfAbsent(id.apply(r), r);
        List<T> out = new ArrayList<>();
        for (Long i : ids) { T r = m.get(i); if (r != null) out.add(r); }
        return out;
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
