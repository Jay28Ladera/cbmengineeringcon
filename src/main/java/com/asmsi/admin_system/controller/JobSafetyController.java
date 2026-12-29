package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.admin.SettingsService;
import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.*;
import com.asmsi.admin_system.service.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.time.LocalDate;
import java.util.*;

/** Safety on a job order: toolbox meetings and inspections. Under /JobOrders, so it follows the Implementation access. */
@Controller
@RequestMapping("/JobOrders")
public class JobSafetyController {

    /** While the work is going on, an inspection older than this shows as due. */
    static final int INSPECT_EVERY_DAYS = 7;
    static boolean due(String jobStatus, LocalDate inspected) {
        return "IN_PROGRESS".equals(jobStatus) && (inspected == null || inspected.isBefore(LocalDate.now().minusDays(INSPECT_EVERY_DAYS)));
    }

    static final List<String> TOPICS = List.of("Wearing the right PPE", "Working at height", "Scaffolds and ladders", "Electrical safety, lockout and tagout", "Hot work and fire safety",
            "Handling refrigerant and gas cylinders", "Lifting and carrying", "Power tools", "Heat and drinking water", "Housekeeping", "What to do in an emergency");

    private final SafetyRecordRepository records;
    private final JobOrderRepository jobOrders;
    private final JobIssueRepository issues;
    private final AttachmentService files;
    private final SettingsService settings;
    private final NoticeService notices;
    private final AuthUtil auth;

    public JobSafetyController(SafetyRecordRepository records, JobOrderRepository jobOrders, JobIssueRepository issues, AttachmentService files,
                               SettingsService settings, NoticeService notices, AuthUtil auth) {
        this.records = records; this.jobOrders = jobOrders; this.issues = issues; this.files = files;
        this.settings = settings; this.notices = notices; this.auth = auth;
    }

    private JobOrder job(Long id) { return jobOrders.findWithDetailsById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job order not found")); }
    private SafetyRecord find(Long id) { return records.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)); }

    static boolean closed(JobOrder j) { return "COMPLETED".equals(j.getStatus()) || "CANCELLED".equals(j.getStatus()); }

    /** j is null for a general meeting. */
    private static SafetyRecord start(JobOrder j, String kind, LocalDate on, String notes, User me) {
        if (j != null && closed(j)) throw new IllegalArgumentException("This job order is already closed.");
        if (on == null || on.isAfter(LocalDate.now())) throw new IllegalArgumentException("Enter the date. It can't be after today.");
        SafetyRecord r = new SafetyRecord();
        r.jobOrderId = j == null ? SafetyRecord.GENERAL : j.getId(); r.kind = kind; r.heldOn = on; r.notes = cut(notes, 2000);
        r.recordedBy = me.getName(); r.recordedById = me.getId();
        return r;
    }

    @PostMapping("/{id}/safety/toolbox")
    @Transactional
    public String toolbox(@PathVariable Long id, @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate heldOn,
                          @RequestParam(required = false) String topic, @RequestParam(required = false) String others, @RequestParam(required = false) String notes,
                          @RequestParam(name = "files", required = false) List<MultipartFile> uploads, HttpServletRequest request, RedirectAttributes ra) throws IOException {
        saveToolbox(job(id), heldOn, topic, others, notes, uploads, request, ra);
        return "redirect:/JobOrders/" + id + "#safety";
    }

    /** A general toolbox meeting, not for one job order. From Safety > Toolbox Meetings. */
    @PostMapping("/safety/toolbox")
    @Transactional
    public String generalToolbox(@RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate heldOn,
                                 @RequestParam(required = false) String topic, @RequestParam(required = false) String others, @RequestParam(required = false) String notes,
                                 @RequestParam(name = "files", required = false) List<MultipartFile> uploads, HttpServletRequest request, RedirectAttributes ra) throws IOException {
        saveToolbox(null, heldOn, topic, others, notes, uploads, request, ra);
        return "redirect:/Safety/Toolbox";
    }

    private void saveToolbox(JobOrder j, LocalDate heldOn, String topic, String others, String notes, List<MultipartFile> uploads, HttpServletRequest request, RedirectAttributes ra) throws IOException {
        User me = auth.getCurrentUser();
        try {
            SafetyRecord r = start(j, "TOOLBOX", heldOn, notes, me);
            r.topic = cut(topic, 200);
            if (r.topic == null) throw new IllegalArgumentException("Enter what the toolbox meeting was about.");
            // names are read as sent: some hold a comma
            Set<String> people = new LinkedHashSet<>();
            String[] ticked = request.getParameterValues("people");
            if (ticked != null) for (String p : ticked) if (!p.isBlank()) people.add(line(p));
            if (others != null) others.lines().map(JobSafetyController::line).filter(s -> !s.isEmpty()).forEach(people::add);
            if (people.isEmpty()) throw new IllegalArgumentException("Tick or type who attended.");
            r.attendees = cut(String.join("\n", people), 8000);
            boolean any = files.check(uploads, false, null);
            records.save(r);
            if (any) files.addOwn(AttachmentService.Owner.SAFETY, r.id, uploads, "Photo", me);
            ra.addFlashAttribute("success", "Toolbox meeting saved, " + people.size() + (people.size() == 1 ? " person" : " people") + " attended.");
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("error", e.getMessage()); }
    }

    @GetMapping("/{id}/safety/inspect")
    public String form(@PathVariable Long id, Model model) {
        model.addAttribute("jobOrder", job(id));
        model.addAttribute("items", settings.app().safetyItems());
        model.addAttribute("today", LocalDate.now());
        if (!model.containsAttribute("draft")) model.addAttribute("draft", Map.of());
        model.addAttribute("activePage", "safety-inspections");
        return "safety-inspection";
    }

    /** Each item is answered: item (repeated, in order), r0, r1 … (OK, BAD, NA), f0 … what to fix, u0 … urgent. */
    @PostMapping("/{id}/safety/inspect")
    @Transactional
    public String inspect(@PathVariable Long id, @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate heldOn,
                          @RequestParam(required = false) String notes, @RequestParam(name = "files", required = false) List<MultipartFile> uploads,
                          HttpServletRequest request, RedirectAttributes ra) throws IOException {
        User me = auth.getCurrentUser();
        try {
            JobOrder j = job(id);
            SafetyRecord r = start(j, "INSPECTION", heldOn, notes, me);
            String[] items = request.getParameterValues("item");
            if (items == null || items.length == 0 || items.length > 60) throw new IllegalArgumentException("The checklist is empty. It is set in Admin › Settings › Defaults.");
            StringBuilder results = new StringBuilder();
            List<JobIssue> found = new ArrayList<>();
            boolean anyOk = false;
            for (int i = 0; i < items.length; i++) {
                String item = cut(line(items[i]), 180), a = request.getParameter("r" + i), fix = request.getParameter("f" + i);
                if (item == null) continue;
                if (a == null || !List.of("OK", "BAD", "NA").contains(a)) throw new IllegalArgumentException("Answer every item. Missing: " + item + ".");
                boolean bad = "BAD".equals(a);
                String what = bad ? cut(line(fix), 300) : null;
                if (bad && what == null) throw new IllegalArgumentException("Write what is unsafe and how to fix it: " + item + ".");
                anyOk |= !"NA".equals(a);
                results.append(a).append('\t').append(item).append('\t').append(what == null ? "" : what).append('\n');
                if (!bad) continue;
                JobIssue x = new JobIssue();
                x.jobOrderId = id; x.category = "SAFETY"; x.title = "Not OK: " + item; x.details = what + "\n\nFound in the safety inspection of " + r.heldOn.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)) + ".";
                x.urgent = request.getParameter("u" + i) != null; x.reportedBy = me.getName(); x.reportedById = me.getId();
                found.add(x);
            }
            if (!anyOk) throw new IllegalArgumentException("Every item is marked not applicable.");
            boolean any = files.check(uploads, false, null);
            r.results = results.toString(); r.unsafeCount = found.size();
            records.save(r);
            issues.saveAll(found);
            if (any) files.addOwn(AttachmentService.Owner.SAFETY, r.id, uploads, "Photo", me);
            if (!found.isEmpty()) {
                long urgent = found.stream().filter(x -> x.urgent).count();
                notices.toModule(AccessModule.IMPLEMENTATION, me, "INFO", (urgent > 0 ? "Urgent, safety: " : "Safety: ") + found.size() + " to fix on " + j.getJobOrderNumber(),
                        me.getName() + " · " + String.join("; ", found.stream().map(x -> x.title.substring(8)).limit(3).toList()), "/JobOrders/" + id + "#safety");
            }
            ra.addFlashAttribute("success", found.isEmpty() ? "Inspection saved. Nothing unsafe was found."
                    : "Inspection saved. " + found.size() + " to fix, now listed under Problems. The people on job orders were notified.");
            return "redirect:/JobOrders/" + id + "#safety";
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage());
            Map<String, String> draft = new HashMap<>();
            request.getParameterMap().forEach((k, v) -> { if (k.matches("[rfu]\\d{1,2}|heldOn|notes") && v.length > 0) draft.put(k, v[0]); });
            ra.addFlashAttribute("draft", draft);
            return "redirect:/JobOrders/" + id + "/safety/inspect";
        }
    }

    @GetMapping("/safety/{rid}")
    public String view(@PathVariable Long rid, Model model) {
        SafetyRecord r = find(rid);
        model.addAttribute("r", r);
        model.addAttribute("jobOrder", r.isGeneral() ? null : job(r.jobOrderId));
        model.addAttribute("canRemove", mayRemove(r));
        model.addAttribute("activePage", r.isInspection() ? "safety-inspections" : "safety-toolbox");
        return "safety-record";
    }

    private boolean mayRemove(SafetyRecord r) {
        User me = auth.getCurrentUser();
        return AccessService.isAdminRole(me.getRole()) || me.getId().equals(r.recordedById) && r.recordedAt.toLocalDate().equals(LocalDate.now());
    }

    @PostMapping("/safety/{rid}/remove")
    @Transactional
    public String remove(@PathVariable Long rid, RedirectAttributes ra) {
        SafetyRecord r = find(rid);
        if (!mayRemove(r)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an administrator can remove this, or the person who wrote it on the same day.");
        files.removeAll(AttachmentService.Owner.SAFETY, r.id);
        records.delete(r);
        ra.addFlashAttribute("success", r.getKindLabel() + " removed." + (r.getUnsafe() > 0 ? " The problems it reported are kept." : ""));
        return r.isGeneral() ? "redirect:/Safety/Toolbox" : "redirect:/JobOrders/" + r.jobOrderId + "#safety";
    }

    private static String line(String s) { return s == null ? "" : s.replaceAll("\\s+", " ").trim(); }
    private static String cut(String s, int n) { if (s == null || s.isBlank()) return null; String t = s.trim(); return t.length() <= n ? t : t.substring(0, n); }
}
