package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.inventory.InventoryService;
import com.asmsi.admin_system.inventory.Lookups;
import com.asmsi.admin_system.repository.*;
import com.asmsi.admin_system.service.*;
import org.springframework.format.annotation.DateTimeFormat;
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
import java.time.LocalDateTime;
import java.util.List;

/** Safety › Incident Reports: the form for accidents and near misses, printable, open until the correction is done. */
@Controller
@RequestMapping("/Safety/Incidents")
public class IncidentController {

    private final IncidentReportRepository reports;
    private final UserSignatureRepository signatures;
    private final InventoryService numbers;
    private final Lookups lookups;
    private final AttachmentService files;
    private final NoticeService notices;
    private final AuthUtil auth;

    public IncidentController(IncidentReportRepository reports, UserSignatureRepository signatures, InventoryService numbers, Lookups lookups, AttachmentService files, NoticeService notices, AuthUtil auth) {
        this.reports = reports; this.signatures = signatures; this.numbers = numbers; this.lookups = lookups; this.files = files; this.notices = notices; this.auth = auth;
    }

    private IncidentReport find(Long id) { return reports.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)); }

    @GetMapping
    @Transactional(readOnly = true)
    public String list(@RequestParam(defaultValue = "all") String show, @RequestParam(required = false) Long job, Model model) {
        List<IncidentReport> all = reports.findAllByOrderByHappenedAtDescIdDesc();
        LocalDateTime year = LocalDate.now().withDayOfYear(1).atStartOfDay();
        model.addAttribute("rows", all.stream().filter(r -> !"open".equals(show) || r.isOpen()).filter(r -> job == null || job.equals(r.jobOrderId)).limit(500).toList());
        model.addAttribute("openCount", all.stream().filter(IncidentReport::isOpen).count());
        model.addAttribute("yearCount", all.stream().filter(r -> !r.happenedAt.isBefore(year)).count());
        model.addAttribute("injuryCount", all.stream().filter(r -> !r.happenedAt.isBefore(year) && !"NONE".equals(r.severity)).count());
        model.addAttribute("daysLost", all.stream().filter(r -> !r.happenedAt.isBefore(year) && r.daysLost != null).mapToInt(r -> r.daysLost).sum());
        model.addAttribute("show", show);
        model.addAttribute("jobMap", lookups.jobMap());
        model.addAttribute("activePage", "safety-incidents");
        return "safety-incidents";
    }

    @GetMapping("/new")
    public String form(@RequestParam(required = false) Long job, Model model) {
        if (!model.containsAttribute("r")) { IncidentReport r = new IncidentReport(); r.jobOrderId = job; r.kind = "INJURY"; model.addAttribute("r", r); }
        return formPage(model);
    }

    @GetMapping("/{id}/edit")
    public String edit(@PathVariable Long id, Model model) {
        IncidentReport r = find(id);
        if (!r.isOpen()) return "redirect:/Safety/Incidents/" + id;
        if (!model.containsAttribute("r")) model.addAttribute("r", r);
        return formPage(model);
    }

    private String formPage(Model model) {
        model.addAttribute("jobs", lookups.openJobOrders());
        IncidentReport r = (IncidentReport) model.getAttribute("r");
        // a job order closed since then stays selected
        model.addAttribute("closedJob", r.jobOrderId == null || lookups.openJobOrders().stream().anyMatch(j -> j.id().equals(r.jobOrderId)) ? null : lookups.jobMap().get(r.jobOrderId));
        model.addAttribute("kinds", IncidentReport.KINDS);
        model.addAttribute("severities", IncidentReport.SEVERITIES);
        model.addAttribute("now", LocalDateTime.now().withSecond(0).withNano(0).toString().substring(0, 16));
        model.addAttribute("activePage", "safety-incidents");
        return "safety-incident-form";
    }

    @PostMapping
    @Transactional
    public String save(@RequestParam(required = false) Long id, @RequestParam(required = false) Long jobOrderId, @RequestParam(required = false) String place,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime happenedAt, @RequestParam(required = false) String kind, @RequestParam(required = false) String severity,
                       @RequestParam(required = false) String people, @RequestParam(required = false) Integer daysLost, @RequestParam(required = false) String description, @RequestParam(required = false) String actionTaken,
                       @RequestParam(required = false) String cause, @RequestParam(required = false) String prevention, @RequestParam(required = false) String responsible,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueOn, @RequestParam(required = false) String witnesses,
                       @RequestParam(name = "files", required = false) List<MultipartFile> uploads, RedirectAttributes ra) throws IOException {
        User me = auth.getCurrentUser();
        IncidentReport typed = new IncidentReport();
        typed.id = id; typed.jobOrderId = jobOrderId; typed.place = cut(place, 200); typed.happenedAt = happenedAt; typed.kind = kind != null && IncidentReport.KINDS.containsKey(kind) ? kind : "OTHER";
        typed.severity = severity != null && IncidentReport.SEVERITIES.containsKey(severity) ? severity : "NONE"; typed.people = cut(people, 3000); typed.daysLost = daysLost; typed.description = cut(description, 5000);
        typed.actionTaken = cut(actionTaken, 3000); typed.cause = cut(cause, 3000); typed.prevention = cut(prevention, 3000); typed.responsible = cut(responsible, 160); typed.dueOn = dueOn; typed.witnesses = cut(witnesses, 1000);
        try {
            Lookups.JobRef job = jobOrderId == null ? null : lookups.jobMap().get(jobOrderId);
            if (jobOrderId != null && job == null) throw new IllegalArgumentException("That job order no longer exists.");
            if (happenedAt == null) throw new IllegalArgumentException("Enter when it happened.");
            if (happenedAt.isAfter(LocalDateTime.now().plusMinutes(5))) throw new IllegalArgumentException("The time it happened can't be later than now.");
            if (typed.place == null) throw new IllegalArgumentException("Enter where it happened.");
            if (typed.description == null) throw new IllegalArgumentException("Write what happened.");
            if (!"NONE".equals(typed.severity) && typed.people == null) throw new IllegalArgumentException("Write who was hurt and how.");
            if (daysLost != null && (daysLost < 0 || daysLost > 9999)) throw new IllegalArgumentException("Check the days lost.");
            IncidentReport r = id == null ? new IncidentReport() : find(id);
            if (!r.isOpen()) throw new IllegalArgumentException("This report is already closed.");
            boolean any = files.check(uploads, false, null);
            r.jobOrderId = jobOrderId; r.place = typed.place; r.happenedAt = happenedAt; r.kind = typed.kind; r.severity = typed.severity; r.people = typed.people; r.daysLost = daysLost; r.description = typed.description;
            r.actionTaken = typed.actionTaken; r.cause = typed.cause; r.prevention = typed.prevention; r.responsible = typed.responsible; r.dueOn = dueOn; r.witnesses = typed.witnesses;
            if (id == null) {
                r.number = numbers.nextNumber("job_incident", "INC"); r.reportedBy = me.getName(); r.reportedById = me.getId();
                r.reporterSig = signatures.findById(me.getId()).map(s -> s.image).orElse(null);
            }
            reports.save(r);
            if (any) files.addOwn(AttachmentService.Owner.INCIDENT, r.id, uploads, "Photo", me);
            if (id == null) {
                String title = (r.isSerious() ? "Urgent, incident: " : "Incident: ") + r.getKindLabel() + ", " + r.getSeverityLabel().toLowerCase(), body = r.number + " · " + (job == null ? r.place : job.label());
                notices.toModule(AccessModule.IMPLEMENTATION, me, "INFO", title, body, "/Safety/Incidents/" + r.id);
            }
            ra.addFlashAttribute("success", id == null ? "Incident report " + r.number + " saved. The people on job orders were notified." : "Report saved.");
            return "redirect:/Safety/Incidents/" + r.id;
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage()); ra.addFlashAttribute("r", typed);
            return id == null ? "redirect:/Safety/Incidents/new" : "redirect:/Safety/Incidents/" + id + "/edit";
        }
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public String view(@PathVariable Long id, Model model) {
        IncidentReport r = find(id);
        model.addAttribute("r", r);
        model.addAttribute("job", r.jobOrderId == null ? null : lookups.jobMap().get(r.jobOrderId));
        model.addAttribute("photos", files.list("INCIDENT", id).stream().filter(Attachment::isImage).toList());
        model.addAttribute("activePage", "safety-incidents");
        return "safety-incident";
    }

    @PostMapping("/{id}/{what}")
    @Transactional
    public String act(@PathVariable Long id, @PathVariable String what, @RequestParam(required = false) String note, RedirectAttributes ra) {
        IncidentReport r = find(id);
        User me = auth.getCurrentUser();
        switch (what) {
            case "close" -> {
                if (!r.isOpen()) break;
                if (note == null || note.isBlank()) { ra.addFlashAttribute("error", "Write what was done to correct it."); break; }
                r.status = "CLOSED"; r.closingNote = cut(note, 2000); r.closedBy = me.getName(); r.closedAt = LocalDateTime.now(); reports.save(r);
                if (!me.getId().equals(r.reportedById)) notices.add(r.reportedById, "DECISION", "Incident closed: " + r.number, me.getName(), "/Safety/Incidents/" + id);
                ra.addFlashAttribute("success", "Report closed.");
            }
            case "reopen" -> { r.status = "OPEN"; r.closedBy = null; r.closedAt = null; reports.save(r); ra.addFlashAttribute("success", "Reopened."); }
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return "redirect:/Safety/Incidents/" + id;
    }

    private static String cut(String s, int n) { if (s == null || s.isBlank()) return null; String t = s.trim(); return t.length() <= n ? t : t.substring(0, n); }
}
