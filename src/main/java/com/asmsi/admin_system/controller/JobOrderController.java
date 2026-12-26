package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.repository.JobOrderRepository;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;

@Controller
@RequestMapping({"/JobOrders", "/Implementation/JobOrders"})
public class JobOrderController {
    private final JobOrderRepository jobOrders;
    private final com.asmsi.admin_system.inventory.JobOrderMaterials materials;
    public JobOrderController(JobOrderRepository jobOrders, com.asmsi.admin_system.inventory.JobOrderMaterials materials) {
        this.jobOrders = jobOrders; this.materials = materials;
    }

    @GetMapping
    public String list(Model model) {
        model.addAttribute("jobOrders", jobOrders.findAllByOrderByCreatedAtDesc());
        model.addAttribute("activePage", "job-orders");
        return "job-orders";
    }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.ClientBillingService billingService;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.JobContractRepository billingTerms;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.FinanceService finance;

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.JobPrerequisiteRepository prerequisites;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.FlowService flows;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.AuthUtil auth;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.SiteReportService siteReports;
    static final int SITE_REPORTS_SHOWN = 10;
    private static final com.asmsi.admin_system.service.FlowService.Step JO_CREATE = com.asmsi.admin_system.service.FlowService.Step.JO_CREATE;

    /** Common documents needed before site work starts; the list of each job order can be changed freely. */
    static final List<String> USUAL = List.of("Job hazard analysis (JHA)", "Safety / work permit", "Client PO or signed contract", "Approved plans and drawings");

    private boolean canClear() { return flows.canOrAdmin(auth.getCurrentUser(), JO_CREATE); }

    @GetMapping("/{id}")
    public String view(@PathVariable Long id, Model model) {
        var order = jobOrders.findWithDetailsById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job order not found"));
        model.addAttribute("jobOrder", order);
        model.addAttribute("nextStatuses", allowedNext(order.getStatus()));
        var pre = prerequisites.findByJobOrderIdOrderByIdAsc(id);
        model.addAttribute("prerequisites", pre);
        model.addAttribute("openPrerequisites", pre.stream().filter(p -> !p.isDone()).count());
        model.addAttribute("mustClear", !pre.isEmpty() && !order.isCleared());
        model.addAttribute("canClear", canClear());
        model.addAttribute("clearers", flows.assigned(JO_CREATE) ? flows.names(JO_CREATE) : "the QS or QA");
        model.addAttribute("mat", materials.forJobOrder(order.getId(), order.getQuotation()));
        model.addAttribute("billingSet", billingTerms.existsById(id));
        model.addAttribute("billing", billingTerms.existsById(id) ? billingService.summary(id) : null);
        model.addAttribute("profit", finance.job(id));
        var reports = siteReports.forJob(id, SITE_REPORTS_SHOWN);
        model.addAttribute("siteReports", reports);
        model.addAttribute("lastProgress", reports.stream().map(e -> e.report().progressPct).filter(java.util.Objects::nonNull).findFirst().orElse(null));
        model.addAttribute("siteReportCount", siteReports.countForJob(id));
        model.addAttribute("me", auth.getCurrentUser());
        model.addAttribute("today", java.time.LocalDate.now());
        model.addAttribute("maxPhotos", com.asmsi.admin_system.service.SiteReportService.MAX_PHOTOS);
        model.addAttribute("activePage", "job-orders");
        return "job-order-detail";
    }

    /** Status changes the workflow allows from the current status (shown as buttons on the page). */
    static List<String> allowedNext(String current) {
        return switch (current == null ? "" : current) {
            case "PLANNED" -> List.of("IN_PROGRESS", "ON_HOLD");
            case "IN_PROGRESS" -> List.of("ON_HOLD", "COMPLETED");
            case "ON_HOLD" -> List.of("PLANNED", "IN_PROGRESS");
            default -> List.of();
        };
    }

    @PostMapping("/{id}/status")
    @Transactional
    public String updateStatus(@PathVariable Long id, @RequestParam String status, RedirectAttributes redirect) {
        var order = jobOrders.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job order not found"));
        String next = status == null ? "" : status.toUpperCase();
        boolean allowed = allowedNext(order.getStatus()).contains(next);
        if (allowed && "IN_PROGRESS".equals(next) && !order.isCleared() && !prerequisites.findByJobOrderIdOrderByIdAsc(id).isEmpty()) {
            redirect.addFlashAttribute("error", "This job order has prerequisites. Complete them and press \"Clear to proceed\" before starting the work.");
        } else if (allowed) {
            order.setStatus(next);
            order.setCompletedAt("COMPLETED".equals(next) ? java.time.LocalDateTime.now() : null);
            jobOrders.save(order);
            redirect.addFlashAttribute("success", "Job order status updated.");
        } else {
            redirect.addFlashAttribute("error", "That job order status change is not allowed.");
        }
        return "redirect:/JobOrders/" + id;
    }

    // ------------------------------------------------------------------ prerequisites and clearance

    /** Adds one prerequisite, or the usual list when no name is given. */
    @PostMapping("/{id}/prerequisites")
    @Transactional
    public String addPrerequisite(@PathVariable Long id, @RequestParam(required = false) String name, RedirectAttributes redirect) {
        var order = jobOrders.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job order not found"));
        java.util.Set<String> have = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        prerequisites.findByJobOrderIdOrderByIdAsc(id).forEach(p -> have.add(p.name));
        int n = 0;
        for (String x : name == null || name.isBlank() ? USUAL : List.of(name.trim())) {
            if (!have.add(x)) continue;
            var p = new com.asmsi.admin_system.entity.JobPrerequisite();
            p.jobOrderId = id; p.name = x.length() > 200 ? x.substring(0, 200) : x;
            prerequisites.save(p);
            n++;
        }
        if (n == 0) redirect.addFlashAttribute("error", "That is already on the list.");
        else {
            boolean was = order.isCleared();
            unclear(order);
            redirect.addFlashAttribute("success", "Prerequisites updated." + (was ? " The job order has to be cleared to proceed again." : ""));
        }
        return "redirect:/JobOrders/" + id + "#prerequisites";
    }

    @PostMapping("/{id}/prerequisites/{pid}/{action}")
    @Transactional
    public String changePrerequisite(@PathVariable Long id, @PathVariable Long pid, @PathVariable String action, RedirectAttributes redirect) {
        var order = jobOrders.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job order not found"));
        prerequisites.findById(pid).filter(p -> p.jobOrderId.equals(id)).ifPresent(p -> {
            switch (action) {
                case "done" -> { p.doneAt = java.time.LocalDateTime.now(); p.doneBy = auth.getCurrentUser().getName(); prerequisites.save(p); }
                case "undo" -> { p.doneAt = null; p.doneBy = null; prerequisites.save(p); unclear(order); }
                case "remove" -> prerequisites.delete(p);
                default -> { }
            }
        });
        return "redirect:/JobOrders/" + id + "#prerequisites";
    }

    /** The signal that the job order can proceed: only when every prerequisite is complete. */
    @PostMapping("/{id}/clear")
    @Transactional
    public String clear(@PathVariable Long id, RedirectAttributes redirect) {
        var order = jobOrders.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job order not found"));
        long open = prerequisites.findByJobOrderIdOrderByIdAsc(id).stream().filter(p -> !p.isDone()).count();
        if (!canClear()) redirect.addFlashAttribute("error", "Only " + flows.names(JO_CREATE) + " or an administrator can clear this job order.");
        else if (open > 0) redirect.addFlashAttribute("error", open + " prerequisite(s) are not complete yet.");
        else {
            order.setClearedAt(java.time.LocalDateTime.now()); order.setClearedBy(auth.getCurrentUser().getName());
            jobOrders.save(order);
            redirect.addFlashAttribute("success", "All prerequisites are complete. The job order is cleared to proceed.");
        }
        return "redirect:/JobOrders/" + id;
    }

    /** A change in the prerequisites before work starts takes the clearance back. */
    private void unclear(com.asmsi.admin_system.entity.JobOrder order) {
        if (order.isCleared() && "PLANNED".equals(order.getStatus())) { order.setClearedAt(null); order.setClearedBy(null); jobOrders.save(order); }
    }
}
