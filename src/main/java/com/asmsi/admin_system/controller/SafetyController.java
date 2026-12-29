package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.JobIssue;
import com.asmsi.admin_system.inventory.Lookups;
import com.asmsi.admin_system.repository.JobIssueRepository;
import com.asmsi.admin_system.repository.SafetyRecordRepository;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

/**
 * The Safety menu: every job order's toolbox meetings, inspections and hazards in one place. The records themselves are
 * written on the job order (JobSafetyController) and in the problem reports (JobIssueController). Follows the Implementation access.
 */
@Controller
@RequestMapping("/Safety")
@Transactional(readOnly = true)
public class SafetyController {

    private static final int SHOWN = 300;

    private final SafetyRecordRepository records;
    private final JobIssueRepository issues;
    private final Lookups lookups;

    public SafetyController(SafetyRecordRepository records, JobIssueRepository issues, Lookups lookups) {
        this.records = records; this.issues = issues; this.lookups = lookups;
    }

    /** One open job order on the overview. */
    public record JobRow(Lookups.JobRef job, LocalDate toolbox, LocalDate inspected, boolean due, long unsafe, boolean urgent) {}

    @GetMapping
    public String overview(Model model) {
        Map<Long, LocalDate> toolbox = new HashMap<>(), inspected = new HashMap<>();
        for (Object[] r : records.latestPerJob()) ("INSPECTION".equals(r[1]) ? inspected : toolbox).put((Long) r[0], (LocalDate) r[2]);
        List<JobIssue> open = issues.findByCategoryAndStatusOrderByIdDesc("SAFETY", "OPEN");
        Map<Long, Long> unsafe = new HashMap<>();
        Set<Long> urgent = new HashSet<>();
        for (JobIssue i : open) if (i.jobOrderId != null) { unsafe.merge(i.jobOrderId, 1L, Long::sum); if (i.urgent) urgent.add(i.jobOrderId); }
        LocalDate today = LocalDate.now();
        // what needs someone first: urgent, then due, then unsafe
        List<JobRow> rows = lookups.openJobOrders().stream()
                .map(j -> new JobRow(j, toolbox.get(j.id()), inspected.get(j.id()), JobSafetyController.due(j.status(), inspected.get(j.id())), unsafe.getOrDefault(j.id(), 0L), urgent.contains(j.id())))
                .sorted(Comparator.comparing((JobRow r) -> !r.urgent()).thenComparing(r -> !r.due()).thenComparing(r -> -r.unsafe())).toList();
        model.addAttribute("rows", rows);
        model.addAttribute("today", today);
        model.addAttribute("dueCount", rows.stream().filter(JobRow::due).count());
        model.addAttribute("talksToday", rows.stream().filter(r -> today.equals(r.toolbox())).count());
        model.addAttribute("workingCount", rows.stream().filter(r -> "IN_PROGRESS".equals(r.job().status())).count());
        model.addAttribute("openCount", open.size());
        model.addAttribute("urgentCount", open.stream().filter(i -> i.urgent).count());
        model.addAttribute("activePage", "safety");
        return "safety";
    }

    @GetMapping("/Toolbox")
    public String toolbox(@RequestParam(required = false) Long job, @RequestParam(required = false) String record, Model model) {
        model.addAttribute("openToolbox", "general".equals(record));
        model.addAttribute("safetyTopics", JobSafetyController.TOPICS);
        model.addAttribute("today", LocalDate.now());
        model.addAttribute("people", employees.findByActiveTrue().stream().map(com.asmsi.admin_system.entity.Employee::getFullName).filter(Objects::nonNull).sorted(String.CASE_INSENSITIVE_ORDER).toList());
        return list("TOOLBOX", job, model);
    }
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.EmployeeRepository employees;

    @GetMapping("/Inspections")
    public String inspections(@RequestParam(required = false) Long job, Model model) { return list("INSPECTION", job, model); }

    private String list(String kind, Long job, Model model) {
        var all = job == null ? records.findByKindOrderByHeldOnDescIdDesc(kind, org.springframework.data.domain.PageRequest.of(0, SHOWN))
                : records.findByJobOrderIdOrderByHeldOnDescIdDesc(job).stream().filter(r -> r.kind.equals(kind)).limit(SHOWN).toList();
        model.addAttribute("rows", all);
        model.addAttribute("inspections", "INSPECTION".equals(kind));
        model.addAttribute("full", all.size() == SHOWN);
        jobs(job, model);
        model.addAttribute("activePage", "INSPECTION".equals(kind) ? "safety-inspections" : "safety-toolbox");
        return "safety-records";
    }

    @GetMapping("/Hazards")
    public String hazards(@RequestParam(defaultValue = "open") String show, @RequestParam(required = false) Long job, Model model) {
        boolean all = "all".equals(show);
        model.addAttribute("rows", (all ? issues.findByCategoryOrderByIdDesc("SAFETY") : issues.findByCategoryAndStatusOrderByIdDesc("SAFETY", "OPEN")).stream()
                .filter(i -> job == null || job.equals(i.jobOrderId)).limit(SHOWN).toList());
        model.addAttribute("show", all ? "all" : "open");
        jobs(job, model);
        model.addAttribute("activePage", "safety-hazards");
        return "safety-hazards";
    }

    private void jobs(Long job, Model model) {
        model.addAttribute("jobMap", lookups.jobMap());
        model.addAttribute("openJobs", lookups.openJobOrders());
        model.addAttribute("jobId", job);
    }

    /** From "New toolbox meeting" and "New inspection": opens the form of the chosen job order. */
    @GetMapping("/new")
    public String start(@RequestParam String kind, @RequestParam Long job) {
        if (job == 0) return "redirect:/Safety/Toolbox?record=general";
        return "redirect:/JobOrders/" + job + ("INSPECTION".equals(kind) ? "/safety/inspect" : "?record=toolbox#safety");
    }
}
