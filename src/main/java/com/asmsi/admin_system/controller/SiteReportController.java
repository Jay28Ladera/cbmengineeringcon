package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.inventory.Lookups;
import com.asmsi.admin_system.service.AuthUtil;
import com.asmsi.admin_system.service.SiteReportService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Site reports with photos: posted from a job order, followed by management on one page. */
@Controller
@RequestMapping("/JobOrders")
public class SiteReportController {

    /** A job still being worked on with no report for this many days is listed as quiet. */
    static final int QUIET_DAYS = 3;

    private final SiteReportService reports;
    private final Lookups lookups;
    private final AuthUtil auth;

    public SiteReportController(SiteReportService reports, Lookups lookups, AuthUtil auth) {
        this.reports = reports; this.lookups = lookups; this.auth = auth;
    }

    @PostMapping("/{id}/reports")
    public String post(@PathVariable Long id, @RequestParam(required = false) String reportDate, @RequestParam(required = false) String workDone,
                       @RequestParam(required = false) String progressPct, @RequestParam(required = false) String manpower,
                       @RequestParam(required = false) String issues, @RequestParam(required = false) String nextPlan,
                       @RequestParam(name = "photos", required = false) List<MultipartFile> photos, RedirectAttributes ra) throws IOException {
        try {
            var r = reports.post(id, date(reportDate), workDone, number(progressPct, "Progress"), number(manpower, "Manpower"), issues, nextPlan, photos, auth.getCurrentUser());
            long n = photos.stream().filter(p -> p != null && !p.isEmpty()).count();
            ra.addFlashAttribute("success", "Site report posted with " + n + (n == 1 ? " photo." : " photos."));
            ra.addFlashAttribute("postedReport", r.id);
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("error", e.getMessage());
            ra.addFlashAttribute("reportDraft", Map.of("workDone", workDone == null ? "" : workDone, "issues", issues == null ? "" : issues,
                    "nextPlan", nextPlan == null ? "" : nextPlan, "progressPct", progressPct == null ? "" : progressPct, "manpower", manpower == null ? "" : manpower));
        }
        return "redirect:/JobOrders/" + id + "#site-reports";
    }

    @PostMapping("/reports/{rid}/delete")
    public String delete(@PathVariable Long rid, @RequestParam(required = false) String back, RedirectAttributes ra) {
        Long job = null;
        try {
            var r = reports.delete(rid, auth.getCurrentUser());
            job = r.jobOrderId;
            ra.addFlashAttribute("success", "Site report of " + r.reportDate + " deleted.");
        } catch (IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
        if ("feed".equals(back) || job == null) return "redirect:/JobOrders/SiteReports";
        return "redirect:/JobOrders/" + job + "#site-reports";
    }

    public record Quiet(Lookups.JobRef job, LocalDate last, Long days) {}

    @GetMapping("/SiteReports")
    public String feed(@RequestParam(required = false) Long job, @RequestParam(required = false) String from, @RequestParam(required = false) String to,
                       @RequestParam(required = false) String issues, Model model) {
        LocalDate today = LocalDate.now();
        LocalDate t = Optional.ofNullable(dateOrNull(to)).orElse(today);
        LocalDate f = Optional.ofNullable(dateOrNull(from)).orElse(t.minusDays(13));
        if (f.isAfter(t)) { LocalDate x = f; f = t; t = x; }
        boolean issuesOnly = "1".equals(issues) || "on".equals(issues) || "true".equals(issues);
        var jobs = lookups.jobOrders();
        Map<Long, Lookups.JobRef> jobMap = new HashMap<>();
        jobs.forEach(j -> jobMap.put(j.id(), j));
        var entries = reports.feed(job, f, t, issuesOnly, 150);

        Map<Long, LocalDate> last = reports.lastDates();
        List<Quiet> quiet = new ArrayList<>();
        for (var j : jobs) {
            if (!"IN_PROGRESS".equals(j.status())) continue;
            LocalDate l = last.get(j.id());
            if (l == null || ChronoUnit.DAYS.between(l, today) >= QUIET_DAYS) quiet.add(new Quiet(j, l, l == null ? null : ChronoUnit.DAYS.between(l, today)));
        }
        quiet.sort(Comparator.comparing((Quiet q) -> q.last() == null ? LocalDate.MIN : q.last()));

        model.addAttribute("entries", entries);
        model.addAttribute("jobMap", jobMap);
        model.addAttribute("jobs", jobs);
        model.addAttribute("quiet", quiet);
        model.addAttribute("quietDays", QUIET_DAYS);
        model.addAttribute("photoTotal", entries.stream().mapToInt(SiteReportService.Entry::getPhotoCount).sum());
        model.addAttribute("jobsReporting", entries.stream().map(e -> e.report().jobOrderId).distinct().count());
        model.addAttribute("withIssues", entries.stream().filter(e -> e.report().hasIssues()).count());
        model.addAttribute("fJob", job);
        model.addAttribute("fFrom", f);
        model.addAttribute("fTo", t);
        model.addAttribute("fIssues", issuesOnly);
        model.addAttribute("me", auth.getCurrentUser());
        model.addAttribute("activePage", "site-reports");
        return "site-reports";
    }

    private static LocalDate dateOrNull(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()); } catch (DateTimeParseException e) { return null; }
    }
    private static LocalDate date(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()); } catch (DateTimeParseException e) { throw new IllegalArgumentException("Check the report date."); }
    }
    private static Integer number(String s, String what) {
        if (s == null || s.isBlank()) return null;
        try { return (int) Math.round(Double.parseDouble(s.trim().replace("%", "").replace(",", ""))); }
        catch (NumberFormatException e) { throw new IllegalArgumentException(what + " must be a number."); }
    }
}
