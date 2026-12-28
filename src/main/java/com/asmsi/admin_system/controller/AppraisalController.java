package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.EmployeeRepository;
import com.asmsi.admin_system.repository.UserRepository;
import com.asmsi.admin_system.service.AppraisalService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Performance appraisals. HR sets them up and sees every score under /HR/Evaluations/appraisals (Human Resources access);
 * a rater scores under /Appraisals and sees only what they gave.
 */
@Controller
public class AppraisalController {
    private static final String HR = "/HR/Evaluations/appraisals";
    private final AppraisalService service;
    private final UserRepository users;
    private final EmployeeRepository employees;

    public AppraisalController(AppraisalService service, UserRepository users, EmployeeRepository employees) { this.service = service; this.users = users; this.employees = employees; }

    // ---------- HR ----------
    @PostMapping(HR)
    public String create(@RequestParam(required = false) String title, @RequestParam(required = false) String appraisedOn, @RequestParam(required = false) String purpose, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        LocalDate d; try { d = LocalDate.parse(appraisedOn); } catch (Exception e) { d = LocalDate.now(); }
        try {
            Appraisal a = service.create(title, d.isAfter(LocalDate.now()) ? LocalDate.now() : d, purpose, me);
            ra.addFlashAttribute("success", a.title + " is ready. Set who the raters are, then they can start scoring.");
            return "redirect:" + HR + "/" + a.id;
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:/HR/Evaluations"; }
    }

    @PostMapping(HR + "/upload")
    public String upload(@RequestParam(required = false) Long into, @RequestParam(required = false) String title, @RequestParam("file") MultipartFile file, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        String back = into == null ? "redirect:/HR/Evaluations" : "redirect:" + HR + "/" + into;
        if (file.isEmpty()) { ra.addFlashAttribute("error", "Choose the Excel file first."); return back; }
        try (var in = file.getInputStream()) {
            var r = service.upload(into, title, in, me);
            ra.addFlashAttribute("success", r.scores() + (r.scores() == 1 ? " employee score" : " employee scores") + " read from the file" + (r.kept() > 0 ? "; " + r.kept() + " already in the portal kept as they are" : "") + ".");
            return "redirect:" + HR + "/" + r.appraisal().id;
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("error", e.getMessage()); return back;
        } catch (java.io.IOException e) { ra.addFlashAttribute("error", "Couldn't read the Excel file."); return back; }
    }

    @GetMapping(HR + "/{id}")
    public String overall(@PathVariable Long id, Model model) {
        Appraisal a = service.get(id); var lines = service.lines(a);
        model.addAttribute("a", a); model.addAttribute("lines", lines); model.addAttribute("raters", service.ratersOf(id));
        model.addAttribute("criteria", service.criteria(a));
        model.addAttribute("complete", lines.stream().filter(AppraisalService.Line::complete).count());
        Set<Long> in = new HashSet<>(); lines.forEach(l -> in.add(l.employee().getId()));
        model.addAttribute("others", employees.findByActiveTrue().stream().filter(e -> !in.contains(e.getId())).sorted(Comparator.comparing(e -> e.getFullName().toLowerCase())).toList());
        model.addAttribute("accounts", users.findByIsApprovedTrueOrderByNameAsc());
        model.addAttribute("activePage", "evaluations");
        return "hr-appraisal";
    }

    @PostMapping(HR + "/{id}/raters")
    public String raters(@PathVariable Long id, HttpServletRequest rq, RedirectAttributes ra) {
        List<AppraisalService.RaterForm> rows = new ArrayList<>();
        for (int i = 0; i < 20 && rq.getParameter("label_" + i) != null; i++)
            rows.add(new AppraisalService.RaterForm(number(rq.getParameter("id_" + i)), rq.getParameter("label_" + i), number(rq.getParameter("user_" + i)), rq.getParameter("site_" + i), rq.getParameter("office_" + i)));
        return tell(ra, id, "Raters saved.", () -> service.saveRaters(id, rows));
    }

    @PostMapping(HR + "/{id}/members")
    public String member(@PathVariable Long id, @RequestParam Long employeeId, @RequestParam String group, RedirectAttributes ra) {
        return tell(ra, id, "Employees updated.", () -> service.setMember(id, employeeId, group));
    }

    @PostMapping(HR + "/{id}/finish")
    public String finish(@PathVariable Long id, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        return tell(ra, id, "Finished. The scores are now on the employees' records.", () -> service.finish(id, me));
    }

    @PostMapping(HR + "/{id}/reopen")
    public String reopen(@PathVariable Long id, RedirectAttributes ra) {
        return tell(ra, id, "Reopened. Its scores are off the employees' records until you finish it again.", () -> service.reopen(id));
    }

    @PostMapping(HR + "/{id}/delete")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        try { service.delete(id); } catch (IllegalArgumentException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:" + HR + "/" + id; }
        ra.addFlashAttribute("success", "Appraisal deleted."); return "redirect:/HR/Evaluations";
    }

    @GetMapping(HR + "/{id}/employee/{employeeId}")
    public String form(@PathVariable Long id, @PathVariable Long employeeId, Model model) {
        Appraisal a = service.get(id); var l = service.line(a, employeeId);
        model.addAttribute("a", a); model.addAttribute("l", l); model.addAttribute("parts", service.parts(a, l)); model.addAttribute("purposes", AppraisalService.PURPOSES);
        model.addAttribute("activePage", "evaluations");
        return "hr-appraisal-form";
    }

    /** HR types the scores of a rater who used paper or Excel. */
    @GetMapping(HR + "/{id}/rate/{raterId}/{employeeId}")
    public String encode(@PathVariable Long id, @PathVariable Long raterId, @PathVariable Long employeeId, Model model) {
        AppraisalRater r = service.rater(raterId); if (!r.appraisalId.equals(id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return scorePage(r, employeeId, HR + "/" + id + "/rate/" + raterId, HR + "/" + id, "evaluations", model);
    }
    @PostMapping(HR + "/{id}/rate/{raterId}/{employeeId}")
    public String encode(@PathVariable Long id, @PathVariable Long raterId, @PathVariable Long employeeId, HttpServletRequest rq, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        AppraisalRater r = service.rater(raterId); if (!r.appraisalId.equals(id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return save(r, employeeId, HR + "/" + id + "/rate/" + raterId, HR + "/" + id, rq, me, ra);
    }

    // ---------- raters ----------
    public record Mine(Appraisal appraisal, AppraisalRater rater, List<AppraisalService.Line> lines, long done) {
        public AppraisalService.Cell cell(AppraisalService.Line l) { return AppraisalController.cell(l, rater); }
    }
    private static AppraisalService.Cell cell(AppraisalService.Line l, AppraisalRater r) { return l.cells().stream().filter(c -> c.rater().id.equals(r.id)).findFirst().orElseThrow(); }
    /** Those this rater scores, in the order of the list. */
    private List<AppraisalService.Line> toRate(Appraisal a, AppraisalRater r) { return service.lines(a).stream().filter(l -> cell(l, r).needed()).toList(); }

    @GetMapping("/Appraisals")
    public String mine(@AuthenticationPrincipal User me, Model model) {
        List<Mine> list = new ArrayList<>();
        for (AppraisalRater r : service.mine(me.getId())) {
            Appraisal a = service.get(r.appraisalId); if (!a.isOpen()) continue;
            var ls = toRate(a, r); list.add(new Mine(a, r, ls, ls.stream().filter(l -> cell(l, r).rating() != null).count()));
        }
        model.addAttribute("list", list); model.addAttribute("activePage", "my-appraisals");
        return "appraisals";
    }
    private AppraisalRater own(Long raterId, User me) {
        AppraisalRater r = service.rater(raterId);
        if (me == null || !me.getId().equals(r.userId)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return r;
    }
    @GetMapping("/Appraisals/{raterId}/{employeeId}")
    public String rate(@PathVariable Long raterId, @PathVariable Long employeeId, @AuthenticationPrincipal User me, Model model) {
        return scorePage(own(raterId, me), employeeId, "/Appraisals/" + raterId, "/Appraisals", "my-appraisals", model);
    }
    @PostMapping("/Appraisals/{raterId}/{employeeId}")
    public String rate(@PathVariable Long raterId, @PathVariable Long employeeId, HttpServletRequest rq, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        return save(own(raterId, me), employeeId, "/Appraisals/" + raterId, "/Appraisals", rq, me, ra);
    }

    // ---------- shared ----------
    private String scorePage(AppraisalRater r, Long employeeId, String base, String back, String active, Model model) {
        Appraisal a = service.get(r.appraisalId); var l = service.line(a, employeeId); var c = cell(l, r);
        var queue = toRate(a, r).stream().map(x -> x.employee().getId()).toList(); int at = queue.indexOf(employeeId);
        model.addAttribute("a", a); model.addAttribute("rater", r); model.addAttribute("employee", l.employee()); model.addAttribute("cell", c);
        if (!model.containsAttribute("given")) model.addAttribute("given", AppraisalService.scores(c.rating()).stream().map(BigDecimal::toPlainString).toList());
        if (!model.containsAttribute("remarks")) model.addAttribute("remarks", c.rating() == null ? null : c.rating().remarks);
        model.addAttribute("criteria", service.criteria(a)); model.addAttribute("position", at + 1); model.addAttribute("count", queue.size());
        model.addAttribute("previous", at > 0 ? queue.get(at - 1) : null); model.addAttribute("next", at >= 0 && at + 1 < queue.size() ? queue.get(at + 1) : null);
        model.addAttribute("base", base); model.addAttribute("back", back); model.addAttribute("activePage", active);
        return "appraisal-score";
    }

    private String save(AppraisalRater r, Long employeeId, String base, String back, HttpServletRequest rq, User me, RedirectAttributes ra) {
        Appraisal a = service.get(r.appraisalId); List<BigDecimal> scores = new ArrayList<>(); List<String> typed = new ArrayList<>();
        for (int i = 0; i < service.criteria(a).size(); i++) { String s = rq.getParameter("score_" + i); typed.add(s == null ? "" : s); scores.add(AppraisalService.score(s)); }
        try {
            var v = service.rate(r, employeeId, scores, rq.getParameter("remarks"), me);
            ra.addFlashAttribute("success", service.line(a, employeeId).employee().getFullName() + ": " + v.total.toPlainString() + " of 10 saved.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage()); ra.addFlashAttribute("given", typed); ra.addFlashAttribute("remarks", rq.getParameter("remarks"));
            return "redirect:" + base + "/" + employeeId;
        }
        var queue = toRate(a, r); int at = -1; for (int i = 0; i < queue.size(); i++) if (queue.get(i).employee().getId().equals(employeeId)) at = i;
        // on to the next one without a score
        for (int k = 1; k < queue.size() && at >= 0; k++) { var l = queue.get((at + k) % queue.size()); if (cell(l, r).rating() == null) return "redirect:" + base + "/" + l.employee().getId(); }
        return "redirect:" + back;
    }

    private static Long number(String s) { try { return Long.valueOf(s.trim()); } catch (RuntimeException e) { return null; } }
    private static String tell(RedirectAttributes ra, Long id, String done, Runnable work) {
        try { work.run(); ra.addFlashAttribute("success", done); } catch (IllegalArgumentException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:" + HR + "/" + id;
    }
}
