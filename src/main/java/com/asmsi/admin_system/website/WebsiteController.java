package com.asmsi.admin_system.website;

import com.asmsi.admin_system.entity.User;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * HR › Job Openings (HR module and administrators) and Inquiry › Services (Inquiry module and administrators):
 * the two lists the public website shows. Access follows the URL prefix (see AccessInterceptor).
 */
@Controller
public class WebsiteController {
    static final List<String> TYPES = List.of("Full-time", "Part-time", "Contract", "Project-based");
    private final JobOpeningRepository jobs;
    private final ServiceOfferingRepository services;

    public WebsiteController(JobOpeningRepository jobs, ServiceOfferingRepository services) { this.jobs = jobs; this.services = services; }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String cut(String s, int n) { if (blank(s)) return null; s = s.trim(); return s.length() > n ? s.substring(0, n) : s; }
    private static String who(User u) { return u == null ? null : cut(blank(u.getName()) ? u.getUsername() : u.getName(), 120); }

    // ================================================================ jobs

    @GetMapping("/HR/Jobs")
    @Transactional(readOnly = true)
    public String jobs(Model model) {
        List<JobOpening> all = jobs.findAllByOrderBySortOrderAscIdAsc();
        model.addAttribute("jobs", all);
        model.addAttribute("shown", all.stream().filter(JobOpening::isShown).count());
        model.addAttribute("types", TYPES);
        model.addAttribute("activePage", "job-openings");
        return "hr-jobs";
    }

    @PostMapping("/HR/Jobs")
    @Transactional
    public String saveJob(@RequestParam(required = false) Long id, @RequestParam String title, @RequestParam(required = false) String team,
                          @RequestParam(required = false) String openings, @RequestParam(required = false) String location,
                          @RequestParam(required = false) String employmentType, @RequestParam(required = false) String details,
                          @RequestParam(required = false) String closesOn, @RequestParam(required = false) String sortOrder,
                          @RequestParam(defaultValue = "false") boolean active, @AuthenticationPrincipal User u, RedirectAttributes r) {
        JobOpening j = id == null ? new JobOpening() : jobs.findById(id).orElse(null);
        if (j == null) { r.addFlashAttribute("error", "That job no longer exists."); return "redirect:/HR/Jobs"; }
        int n;
        try { n = blank(openings) ? 1 : Integer.parseInt(openings.trim()); } catch (NumberFormatException e) { n = -1; }
        LocalDate closes = null;
        if (!blank(closesOn)) { try { closes = LocalDate.parse(closesOn.trim()); } catch (Exception e) { r.addFlashAttribute("error", "Check the closing date."); return "redirect:/HR/Jobs"; } }
        if (blank(title)) r.addFlashAttribute("error", "Enter the job title.");
        else if (n < 1 || n > 99) r.addFlashAttribute("error", "Enter the number of openings, from 1 to 99.");
        else if (details != null && details.trim().length() > 3000) r.addFlashAttribute("error", "The details are too long. Keep them under 3,000 characters.");
        else if (!blank(employmentType) && !TYPES.contains(employmentType)) r.addFlashAttribute("error", "Choose the type of work.");
        else {
            j.title = cut(title, 120); j.team = cut(team, 120); j.openings = n; j.location = cut(location, 120);
            j.employmentType = blank(employmentType) ? null : employmentType; j.details = cut(details, 3000); j.closesOn = closes; j.active = active;
            if (!blank(sortOrder)) { try { j.sortOrder = Integer.parseInt(sortOrder.trim()); } catch (NumberFormatException ignore) { /* keep */ } }
            else if (id == null) j.sortOrder = jobs.findAll().stream().mapToInt(x -> x.sortOrder).max().orElse(0) + 1;
            j.updatedAt = LocalDateTime.now(); j.updatedBy = who(u);
            jobs.save(j);
            r.addFlashAttribute("success", j.title + (j.isShown() ? " is on the website." : j.isClosed() ? " is saved. Its closing date has passed, so it is not on the website." : " is saved and hidden from the website."));
        }
        return "redirect:/HR/Jobs";
    }

    @PostMapping("/HR/Jobs/{id}/delete")
    @Transactional
    public String deleteJob(@PathVariable Long id, RedirectAttributes r) {
        jobs.findById(id).ifPresent(j -> { jobs.delete(j); r.addFlashAttribute("success", "Removed " + j.title + " from the website."); });
        return "redirect:/HR/Jobs";
    }

    // ================================================================ services

    @GetMapping("/Clients/Services")
    @Transactional(readOnly = true)
    public String services(Model model) {
        model.addAttribute("services", services.findAllByOrderBySortOrderAscIdAsc());
        model.addAttribute("activePage", "services");
        return "inq-services";
    }

    @PostMapping("/Clients/Services")
    @Transactional
    public String saveService(@RequestParam(required = false) Long id, @RequestParam String name, @RequestParam(required = false) String sortOrder,
                              @RequestParam(defaultValue = "false") boolean active, RedirectAttributes r) {
        ServiceOffering s = id == null ? new ServiceOffering() : services.findById(id).orElse(null);
        String nm = cut(name, 120);
        if (s == null) r.addFlashAttribute("error", "That service no longer exists.");
        else if (nm == null) r.addFlashAttribute("error", "Enter the name of the service.");
        else if (services.findByNameIgnoreCase(nm).filter(o -> !o.id.equals(s.id)).isPresent()) r.addFlashAttribute("error", nm + " is already on the list.");
        else if (!active && s.active && services.findAll().stream().filter(o -> o.active && !o.id.equals(s.id)).count() == 0)
            r.addFlashAttribute("error", "Keep at least one service on the form. Clients must tick one to send an inquiry.");
        else {
            s.name = nm; s.active = active;
            if (!blank(sortOrder)) { try { s.sortOrder = Integer.parseInt(sortOrder.trim()); } catch (NumberFormatException ignore) { /* keep */ } }
            else if (id == null) s.sortOrder = services.findAll().stream().mapToInt(x -> x.sortOrder).max().orElse(0) + 1;
            services.save(s);
            r.addFlashAttribute("success", s.name + (s.active ? " is on the forms." : " is saved and hidden from the forms."));
        }
        return "redirect:/Clients/Services";
    }

    @PostMapping("/Clients/Services/{id}/delete")
    @Transactional
    public String deleteService(@PathVariable Long id, RedirectAttributes r) {
        ServiceOffering s = services.findById(id).orElse(null);
        if (s == null) return "redirect:/Clients/Services";
        if (s.active && services.findAll().stream().filter(o -> o.active && !o.id.equals(s.id)).count() == 0)
            r.addFlashAttribute("error", "Keep at least one service on the form. Clients must tick one to send an inquiry.");
        else { services.delete(s); r.addFlashAttribute("success", "Removed " + s.name + ". Past inquiries keep it."); }
        return "redirect:/Clients/Services";
    }

}
