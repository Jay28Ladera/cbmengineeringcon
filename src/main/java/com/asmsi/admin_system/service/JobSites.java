package com.asmsi.admin_system.service;

import com.asmsi.admin_system.accounting.BillingRequestRepository;
import com.asmsi.admin_system.entity.JobOrder;
import com.asmsi.admin_system.entity.OrganizationNode;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.JobOrderRepository;
import com.asmsi.admin_system.repository.OrganizationNodeRepository;
import com.asmsi.admin_system.repository.UserRepository;
import com.asmsi.admin_system.service.FlowService.Step;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Which project manager handles a job order: the one whose box on the Organizational Chart has the job's location.
 * The locations come from the chart, so a new project manager with a new location works at once. One manager can
 * have several ("HQ, Visayas"); a manager without a location handles every job.
 */
@Service("jobSites")
public class JobSites {

    private final OrganizationNodeRepository nodes;
    private final FlowService flows;
    private final UserRepository users;
    private final JobOrderRepository jobs;
    private final BillingRequestRepository requests;

    public JobSites(OrganizationNodeRepository nodes, FlowService flows, UserRepository users, JobOrderRepository jobs, BillingRequestRepository requests) {
        this.nodes = nodes; this.flows = flows; this.users = users; this.jobs = jobs; this.requests = requests;
    }

    /** A location a job can have, with the managers of that location (empty while the position is vacant). */
    public record Site(String name, List<String> managers) {
        public String getLabel() { return name + (managers.isEmpty() ? " (no project manager yet)" : " · " + String.join(", ", managers)); }
    }

    private static List<String> split(String s) {
        return s == null ? List.of() : Arrays.stream(s.split("[,;/]")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }
    private static boolean covers(OrganizationNode n, String site) { return split(n.getSiteAssignment()).stream().anyMatch(x -> x.equalsIgnoreCase(site)); }

    /** The people ticked for the project manager's step; empty while administrators do it. */
    private List<User> managers() { return flows.assigned(Step.BILLREQ_PM) ? flows.people(Step.BILLREQ_PM) : List.of(); }

    /** The boxes of the project managers, vacant ones too. */
    private List<OrganizationNode> boxes(List<User> managers) {
        Set<Long> ids = new HashSet<>();
        managers.forEach(u -> ids.add(u.getId()));
        return nodes.findAllByOrderBySortOrderAscIdAsc().stream().filter(n -> !n.isResigned())
                .filter(n -> n.getAccountUserId() != null && ids.contains(n.getAccountUserId())
                        || PositionStepService.parse(n.getApprovalSteps()).contains(Step.BILLREQ_PM.name())).toList();
    }

    @Transactional(readOnly = true)
    public List<Site> sites() {
        List<User> managers = managers();
        Map<Long, String> names = new HashMap<>();
        managers.forEach(u -> names.put(u.getId(), u.getName()));
        Map<String, Site> out = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (OrganizationNode n : boxes(managers)) for (String s : split(n.getSiteAssignment())) {
            Site x = out.computeIfAbsent(s, k -> new Site(s, new ArrayList<>()));
            String name = n.getAccountUserId() == null ? null : names.get(n.getAccountUserId());
            if (name != null && !x.managers().contains(name)) x.managers().add(name);
        }
        return List.copyOf(out.values());
    }

    /** The job's location as written on the chart, or an error when it is not one of them. */
    public String clean(String site) {
        if (site == null || site.isBlank()) return null;
        return sites().stream().map(Site::name).filter(s -> s.equalsIgnoreCase(site.trim())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Choose a location from the list. Locations come from the project managers on the Organizational Chart."));
    }

    /** The project managers who approve for a job at this location; the administrators when the location has none. */
    @Transactional(readOnly = true)
    public List<User> managersOf(String site) {
        List<User> managers = managers();
        if (managers.isEmpty()) return flows.people(Step.BILLREQ_PM); // nobody is ticked: administrators
        if (site == null || site.isBlank()) return managers;
        List<OrganizationNode> boxes = boxes(managers);
        List<User> out = managers.stream().filter(u -> {
            List<OrganizationNode> mine = boxes.stream().filter(n -> u.getId().equals(n.getAccountUserId()) && !split(n.getSiteAssignment()).isEmpty()).toList();
            return mine.isEmpty() || mine.stream().anyMatch(n -> covers(n, site));
        }).toList();
        return !out.isEmpty() ? out : users.findByIsApprovedTrueOrderByNameAsc().stream().filter(u -> AccessService.isAdminRole(u.getRole())).toList();
    }

    public boolean handles(User u, String site) { return u != null && managersOf(site).stream().anyMatch(m -> m.getId().equals(u.getId())); }

    public String names(String site) { return String.join(", ", managersOf(site).stream().map(User::getName).toList()); }

    /** Billing requests that wait for this project manager. */
    @Transactional(readOnly = true)
    public long waitingFor(User u) {
        Map<Long, Long> count = new HashMap<>();
        requests.findByStatusOrderByIdAsc("WAIT_PM").forEach(r -> count.merge(r.jobOrderId, 1L, Long::sum));
        Map<String, Boolean> mine = new HashMap<>();
        long n = 0;
        for (JobOrder j : jobs.findAllById(count.keySet()))
            if (mine.computeIfAbsent(j.getSite() == null ? "" : j.getSite(), s -> handles(u, s))) n += count.get(j.getId());
        return n;
    }
}
