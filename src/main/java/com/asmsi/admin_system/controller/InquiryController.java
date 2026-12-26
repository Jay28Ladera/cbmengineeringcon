package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.Inquiry;
import com.asmsi.admin_system.entity.Quotation;
import com.asmsi.admin_system.repository.InquiryRepository;
import com.asmsi.admin_system.repository.QuotationRepository;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import jakarta.servlet.http.HttpServletResponse;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Controller
@RequestMapping({"/Clients", "/inquiries"})
public class InquiryController {
    private final InquiryRepository inquiries;
    private final QuotationRepository quotations;

    private final com.asmsi.admin_system.admin.SettingsService settings;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.asmsi.admin_system.service.NoticeService notices;

    /** Tells everyone who handles inquiries (except whoever typed it in) through the notification bell. */
    private void announce(Inquiry i, boolean fromWebsite) {
        if (notices == null || i == null) return;
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        com.asmsi.admin_system.entity.User by = auth != null && auth.getPrincipal() instanceof com.asmsi.admin_system.entity.User u ? u : null;
        String who = i.getFullName() == null ? "" : i.getFullName() + (i.getCompany() == null || i.getCompany().isBlank() ? "" : " (" + i.getCompany() + ")");
        String what = (i.getServicesNeeded() == null ? "" : i.getServicesNeeded())
                + (i.getProjectLocation() == null || i.getProjectLocation().isBlank() ? "" : " · " + i.getProjectLocation());
        notices.toModule(com.asmsi.admin_system.entity.AccessModule.INQUIRY, by, "INQUIRY",
                (fromWebsite ? "New inquiry from the website: " : "New inquiry: ") + i.getProjectName() + (who.isBlank() ? "" : " — " + who),
                what.isBlank() ? null : what, "/Clients");
    }

    public InquiryController(InquiryRepository inquiries, QuotationRepository quotations, com.asmsi.admin_system.admin.SettingsService settings) {
        this.settings = settings;
        this.inquiries = inquiries;
        this.quotations = quotations;
    }

    @GetMapping
    public String list(@RequestParam(required = false) String show, @RequestParam(required = false) String q, @RequestParam(required = false) String page,
                       jakarta.servlet.http.HttpServletRequest request, Model model) {
        boolean archived = "archived".equals(show);
        model.addAttribute("showArchived", archived);
        String like = com.asmsi.admin_system.service.Pager.like(q);
        var sort = org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, archived ? "archivedAt" : "createdAt", "id");
        var result = com.asmsi.admin_system.service.Pager.load(page, sort, r -> archived ? inquiries.pageArchived(like, r) : inquiries.pageActive(like, r));
        List<Inquiry> rows = result.getContent();
        model.addAttribute("inquiries", rows);
        model.addAttribute("pager", com.asmsi.admin_system.service.Pager.of(request, result));
        model.addAttribute("q", q == null ? "" : q.trim());
        model.addAttribute("archivedCount", archived && like == null ? result.getTotalElements() : inquiries.countByArchivedAtIsNotNull());
        // inquiry id -> quotation, so rows with a quotation link straight to it (only this page's)
        Map<Long, Quotation> quotesByInquiry = new HashMap<>();
        if (!rows.isEmpty()) for (Quotation qt : quotations.findByInquiryIds(rows.stream().map(Inquiry::getId).toList())) quotesByInquiry.put(qt.getInquiry().getId(), qt);
        model.addAttribute("quotesByInquiry", quotesByInquiry);
        if (!model.containsAttribute("inquiry")) {
            model.addAttribute("inquiry", new Inquiry());
        }
        model.addAttribute("activePage", "clients");
        return "inquiries";
    }

    // ------------------------------------------------------------------ archive (spam, duplicates) and restore

    /** Hides the ticked inquiries (or one, from its row). They stay in Archived and can be restored. */
    @PostMapping("/archive")
    @Transactional
    public String archive(@RequestParam(required = false) List<Long> ids, RedirectAttributes redirect) {
        if (ids == null || ids.isEmpty()) { redirect.addFlashAttribute("error", "Tick the inquiries to archive."); return "redirect:/Clients"; }
        String who = currentName();
        int n = 0;
        for (Inquiry i : inquiries.findAllById(ids)) {
            if (i.getArchivedAt() != null) continue;
            i.setArchivedAt(java.time.LocalDateTime.now()); i.setArchivedBy(who);
            inquiries.save(i); n++;
        }
        redirect.addFlashAttribute("success", n == 1 ? "1 inquiry archived. You can restore it from Archived." : n + " inquiries archived. You can restore them from Archived.");
        return "redirect:/Clients";
    }

    @PostMapping("/restore")
    @Transactional
    public String restore(@RequestParam(required = false) List<Long> ids, RedirectAttributes redirect) {
        if (ids == null || ids.isEmpty()) { redirect.addFlashAttribute("error", "Tick the inquiries to restore."); return "redirect:/Clients?show=archived"; }
        int n = 0;
        for (Inquiry i : inquiries.findAllById(ids)) {
            if (i.getArchivedAt() == null) continue;
            i.setArchivedAt(null); i.setArchivedBy(null);
            inquiries.save(i); n++;
        }
        redirect.addFlashAttribute("success", n == 1 ? "1 inquiry restored to the list." : n + " inquiries restored to the list.");
        return "redirect:/Clients?show=archived";
    }

    /** Deletes archived inquiries for good. Only ones without a quotation; the deletion stays in the audit trail. */
    @PostMapping("/delete")
    @Transactional
    public String deleteForever(@RequestParam(required = false) List<Long> ids, RedirectAttributes redirect) {
        if (ids == null || ids.isEmpty()) { redirect.addFlashAttribute("error", "Tick the inquiries to delete."); return "redirect:/Clients?show=archived"; }
        int n = 0, kept = 0;
        for (Inquiry i : inquiries.findAllById(ids)) {
            if (i.getArchivedAt() == null) continue; // archive first
            if (quotations.findByInquiryId(i.getId()).isPresent()) { kept++; continue; }
            inquiries.delete(i); n++;
        }
        if (n > 0) redirect.addFlashAttribute("success", (n == 1 ? "1 inquiry" : n + " inquiries") + " deleted for good.");
        if (kept > 0) redirect.addFlashAttribute("error", (kept == 1 ? "1 inquiry has" : kept + " inquiries have") + " a quotation, so " + (kept == 1 ? "it stays" : "they stay") + " archived instead of being deleted.");
        return "redirect:/Clients?show=archived";
    }

    private static String currentName() {
        var a = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (a != null && a.getPrincipal() instanceof com.asmsi.admin_system.entity.User u) return u.getName() != null ? u.getName() : u.getUsername();
        return a == null ? null : a.getName();
    }

    /** Full inquiry for the details dialog on the Clients page. */
    @GetMapping("/{id}/details")
    @ResponseBody
    public Map<String, Object> details(@PathVariable Long id) {
        Inquiry i = inquiries.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Inquiry not found"));
        DateTimeFormatter day = DateTimeFormatter.ofPattern("MMM d, yyyy");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", i.getId());
        result.put("fullName", i.getFullName());
        result.put("company", i.getCompany());
        result.put("email", i.getEmail());
        result.put("phone", i.getPhone());
        result.put("preferredContactMethod", i.getPreferredContactMethod());
        result.put("servicesNeeded", i.getServicesNeeded());
        result.put("projectName", i.getProjectName());
        result.put("projectLocation", i.getProjectLocation());
        result.put("propertyType", i.getPropertyType());
        result.put("workNeeded", i.getWorkNeeded());
        result.put("floorAreaOrQuantity", i.getFloorAreaOrQuantity());
        result.put("estimatedBudget", i.getEstimatedBudget());
        result.put("targetStartDate", i.getTargetStartDate() == null ? null : i.getTargetStartDate().format(day));
        result.put("targetCompletionDate", i.getTargetCompletionDate() == null ? null : i.getTargetCompletionDate().format(day));
        result.put("siteVisit", i.getSiteVisit());
        result.put("projectDetails", i.getProjectDetails());
        result.put("plansUrl", i.getPlansUrl());
        result.put("status", i.getStatus());
        result.put("archived", i.getArchivedAt() != null);
        result.put("createdAt", i.getCreatedAt().format(DateTimeFormatter.ofPattern("MMM d, yyyy · h:mm a")));
        result.put("quotationId", quotations.findByInquiryId(id).map(Quotation::getId).orElse(null));
        return result;
    }

    @GetMapping("/new")
    public String createForm() {
        return "redirect:/Clients?openInquiry=1";
    }

    /** Public website quote form: persist the request into the same Clients inquiry list. */
    @PostMapping("/public")
    public String createFromWebsite(
            @RequestParam("Name") String fullName,
            @RequestParam(name = "Company", required = false) String company,
            @RequestParam("Email") String email,
            @RequestParam("Phone") String phone,
            @RequestParam(name = "Preferred contact", required = false) String preferredContact,
            @RequestParam(name = "Services", required = false) List<String> services,
            @RequestParam("Project name") String projectName,
            @RequestParam("Location") String location,
            @RequestParam(name = "Property type", required = false) String propertyType,
            @RequestParam(name = "Work needed", required = false) String workNeeded,
            @RequestParam(name = "Area / quantity", required = false) String area,
            @RequestParam(name = "Budget", required = false) String budget,
            @RequestParam(name = "Target start", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetStart,
            @RequestParam(name = "Target completion", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetCompletion,
            @RequestParam(name = "Site visit", required = false) String siteVisit,
            @RequestParam("Project details") String projectDetails,
            @RequestParam(name = "Reference link", required = false) String referenceLink,
            @RequestParam(name = "website", required = false) String honeypot) {
        // Spam guard: "website" is a hidden field that people never see or fill in; bots usually do.
        if (honeypot != null && !honeypot.isBlank()) {
            return "redirect:/?inquirySubmitted#inquiry";
        }
        if (services == null || services.isEmpty()) {
            return "redirect:/?inquiryError#inquiry";
        }
        if (inquiries.existsByEmailIgnoreCaseAndProjectNameIgnoreCase(email.trim(), projectName.trim())) {
            return "redirect:/?duplicateInquiry#inquiry";
        }
        Inquiry inquiry = new Inquiry();
        inquiry.setFullName(fullName.trim());
        inquiry.setCompany(company);
        inquiry.setEmail(email.trim());
        inquiry.setPhone(phone.trim());
        inquiry.setPreferredContactMethod(preferredContact);
        inquiry.setServicesNeeded(String.join(", ", services));
        inquiry.setProjectName(projectName.trim());
        inquiry.setProjectLocation(location.trim());
        inquiry.setPropertyType(propertyType);
        inquiry.setWorkNeeded(workNeeded);
        inquiry.setFloorAreaOrQuantity(area);
        inquiry.setEstimatedBudget(budget);
        inquiry.setTargetStartDate(targetStart);
        inquiry.setTargetCompletionDate(targetCompletion);
        inquiry.setSiteVisit(siteVisit);
        inquiry.setProjectDetails(projectDetails.trim());
        inquiry.setPlansUrl(referenceLink);
        inquiry.setStatus("NEW");
        inquiries.save(inquiry);
        announce(inquiry, true);
        return "redirect:/?inquirySubmitted#inquiry";
    }

    @PostMapping
    public String create(@ModelAttribute Inquiry inquiry,
                         @RequestParam(name = "services", required = false) List<String> services,
                         RedirectAttributes redirect) {
        if (services == null || services.isEmpty()) {
            redirect.addFlashAttribute("error", "Select at least one service needed.");
            return "redirect:/Clients?openInquiry=1";
        }
        if (isDuplicate(inquiry)) {
            redirect.addFlashAttribute("error", "An inquiry from this email for this project already exists. Check the existing client row first.");
            return "redirect:/Clients";
        }
        inquiry.setServicesNeeded(String.join(", ", services));
        inquiry.setStatus("NEW");
        inquiries.save(inquiry);
        announce(inquiry, false);
        redirect.addFlashAttribute("success", "Inquiry saved.");
        return "redirect:/Clients";
    }

    @PostMapping("/ajax")
    @ResponseBody
    public Map<String, Object> createWithoutReload(
            @ModelAttribute Inquiry inquiry,
            @RequestParam(name = "services", required = false) List<String> services,
            HttpServletResponse response) {
        if (services == null || services.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return Map.of("error", "Select at least one service needed.");
        }
        if (isDuplicate(inquiry)) {
            response.setStatus(HttpServletResponse.SC_CONFLICT);
            return Map.of("error", "An inquiry from this email for this project already exists. Check the client list first.");
        }
        inquiry.setServicesNeeded(String.join(", ", services));
        inquiry.setStatus("NEW");
        Inquiry saved = inquiries.save(inquiry);
        announce(saved, false);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", saved.getId());
        result.put("fullName", saved.getFullName());
        result.put("email", saved.getEmail());
        result.put("phone", saved.getPhone());
        result.put("projectName", saved.getProjectName());
        result.put("projectLocation", saved.getProjectLocation());
        result.put("servicesNeeded", saved.getServicesNeeded());
        result.put("status", saved.getStatus());
        result.put("createdAt", saved.getCreatedAt().format(DateTimeFormatter.ofPattern("MMM d, yyyy")));
        return result;
    }

    private boolean isDuplicate(Inquiry inquiry) {
        return inquiry.getEmail() != null && inquiry.getProjectName() != null
                && inquiries.existsByEmailIgnoreCaseAndProjectNameIgnoreCase(inquiry.getEmail().trim(), inquiry.getProjectName().trim());
    }

    @PostMapping("/{id}/quotation")
    @Transactional
    public String createQuotation(@PathVariable Long id, RedirectAttributes redirect) {
        Inquiry inquiry = inquiries.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Inquiry not found"));
        Quotation quotation = getOrCreateQuotation(inquiry);
        inquiry.setStatus("QUOTATION_CREATED");
        inquiries.save(inquiry);
        redirect.addFlashAttribute("success", "Quotation draft created.");
        return "redirect:/Quotations/" + quotation.getId();
    }

    @PostMapping("/{id}/quotation/modal")
    @ResponseBody
    @Transactional
    public Map<String, Object> createQuotationForModal(@PathVariable Long id) {
        Inquiry inquiry = inquiries.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Inquiry not found"));
        Quotation quotation = getOrCreateQuotation(inquiry);
        inquiry.setStatus("QUOTATION_CREATED");
        inquiries.save(inquiry);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", quotation.getId());
        result.put("quotationNumber", quotation.getQuotationNumber());
        result.put("status", quotation.getStatus());
        result.put("clientName", inquiry.getFullName());
        result.put("company", inquiry.getCompany());
        result.put("email", inquiry.getEmail());
        result.put("phone", inquiry.getPhone());
        result.put("projectName", inquiry.getProjectName());
        result.put("projectLocation", inquiry.getProjectLocation());
        result.put("servicesNeeded", inquiry.getServicesNeeded());
        result.put("projectDetails", inquiry.getProjectDetails());
        result.put("workNeeded", inquiry.getWorkNeeded());
        result.put("area", inquiry.getFloorAreaOrQuantity());
        result.put("budget", inquiry.getEstimatedBudget());
        result.put("siteVisit", inquiry.getSiteVisit());
        return result;
    }

    private Quotation getOrCreateQuotation(Inquiry inquiry) {
        return quotations.findByInquiryId(inquiry.getId()).orElseGet(() -> {
            Quotation draft = new Quotation();
            draft.setInquiry(inquiry);
            // Defaults from Admin › Settings.
            var d = settings.app();
            draft.setTaxRate(d.getQuoteTaxRate());
            if (d.quoteTerms != null && !d.quoteTerms.isBlank()) draft.setTerms(d.quoteTerms);
            Quotation saved = quotations.saveAndFlush(draft);
            saved.setQuotationNumber("Q-%06d".formatted(saved.getId()));
            return quotations.save(saved);
        });
    }
}
