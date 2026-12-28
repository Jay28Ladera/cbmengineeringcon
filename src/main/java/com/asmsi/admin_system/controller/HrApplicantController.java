package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.service.AttachmentService;
import com.asmsi.admin_system.service.Pager;
import com.asmsi.admin_system.website.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDateTime;
import java.util.*;

/** HR › Applicants: people who applied on the website. */
@Controller
@RequestMapping("/HR/Applicants")
public class HrApplicantController {
    public static final Map<String, String> STATUSES = new LinkedHashMap<>();
    static {
        STATUSES.put("NEW", "New"); STATUSES.put("REVIEW", "Under review"); STATUSES.put("INTERVIEW", "For interview");
        STATUSES.put("HIRED", "Hired"); STATUSES.put("DECLINED", "Not selected");
    }
    private final JobApplicationRepository applications;
    private final AttachmentService files;

    public HrApplicantController(JobApplicationRepository applications, AttachmentService files) { this.applications = applications; this.files = files; }

    @GetMapping
    @Transactional(readOnly = true)
    public String list(@RequestParam(required = false) String status, @RequestParam(required = false) String q, @RequestParam(required = false) String page,
                       HttpServletRequest request, Model model) {
        String st = status != null && STATUSES.containsKey(status) ? status : "";
        String like = "%" + (q == null ? "" : q.trim().toLowerCase(Locale.ROOT)) + "%";
        var loaded = Pager.load(page, Sort.by(Sort.Direction.DESC, "id"), p -> applications.search(st, like, p));
        model.addAttribute("pager", Pager.of(request, loaded));
        model.addAttribute("rows", loaded.getContent());
        model.addAttribute("files", files.counts("APPLICANT", loaded.getContent().stream().map(a -> a.id).toList()));
        model.addAttribute("statuses", STATUSES);
        model.addAttribute("status", st);
        model.addAttribute("q", q == null ? "" : q.trim());
        model.addAttribute("fresh", applications.countByStatus("NEW"));
        model.addAttribute("activePage", "applicants");
        return "hr-applicants";
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public String view(@PathVariable Long id, Model model) {
        model.addAttribute("a", applications.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("statuses", STATUSES);
        model.addAttribute("activePage", "applicants");
        return "hr-applicant";
    }

    @PostMapping("/{id}")
    @Transactional
    public String save(@PathVariable Long id, @RequestParam String status, @RequestParam(required = false) String notes, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        applications.findById(id).ifPresent(a -> {
            if (!STATUSES.containsKey(status)) return;
            a.status = status; a.notes = notes == null || notes.isBlank() ? null : notes.trim().substring(0, Math.min(1500, notes.trim().length()));
            a.updatedBy = me == null ? null : me.getName(); a.updatedAt = LocalDateTime.now();
            applications.save(a);
            ra.addFlashAttribute("success", a.fullName + " is now: " + STATUSES.get(status) + ".");
        });
        return "redirect:/HR/Applicants/" + id;
    }

    @PostMapping("/{id}/delete")
    @Transactional
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        applications.findById(id).ifPresent(a -> {
            files.removeAll(AttachmentService.Owner.APPLICANT, id);
            applications.delete(a);
            ra.addFlashAttribute("success", "Removed the application of " + a.fullName + " and its files.");
        });
        return "redirect:/HR/Applicants";
    }
}
