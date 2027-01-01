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
    public String list(@RequestParam(required = false) String q, @RequestParam(required = false) String status, @RequestParam(required = false) String page,
                       jakarta.servlet.http.HttpServletRequest request, Model model) {
        String st = status == null || status.isBlank() ? null : status.trim().toUpperCase(java.util.Locale.ROOT);
        String like = com.asmsi.admin_system.service.Pager.like(q);
        var loaded = com.asmsi.admin_system.service.Pager.load(page, org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt", "id"),
                r -> jobOrders.pageIds(like, st, r));
        var ids = loaded.getContent();
        model.addAttribute("jobOrders", ids.isEmpty() ? List.of() : com.asmsi.admin_system.service.Pager.inOrder(ids, jobOrders.findByIdIn(ids), com.asmsi.admin_system.entity.JobOrder::getId));
        model.addAttribute("pager", com.asmsi.admin_system.service.Pager.of(request, loaded));
        model.addAttribute("q", q == null ? "" : q.trim());
        model.addAttribute("status", st);
        model.addAttribute("statusCounts", jobOrders.countByStatusGrouped());
        java.util.Map<Long, Long> open = new java.util.HashMap<>();
        if (!ids.isEmpty()) for (Object[] r : issues.openByJob(ids)) open.put((Long) r[0], (Long) r[1]);
        model.addAttribute("openIssues", open);
        model.addAttribute("money", billingService.summaries(ids));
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
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.JobCrewService crews;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.inventory.Lookups lookups;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.SafetyRecordRepository safetyRecords;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.IncidentReportRepository incidents;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.QaService qa;
    static final int SITE_REPORTS_SHOWN = 10;
    private static final com.asmsi.admin_system.service.FlowService.Step JO_CREATE = com.asmsi.admin_system.service.FlowService.Step.JO_CREATE;

    /** Common documents needed before site work starts; the list of each job order can be changed freely. */
    static final List<String> USUAL = List.of("Job hazard analysis (JHA)", "Safety / work permit", "Client PO or signed contract", "Approved plans and drawings");

    private boolean canClear() { return flows.canOrAdmin(auth.getCurrentUser(), JO_CREATE); }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.JobIssueRepository issues;

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.BillingRequestService billingRequests;

    /** The site asks to bill the client: the downpayment goes to Accounting, a progress billing to the PM and OM first. */
    @PostMapping("/{id}/billing-request")
    public String requestBilling(@PathVariable Long id, @RequestParam(defaultValue = "PROGRESS") String kind, @RequestParam(required = false) java.math.BigDecimal billPct,
                                 @RequestParam(required = false) String note, @RequestParam(required = false) String site,
                                 @RequestParam(name = "letter", required = false) List<org.springframework.web.multipart.MultipartFile> letter, RedirectAttributes redirect) {
        return billingAction(id, redirect, () -> {
            var r = billingRequests.request(id, kind, billPct, note, site, letter, auth.getCurrentUser());
            return r.isOpen() ? r.getKindLabel() + " sent to Accounting for recording. The work can go on; it does not wait for the payment."
                    : r.getTitle() + " sent for approval: Project Manager, then Operations Manager.";
        });
    }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.JobSites jobSites;

    /** The location of the job: it decides which project manager approves its billing requests. */
    @PostMapping("/{id}/site")
    @Transactional
    public String setSite(@PathVariable Long id, @RequestParam(required = false) String site, RedirectAttributes redirect) {
        return billingAction(id, redirect, () -> {
            if (!canClear()) throw new IllegalStateException("The location is set by the people who create job orders.");
            var order = jobOrders.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job order not found"));
            order.setSite(jobSites.clean(site));
            jobOrders.save(order);
            return order.getSite() == null ? "Location removed." : "Location saved: " + order.getSite() + ". Project manager: " + jobSites.names(order.getSite()) + ".";
        });
    }

    /** The billing letter, signed by the client. */
    @PostMapping("/{id}/billing-request/{request}/signed")
    public String billingSigned(@PathVariable Long id, @PathVariable Long request,
                                @RequestParam(name = "letter", required = false) List<org.springframework.web.multipart.MultipartFile> letter, RedirectAttributes redirect) {
        return billingAction(id, redirect, () -> { billingRequests.signed(request, letter, auth.getCurrentUser()); return "Signed letter attached. Accounting will record the billing and follow up the payment."; });
    }

    @PostMapping("/{id}/billing-request/{request}/withdraw")
    public String withdrawBilling(@PathVariable Long id, @PathVariable Long request, RedirectAttributes redirect) {
        return billingAction(id, redirect, () -> { billingRequests.withdraw(request, auth.getCurrentUser()); return "Request withdrawn."; });
    }

    private String billingAction(Long id, RedirectAttributes redirect, java.util.concurrent.Callable<String> action) {
        try { redirect.addFlashAttribute("success", action.call()); }
        catch (ResponseStatusException e) { throw e; }
        catch (IllegalArgumentException | IllegalStateException e) { redirect.addFlashAttribute("error", e.getMessage()); }
        catch (Exception e) { throw new IllegalStateException("The billing request was not saved.", e); }
        return "redirect:/JobOrders/" + id;
    }

    @GetMapping("/{id}")
    public String view(@PathVariable Long id, @RequestParam(required = false) String record, Model model) {
        model.addAttribute("openToolbox", "toolbox".equals(record));
        var order = jobOrders.findWithDetailsById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job order not found"));
        model.addAttribute("jobOrder", order);
        model.addAttribute("qaLines", qa.history(id, 5));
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
        model.addAttribute("crew", crews.crew(id));
        boolean closed = "COMPLETED".equals(order.getStatus()) || "CANCELLED".equals(order.getStatus());
        model.addAttribute("crewCandidates", closed ? List.of() : crews.candidates(id));
        subcontractors(id, closed, model);
        model.addAttribute("transferTargets", lookups.openJobOrders().stream().filter(j -> !j.id().equals(id)).toList());
        var problems = issues.findByJobOrderIdOrderByIdDesc(id);
        model.addAttribute("jobIssues", problems);
        var safety = safetyRecords.findByJobOrderIdOrderByHeldOnDescIdDesc(id);
        java.time.LocalDate inspected = safety.stream().filter(s -> s.isInspection()).map(s -> s.heldOn).findFirst().orElse(null);
        model.addAttribute("safety", safety);
        model.addAttribute("incidents", incidents.findByJobOrderIdOrderByHappenedAtDescIdDesc(id));
        model.addAttribute("safetyOpen", problems.stream().filter(i -> i.isOpen() && "SAFETY".equals(i.category)).toList());
        model.addAttribute("lastToolbox", safety.stream().filter(s -> !s.isInspection()).map(s -> s.heldOn).findFirst().orElse(null));
        model.addAttribute("lastInspection", inspected);
        model.addAttribute("inspectionDue", JobSafetyController.due(order.getStatus(), inspected));
        model.addAttribute("safetyTopics", JobSafetyController.TOPICS);
        model.addAttribute("jobClosed", closed);
        model.addAttribute("billingRequests", billingRequests.ofJob(id, auth.getCurrentUser()));
        model.addAttribute("room", billingRequests.room(id));
        var sites = jobSites.sites();
        model.addAttribute("sites", sites);
        model.addAttribute("siteGone", order.getSite() != null && sites.stream().noneMatch(s -> s.name().equalsIgnoreCase(order.getSite())));
        model.addAttribute("canSetSite", canClear());
        model.addAttribute("pmNames", jobSites.names(order.getSite()));
        model.addAttribute("omNames", flows.names(com.asmsi.admin_system.service.FlowService.Step.BILLREQ_OM));
        model.addAttribute("money", billingService.summary(id));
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
            int freed = "COMPLETED".equals(next) ? crews.release(id) : 0;
            redirect.addFlashAttribute("success", "Job order status updated." + (freed > 0
                    ? " " + freed + " crew member(s) were released; their pay goes to the office until they are put on another job order." : ""));
        } else {
            redirect.addFlashAttribute("error", "That job order status change is not allowed.");
        }
        return "redirect:/JobOrders/" + id;
    }

    // ------------------------------------------------------------------ subcontractors

    /** link is null when only Accounting's subcontract puts them on this job order; contract is null when there is none yet. */
    public record SubRow(com.asmsi.admin_system.inventory.Supplier supplier, com.asmsi.admin_system.entity.JobSubcon link, com.asmsi.admin_system.accounting.SubconContract contract) {}
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.JobSubconRepository jobSubcons;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.SubconContractRepository subcontracts;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.inventory.SupplierRepository suppliers;

    private void subcontractors(Long id, boolean closed, Model model) {
        var links = jobSubcons.findByJobOrderIdOrderByIdAsc(id);
        java.util.Map<Long, com.asmsi.admin_system.accounting.SubconContract> agreed = new java.util.LinkedHashMap<>();
        for (var c : subcontracts.findByJobOrderIdOrderByIdAsc(id)) if (!"CANCELLED".equals(c.status)) agreed.putIfAbsent(c.supplierId, c);
        var all = lookups.supplierMap();
        List<SubRow> rows = new java.util.ArrayList<>();
        for (var l : links) if (all.get(l.supplierId) != null) rows.add(new SubRow(all.get(l.supplierId), l, agreed.remove(l.supplierId)));
        agreed.forEach((s, c) -> { if (all.get(s) != null) rows.add(new SubRow(all.get(s), null, c)); });
        var here = rows.stream().filter(r -> r.link() != null).map(r -> r.supplier().id).toList();
        model.addAttribute("subcons", rows);
        model.addAttribute("subconChoices", closed ? List.of() : suppliers.findByActiveTrueOrderByNameAsc().stream().filter(s -> s.isSubcon() && !here.contains(s.id)).toList());
        model.addAttribute("wholeSubcon", rows.stream().anyMatch(r -> r.link() != null && r.link().wholeProject));
    }

    @PostMapping("/{id}/subcontractors")
    @Transactional
    public String addSubcontractor(@PathVariable Long id, @RequestParam(required = false) Long supplierId, @RequestParam(defaultValue = "PART") String covers,
                                   @RequestParam(required = false) String scope, RedirectAttributes redirect) {
        var order = jobOrders.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job order not found"));
        var s = supplierId == null ? null : suppliers.findById(supplierId).filter(com.asmsi.admin_system.inventory.Supplier::isSubcon).orElse(null);
        boolean whole = "WHOLE".equals(covers);
        String work = scope == null || scope.isBlank() ? null : scope.trim().substring(0, Math.min(600, scope.trim().length()));
        String problem = "COMPLETED".equals(order.getStatus()) || "CANCELLED".equals(order.getStatus()) ? "This job order is already closed."
                : s == null ? "Choose the subcontractor."
                : jobSubcons.existsByJobOrderIdAndSupplierId(id, s.id) ? s.name + " is already on this job order."
                : !whole && work == null ? "Write which part of the work they do." : null;
        if (problem != null) redirect.addFlashAttribute("error", problem);
        else {
            var l = new com.asmsi.admin_system.entity.JobSubcon();
            l.jobOrderId = id; l.supplierId = s.id; l.wholeProject = whole; l.scope = work; l.addedBy = auth.getCurrentUser().getName();
            jobSubcons.save(l);
            redirect.addFlashAttribute("success", s.name + " added. " + (whole ? "The whole project is subcontracted to them." : "They work beside your own crew."));
        }
        return "redirect:/JobOrders/" + id + "#crew";
    }

    @PostMapping("/{id}/subcontractors/{linkId}/remove")
    @Transactional
    public String removeSubcontractor(@PathVariable Long id, @PathVariable Long linkId, RedirectAttributes redirect) {
        jobSubcons.findById(linkId).filter(l -> id.equals(l.jobOrderId)).ifPresent(l -> { jobSubcons.delete(l); redirect.addFlashAttribute("success", "Taken off this job order."); });
        return "redirect:/JobOrders/" + id + "#crew";
    }

    // ------------------------------------------------------------------ crew

    @PostMapping("/{id}/crew")
    public String addCrew(@PathVariable Long id, @RequestParam(name = "employeeIds", required = false) List<Long> employeeIds, RedirectAttributes redirect) {
        try {
            var r = crews.add(id, employeeIds, auth.getCurrentUser().getName());
            redirect.addFlashAttribute("success", r.added() + " added to the crew."
                    + (r.moved().isEmpty() ? "" : " Moved from another job order: " + String.join(", ", r.moved()) + "."));
        } catch (IllegalArgumentException | IllegalStateException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/JobOrders/" + id + "#crew";
    }

    @PostMapping("/{id}/crew/transfer")
    public String transferCrew(@PathVariable Long id, @RequestParam(required = false) Long employeeId, @RequestParam(required = false) Long to, RedirectAttributes redirect) {
        try { redirect.addFlashAttribute("success", crews.transfer(id, employeeId, to, auth.getCurrentUser().getName())); }
        catch (IllegalArgumentException | IllegalStateException e) { redirect.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/JobOrders/" + id + "#crew";
    }

    @PostMapping("/{id}/crew/{employeeId}/remove")
    public String removeCrew(@PathVariable Long id, @PathVariable Long employeeId, RedirectAttributes redirect) {
        try { redirect.addFlashAttribute("success", crews.remove(id, employeeId) + " was taken off the crew."); }
        catch (IllegalArgumentException e) { redirect.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/JobOrders/" + id + "#crew";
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
