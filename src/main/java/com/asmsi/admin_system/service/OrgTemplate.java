package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.OrgChartBackup;
import com.asmsi.admin_system.entity.OrganizationNode;
import com.asmsi.admin_system.entity.OrganizationReporting;
import com.asmsi.admin_system.repository.OrgChartBackupRepository;
import com.asmsi.admin_system.repository.OrganizationNodeRepository;
import com.asmsi.admin_system.repository.OrganizationReportingRepository;
import com.asmsi.admin_system.repository.UserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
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
    private final OrgChartBackupRepository backups;
    private final UserRepository users;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;

    public OrgTemplate(OrganizationNodeRepository nodes, PositionStepService steps, OrganizationReportingRepository reporting, AccessService access,
                       OrgChartBackupRepository backups, UserRepository users, ObjectMapper json, JdbcTemplate jdbc) {
        this.nodes = nodes; this.steps = steps; this.reporting = reporting; this.access = access; this.backups = backups; this.users = users; this.json = json; this.jdbc = jdbc;
    }

    /**
     * Saves the chart, empties it and puts all of CBM's positions on it, vacant. Login accounts, employee records and resigned
     * staff stay; people keep their menu access until they are in a box again.
     */
    @Transactional
    public int startOver(boolean publish, String by) {
        int gone = clear(by);
        apply(BOXES.stream().map(Box::key).toList(), publish);
        return gone;
    }

    /** The boxes and "also reports to" lines of a saved chart. */
    public record Saved(List<OrganizationNode> boxes, List<long[]> also) {}

    /** A chart that can be put back. The key is the backup's number, or "tx-" and the save in the audit trail. */
    public record SavedChart(String key, LocalDateTime savedAt, String savedBy, int boxes, int people) {}

    @Transactional(readOnly = true)
    public List<SavedChart> saved() {
        List<SavedChart> out = new ArrayList<>();
        for (OrgChartBackup b : backups.findAllByOrderBySavedAtDescIdDesc())
            out.add(new SavedChart(String.valueOf(b.getId()), b.getSavedAt(), b.getSavedBy(), b.getBoxes(), b.getPeople()));
        // charts removed before backups were made: the audit trail has every deleted box in full
        out.addAll(jdbc.query("select tx, max(at) at, max(user_name) who, count(*) boxes, sum(case when changes like ? then 1 else 0 end) people from sys_audit d"
                        + " where entity = 'OrganizationNode' and action = 'DELETE' and tx is not null"
                        + " and not exists (select 1 from sys_audit b where b.tx = d.tx and b.entity = 'OrgChartBackup') group by tx having count(*) > 1",
                (rs, i) -> new SavedChart("tx-" + rs.getString("tx"), rs.getTimestamp("at").toLocalDateTime(), rs.getString("who"), rs.getInt("boxes"), rs.getInt("people")),
                "%personName" + SEP + "%"));
        out.sort(Comparator.comparing(SavedChart::savedAt).reversed());
        return out;
    }

    /** Between the field, the old and the new value in the audit trail. */
    private static final char SEP = '\u001f';

    private JsonNode fromAudit(String tx) {
        ObjectNode data = json.createObjectNode();
        ArrayNode boxes = data.putArray("boxes"), also = data.putArray("also");
        jdbc.query("select entity, entity_id, changes from sys_audit where tx = ? and action = 'DELETE' and entity in ('OrganizationNode', 'OrganizationReporting') order by id", rs -> {
            ObjectNode x = json.createObjectNode();
            for (String line : Objects.toString(rs.getString("changes"), "").split("\n")) {
                String[] p = line.split(String.valueOf(SEP), -1);
                if (p.length == 3) x.put(p[0], p[2]);
            }
            if ("OrganizationNode".equals(rs.getString("entity"))) { x.put("id", rs.getString("entity_id")); boxes.add(x); }
            else also.addArray().add(x.path("supervisorId").asLong()).add(x.path("memberId").asLong());
        }, tx);
        return data;
    }

    /** Puts a saved chart back. The chart there now is saved first, so this can be undone the same way. */
    @Transactional
    public int restore(String key, String by) {
        if (saved().stream().noneMatch(s -> s.key().equals(key))) throw new IllegalArgumentException("That saved chart no longer exists.");
        JsonNode data;
        try { data = key.startsWith("tx-") ? fromAudit(key.substring(3)) : json.readTree(backups.findById(Long.valueOf(key)).orElseThrow().getData()); }
        catch (JsonProcessingException e) { throw new IllegalStateException("The saved chart can't be read.", e); }
        clear(by);
        Map<Long, OrganizationNode> now = new LinkedHashMap<>();   // old number of each box -> the new box
        Map<Long, Long> up = new HashMap<>();
        for (JsonNode x : data.path("boxes")) {
            Long old = x.path("id").asLong();
            ((ObjectNode) x).remove("id"); // saved as a new box
            OrganizationNode n = json.convertValue(x, OrganizationNode.class);
            if (n.getParentId() != null) up.put(old, n.getParentId());
            n.setParentId(null);
            if (n.getAccountUserId() != null && !users.existsById(n.getAccountUserId())) n.setAccountUserId(null);
            now.put(old, nodes.save(n));
        }
        up.forEach((box, parent) -> { if (now.containsKey(parent)) { OrganizationNode n = now.get(box); n.setParentId(now.get(parent).getId()); nodes.save(n); } });
        for (JsonNode x : data.path("also")) {
            OrganizationNode s = now.get(x.path(0).asLong()), m = now.get(x.path(1).asLong());
            if (s != null && m != null) reporting.save(new OrganizationReporting(s.getId(), m.getId()));
        }
        steps.sync();
        return now.size();
    }

    /** Saves the chart, then removes every box except resigned staff. */
    private int clear(String by) {
        List<OrganizationNode> all = nodes.findAll(), gone = all.stream().filter(n -> !n.isResigned()).toList();
        Set<Long> ids = new HashSet<>();
        for (OrganizationNode n : gone) { ids.add(n.getId()); access.keepAccess(n); }
        List<OrganizationReporting> lines = reporting.findAll().stream().filter(r -> ids.contains(r.getMemberId()) || ids.contains(r.getSupervisorId())).toList();
        if (!gone.isEmpty()) try {
            backups.save(new OrgChartBackup(by, gone.size(), (int) gone.stream().filter(n -> !blank(n.getPersonName())).count(),
                    json.writeValueAsString(new Saved(gone, lines.stream().map(r -> new long[]{r.getSupervisorId(), r.getMemberId()}).toList()))));
        } catch (JsonProcessingException e) { throw new IllegalStateException("The chart couldn't be saved, so nothing was removed.", e); }
        reporting.deleteAll(lines);
        for (OrganizationNode n : all) if (n.isResigned() && ids.contains(n.getParentId())) { n.setParentId(null); nodes.save(n); }
        nodes.deleteAll(gone);
        nodes.flush();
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
