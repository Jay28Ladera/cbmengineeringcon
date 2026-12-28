package com.asmsi.admin_system.website;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

/**
 * What the public website shows from the database: open jobs and the services on the quote form.
 * Templates read it as {@code @webContent}, so the landing page and the inquiry forms always show the current lists.
 */
@Component("webContent")
public class WebsiteContent {
    private static final Logger log = LoggerFactory.getLogger(WebsiteContent.class);
    /** What the website showed before these lists could be edited. */
    static final List<String> FIRST_SERVICES = List.of("Engineering & construction", "Civil & structural works", "Architectural & fit-out works",
            "Electrical & technical services", "Mechanical systems", "Air conditioning & ventilation (HVAC)", "Plumbing & sanitary works",
            "Fire protection systems", "Auxiliary & low-voltage systems", "Facilities maintenance & repair",
            "Design, estimates & technical consultation", "Other / Need help choosing");

    private final JobOpeningRepository jobs;
    private final ServiceOfferingRepository services;

    public WebsiteContent(JobOpeningRepository jobs, ServiceOfferingRepository services) { this.jobs = jobs; this.services = services; }

    @Transactional(readOnly = true)
    public List<JobOpening> openJobs() { return jobs.findAllByOrderBySortOrderAscIdAsc().stream().filter(JobOpening::isShown).toList(); }

    @Transactional(readOnly = true)
    public List<String> services() { return services.findAllByOrderBySortOrderAscIdAsc().stream().filter(s -> s.active).map(s -> s.name).toList(); }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.sync.SyncSite site;

    /** First start only (both lists empty): copy what the website showed until now, so nothing changes for visitors. */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void firstStart() {
        if (site.isOffice() || jobs.count() > 0 || services.count() > 0) return;
        int i = 0;
        for (String n : FIRST_SERVICES) { ServiceOffering s = new ServiceOffering(); s.name = n; s.sortOrder = ++i; services.save(s); }
        jobs.save(job("AC Technician", "Air-conditioning services", 2, 1));
        jobs.save(job("Company Driver", "Company transport support", 1, 2));
        log.info("Website: added the {} services and 2 job openings the site showed before", FIRST_SERVICES.size());
    }

    private static JobOpening job(String title, String team, int openings, int order) {
        JobOpening j = new JobOpening(); j.title = title; j.team = team; j.openings = openings; j.sortOrder = order; j.employmentType = "Full-time";
        j.updatedAt = java.time.LocalDateTime.now(); j.updatedBy = "System"; return j;
    }
}
