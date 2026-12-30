package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.OrganizationNode;
import com.asmsi.admin_system.repository.OrganizationNodeRepository;
import com.asmsi.admin_system.repository.OrganizationReportingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * CBM's own organizational chart (Carl, December 2026), with every box vacant: the names, emails and the rest are
 * filled in on the chart. Boxes already on the chart are recognised by position and location and are not doubled.
 */
@Service
public class OrgTemplate {

    /** @param words a title is this position when it has one of these; the usual steps come from {@link PositionStepService} */
    public record Box(String key, String title, String department, String site, String reportsTo, String steps, List<String> words) {}
    public record Row(Box box, int level, List<String> stepLabels, OrganizationNode found) {}

    private static final String PROJECT = "Project Implementation", ADMIN = "Administrative and Support Services";
    private static final List<String> SITE_ENGR = List.of("site engineer", "site engr"), PC = List.of("pc sup", "pc supervisor", "project coordinator", "site supervisor"),
            SERVICE = List.of("service engineer", "service engr"), SAFETY = List.of("safety officer"), WAREHOUSE = List.of("admin warehouse", "admin wh"),
            LIAISON = List.of("liaison"), STAFF = List.of("assd staff"), SALES = List.of("sales");
    private static final List<Box> BOXES = boxes();

    /** The three headings under the operations manager. */
    private static String heading(Box b) {
        if (!"OM".equals(b.reportsTo())) return null;
        return switch (b.department()) {
            case PROJECT, "Safety" -> PROJECT;
            case "Quality Assurance", "Warehouse" -> "Site Support";
            default -> "Administrative and Support Services Department (ASSD)";
        };
    }

    private static List<Box> boxes() {
        List<Box> b = new ArrayList<>();
        b.add(new Box("GM", "General Manager", "Management", "HQ", null, "GM", List.of("general manager", "ceo", "gm")));
        b.add(new Box("OM", "Operations Manager", "Operations", "HQ", "GM", "OM", List.of("operations manager", "operation manager")));
        b.add(new Box("PM_HQ", "Project Manager", PROJECT, "HQ", "OM", "PM", List.of("project manager", "pm")));
        b.add(new Box("APM", "Assistant Project Manager", PROJECT, "HQ", "PM_HQ", null, List.of("assistant project manager", "assistant pm")));
        for (int i = 1; i <= 3; i++) engineer(b, "HQ", i, "APM");
        b.add(new Box("PM_MNL", "Project Manager", PROJECT, "Manila", "OM", "PM", List.of("project manager", "pm")));
        for (int i = 1; i <= 3; i++) engineer(b, "Manila", i, "PM_MNL");
        b.add(new Box("MSM", "Maintenance / Safety Manager", "Safety", "HQ", "OM", null, List.of("safety manager", "maintenance manager")));
        for (String s : List.of("HQ", "Manila")) b.add(new Box("SVC_" + s, "Service Engineer", PROJECT, s, "MSM", null, SERVICE));
        for (String s : List.of("Manila", "Visayas")) b.add(new Box("SO_" + s, "Safety Officer", "Safety", s, "MSM", null, SAFETY));
        b.add(new Box("QC", "Quality Control (QC)", "Quality Assurance", "HQ", "OM", null, List.of("quality control", "qc")));
        b.add(new Box("QA", "Quality Assurance (QA)", "Quality Assurance", "HQ", "OM", "QA", List.of("quality assurance", "qa")));
        for (String s : List.of("Visayas", "Manila")) {
            b.add(new Box("AW_" + s, "Admin / Warehouse", "Warehouse", s, "OM", null, WAREHOUSE));
            b.add(new Box("WL_" + s, "Warehouse / Liaison", "Warehouse", s, "AW_" + s, null, LIAISON));
        }
        b.add(new Box("ASSD", "ASSD Head", ADMIN, "HQ", "OM", null, List.of("assd head", "assd manager", "admin manager")));
        b.add(new Box("HR", "HR Staff", "Human Resources", "HQ", "ASSD", "HR", List.of("hr", "human resource", "human resources")));
        for (int i = 1; i <= 3; i++) b.add(new Box("ASSD_" + i, "ASSD Staff", ADMIN, "HQ", "ASSD", null, STAFF));
        b.add(new Box("SALES_1", "Sales", "Sales", "Mandaue", "OM", null, SALES));
        b.add(new Box("SALES_2", "Sales", "Sales", "Manila", "OM", null, SALES));
        b.add(new Box("SALES_3", "Sales", "Sales", "Mandaue", "OM", null, SALES));
        return List.copyOf(b);
    }

    private static void engineer(List<Box> b, String site, int i, String under) {
        String k = site + "_" + i;
        b.add(new Box("SE_" + k, "Site Engineer", PROJECT, site, under, null, SITE_ENGR));
        b.add(new Box("PC_" + k, "PC / Supervisor", PROJECT, site, "SE_" + k, null, PC));
    }

    private final OrganizationNodeRepository nodes;
    private final PositionStepService steps;
    private final OrganizationReportingRepository reporting;
    private final AccessService access;

    public OrgTemplate(OrganizationNodeRepository nodes, PositionStepService steps, OrganizationReportingRepository reporting, AccessService access) {
        this.nodes = nodes; this.steps = steps; this.reporting = reporting; this.access = access;
    }

    /**
     * Empties the chart and puts all of CBM's positions on it, vacant. Login accounts, employee records and resigned
     * staff stay; people keep their menu access until they are in a box again.
     */
    @Transactional
    public int startOver(boolean publish) {
        List<OrganizationNode> all = nodes.findAll(), gone = all.stream().filter(n -> !n.isResigned()).toList();
        Set<Long> ids = new HashSet<>();
        for (OrganizationNode n : gone) { ids.add(n.getId()); access.keepAccess(n); }
        reporting.deleteAll(reporting.findAll().stream().filter(r -> ids.contains(r.getMemberId()) || ids.contains(r.getSupervisorId())).toList());
        for (OrganizationNode n : all) if (n.isResigned() && ids.contains(n.getParentId())) { n.setParentId(null); nodes.save(n); }
        nodes.deleteAll(gone);
        nodes.flush();
        apply(BOXES.stream().map(Box::key).toList(), publish);
        return gone.size();
    }

    public static int size() { return BOXES.size(); }

    // ------------------------------------------------------------------ which boxes are there already

    private static String plain(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim(); }

    static boolean isAssistant(String title) { return (" " + plain(title) + " ").matches(".* (assistant|asst|deputy) .*"); }

    private static boolean samePosition(Box b, OrganizationNode n) {
        if (isAssistant(n.getTitle()) != isAssistant(b.title())) return false;
        String t = " " + plain(n.getTitle()) + " ";
        return b.words().stream().anyMatch(w -> t.contains(" " + w + " "));
    }

    private static String place(String s) {
        String p = plain(s);
        return p.contains("head office") || p.contains("main office") || p.contains("headquarter") ? "hq" : p;
    }

    /** The template with the box that already fills each position; every box on the chart is used once. */
    @Transactional(readOnly = true)
    public List<Row> rows() {
        List<OrganizationNode> free = new ArrayList<>(nodes.findAllByOrderBySortOrderAscIdAsc().stream().filter(n -> !n.isResigned()).toList());
        Map<String, OrganizationNode> found = new HashMap<>();
        // the same location first, then boxes without a location
        for (boolean exact : new boolean[]{true, false})
            for (Box b : BOXES) {
                if (found.containsKey(b.key())) continue;
                boolean only = BOXES.stream().filter(x -> x.words() == b.words() || x.title().equals(b.title())).count() == 1;
                free.stream().filter(n -> samePosition(b, n))
                        .filter(n -> exact ? place(n.getSiteAssignment()).equals(place(b.site())) : only || place(n.getSiteAssignment()).isEmpty())
                        .findFirst().ifPresent(n -> { found.put(b.key(), n); free.remove(n); });
            }
        Map<String, Integer> level = new HashMap<>();
        List<Row> out = new ArrayList<>();
        for (Box b : BOXES) {
            int l = b.reportsTo() == null ? 0 : level.get(b.reportsTo()) + 1;
            level.put(b.key(), l);
            out.add(new Row(b, l, PositionStepService.labels(PositionStepService.usualSteps(b.steps())), found.get(b.key())));
        }
        return out;
    }

    public record Added(int added, int updated) {}

    /**
     * Adds the chosen boxes, vacant. A box already there keeps everything written on it; only a blank location,
     * department or supervisor is filled in, and the managers get the billing step they need.
     */
    @Transactional
    public Added apply(Collection<String> add, boolean publish) {
        Map<String, Long> at = new HashMap<>();
        Map<String, Box> byKey = new HashMap<>();
        int order = 0, added = 0, updated = 0;
        for (Row r : rows()) {
            Box b = r.box();
            byKey.put(b.key(), b);
            order++;
            OrganizationNode n = r.found();
            if (n == null && !add.contains(b.key())) continue;
            // the nearest supervisor of the template that is on the chart
            String up = b.reportsTo();
            while (up != null && !at.containsKey(up)) up = byKey.get(up).reportsTo();
            Long parent = up == null ? null : at.get(up);
            if (n == null) {
                n = new OrganizationNode();
                n.setTitle(b.title()); n.setDepartment(b.department()); n.setSiteAssignment(b.site()); n.setParentId(parent); n.setHeading(heading(b));
                n.setApprovalSteps(PositionStepService.join(PositionStepService.usualSteps(b.steps())));
                n.setSortOrder(order); n.setPublished(publish);
                added++;
            } else {
                boolean change = false;
                if (blank(n.getSiteAssignment())) { n.setSiteAssignment(b.site()); change = true; }
                if (blank(n.getDepartment())) { n.setDepartment(b.department()); change = true; }
                if (n.getParentId() == null && parent != null && !parent.equals(n.getId()) && !leadsTo(parent, n.getId())) { n.setParentId(parent); change = true; }
                if (blank(n.getHeading()) && heading(b) != null && parent != null && parent.equals(n.getParentId())) { n.setHeading(heading(b)); change = true; }
                String billing = "PM".equals(b.steps()) ? "BILLREQ_PM" : "OM".equals(b.steps()) ? "BILLREQ_OM" : null;
                List<String> has = PositionStepService.parse(n.getApprovalSteps());
                if (billing != null && !has.contains(billing)) {
                    List<String> more = new ArrayList<>(has); more.add(billing);
                    n.setApprovalSteps(PositionStepService.join(more)); change = true;
                }
                if (change) updated++;
            }
            at.put(b.key(), nodes.save(n).getId());
        }
        steps.sync();
        return new Added(added, updated);
    }

    /** True when following the supervisors up from one box reaches the other (that would make a loop). */
    private boolean leadsTo(Long from, Long target) {
        Set<Long> seen = new HashSet<>();
        for (Long at = from; at != null && seen.add(at); at = nodes.findById(at).map(OrganizationNode::getParentId).orElse(null)) if (at.equals(target)) return true;
        return false;
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
