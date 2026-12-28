package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.AccessModule;
import com.asmsi.admin_system.entity.JobIssue;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.inventory.Lookups;
import com.asmsi.admin_system.repository.JobIssueRepository;
import com.asmsi.admin_system.service.AccessService;
import com.asmsi.admin_system.service.AttachmentService;
import com.asmsi.admin_system.service.AuthUtil;
import com.asmsi.admin_system.service.NoticeService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * Problem reports. Everyone signed in can report one and follow their own; people with Implementation access
 * (and administrators) see and resolve all of them, here and on the job order.
 */
@Controller
@RequestMapping("/Issues")
public class JobIssueController {

    static final Set<String> CATEGORIES = Set.of("SAFETY", "MATERIAL", "MANPOWER", "CLIENT", "QUALITY", "PORTAL", "OTHER");

    private final JobIssueRepository issues;
    private final Lookups lookups;
    private final AttachmentService files;
    private final AccessService access;
    private final AuthUtil auth;
    private final NoticeService notices;

    public JobIssueController(JobIssueRepository issues, Lookups lookups, AttachmentService files, AccessService access, AuthUtil auth, NoticeService notices) {
        this.issues = issues; this.lookups = lookups; this.files = files; this.access = access; this.auth = auth; this.notices = notices;
    }

    private boolean handles(User u) { return access.forUser(u).can(AccessModule.IMPLEMENTATION); }

    @GetMapping
    @Transactional(readOnly = true)
    public String list(@RequestParam(defaultValue = "open") String show, @RequestParam(required = false) Long job, Model model) {
        User me = auth.getCurrentUser();
        boolean all = handles(me);
        var rows = (all ? issues.findAllByOrderByIdDesc() : issues.findByReportedByIdOrderByIdDesc(me.getId())).stream()
                .filter(i -> "all".equals(show) || i.isOpen()).filter(i -> job == null || job.equals(i.jobOrderId)).limit(300).toList();
        model.addAttribute("rows", rows);
        model.addAttribute("photos", files.counts("ISSUE", rows.stream().map(i -> i.id).toList()));
        model.addAttribute("show", show);
        model.addAttribute("handles", all);
        model.addAttribute("jobMap", lookups.jobMap());
        model.addAttribute("activePage", "issues");
        return "issues";
    }

    @GetMapping("/new")
    public String form(@RequestParam(required = false) Long job, @RequestParam(required = false) String kind, Model model) {
        model.addAttribute("kind", kind != null && CATEGORIES.contains(kind) ? kind : "OTHER");
        model.addAttribute("jobs", lookups.openJobOrders());
        model.addAttribute("jobId", job);
        model.addAttribute("activePage", "issues");
        return "issue-form";
    }

    @PostMapping
    public String save(@RequestParam(required = false) Long jobOrderId, @RequestParam String title, @RequestParam String details,
                       @RequestParam(defaultValue = "OTHER") String category, @RequestParam(defaultValue = "false") boolean urgent,
                       @RequestParam(name = "files", required = false) List<MultipartFile> uploads, RedirectAttributes ra) throws IOException {
        User me = auth.getCurrentUser();
        try {
            if (title.isBlank() || details.isBlank()) throw new IllegalArgumentException("Say what the problem is and what happened.");
            var job = jobOrderId == null ? null : lookups.jobMap().get(jobOrderId);
            if (jobOrderId != null && job == null) throw new IllegalArgumentException("That job order no longer exists.");
            boolean any = files.check(uploads, false, null);
            JobIssue i = new JobIssue();
            i.jobOrderId = jobOrderId; i.title = cut(title, 200); i.details = cut(details, 3000); i.urgent = urgent;
            i.category = CATEGORIES.contains(category) ? category : "OTHER";
            i.reportedBy = me.getName(); i.reportedById = me.getId();
            issues.save(i);
            if (any) files.addOwn(AttachmentService.Owner.ISSUE, i.id, uploads, "Photo", me);
            String t = (urgent ? "Urgent problem: " : "Problem reported: ") + i.title;
            String body = me.getName() + (job == null ? "" : " · " + job.label());
            if ("PORTAL".equals(i.category)) notices.toAdmins("INFO", t, body, "/Issues/" + i.id);
            else notices.toModule(AccessModule.IMPLEMENTATION, me, "INFO", t, body, "/Issues/" + i.id);
            ra.addFlashAttribute("success", "Reported. The people who handle it were notified.");
            return "redirect:/Issues/" + i.id;
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage());
            ra.addFlashAttribute("draftTitle", title); ra.addFlashAttribute("draftDetails", details);
            return "redirect:/Issues/new" + (jobOrderId == null ? "" : "?job=" + jobOrderId);
        }
    }

    private JobIssue find(Long id) {
        JobIssue i = issues.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        User me = auth.getCurrentUser();
        if (!me.getId().equals(i.reportedById) && !handles(me)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return i;
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public String view(@PathVariable Long id, Model model) {
        JobIssue i = find(id);
        model.addAttribute("i", i);
        model.addAttribute("job", i.jobOrderId == null ? null : lookups.jobMap().get(i.jobOrderId));
        model.addAttribute("photos", files.list("ISSUE", id));
        model.addAttribute("handles", handles(auth.getCurrentUser()));
        model.addAttribute("activePage", "issues");
        return "issue";
    }

    /** A photo of a report, for whoever may see the report. */
    @GetMapping("/{id}/files/{file}")
    public org.springframework.http.ResponseEntity<byte[]> file(@PathVariable Long id, @PathVariable Long file) {
        find(id);
        if (files.list("ISSUE", id).stream().noneMatch(a -> a.id.equals(file))) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return AttachmentController.send(files.openChecked(file).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }

    @PostMapping("/{id}/{action}")
    @Transactional
    public String act(@PathVariable Long id, @PathVariable String action, @RequestParam(required = false) String resolution, RedirectAttributes ra) {
        JobIssue i = find(id);
        User me = auth.getCurrentUser();
        if (!handles(me)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your access does not include Implementation.");
        switch (action) {
            case "resolve" -> {
                if (resolution == null || resolution.isBlank()) { ra.addFlashAttribute("error", "Write what was done about it."); break; }
                i.status = "RESOLVED"; i.resolution = cut(resolution, 2000); i.resolvedBy = me.getName(); i.resolvedAt = LocalDateTime.now();
                issues.save(i);
                if (!me.getId().equals(i.reportedById)) notices.add(i.reportedById, "DECISION", "Resolved: " + i.title, me.getName(), "/Issues/" + i.id);
                ra.addFlashAttribute("success", "Marked as resolved.");
            }
            case "reopen" -> { i.status = "OPEN"; i.resolvedBy = null; i.resolvedAt = null; issues.save(i); ra.addFlashAttribute("success", "Reopened."); }
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return "redirect:/Issues/" + id;
    }

    private static String cut(String s, int n) { String t = s.trim(); return t.length() <= n ? t : t.substring(0, n); }
}
