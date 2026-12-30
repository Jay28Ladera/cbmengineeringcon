package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.OrgChartBackup;
import com.asmsi.admin_system.entity.OrganizationNode;
import com.asmsi.admin_system.entity.OrganizationReporting;
import com.asmsi.admin_system.entity.Employee;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.EmployeeRepository;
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
        b.add(new Box("ASSD", "ASSD Head", ADMIN, "HQ", "OM", "FIN", /* no finance box on this chart */ List.of("assd head", "assd manager", "admin manager")));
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
    private final EmployeeRepository employees;

    public OrgTemplate(OrganizationNodeRepository nodes, PositionStepService steps, OrganizationReportingRepository reporting, AccessService access,
                       OrgChartBackupRepository backups, UserRepository users, ObjectMapper json, JdbcTemplate jdbc, EmployeeRepository employees) {
        this.nodes = nodes; this.steps = steps; this.reporting = reporting; this.access = access; this.backups = backups; this.users = users; this.json = json; this.jdbc = jdbc; this.employees = employees;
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

    // ------------------------------------------------------------------ the people, moved to the new chart

    /** @param kept on the old chart: when not placed in a position, they stay as an extra box */
    public record Person(String name, String info, List<String> stepLabels, boolean kept, OrganizationNode details) {}
    /** Everyone who can be placed, and who is suggested for each position (by position and location). */
    public record Placing(List<Person> people, Map<String, String> suggested) {}

    @Transactional(readOnly = true)
    public Placing placing() {
        List<OrganizationNode> chart = nodes.findAllByOrderBySortOrderAscIdAsc().stream().filter(n -> !n.isResigned()).toList();
        boolean named = chart.stream().anyMatch(n -> !blank(n.getPersonName()));
        // already emptied: the people come from the last chart that had some
        List<OrganizationNode> old = named ? chart : saved().stream().filter(s -> s.people() > 0).findFirst().map(this::boxesOf).orElse(List.of());
        List<Person> people = new ArrayList<>();
        Set<String> names = new HashSet<>();
        Set<Long> logins = new HashSet<>();
        for (OrganizationNode n : old) {
            if (blank(n.getPersonName()) || !names.add(normal(n.getPersonName()))) continue;
            if (n.getAccountUserId() != null) logins.add(n.getAccountUserId());
            people.add(new Person(n.getPersonName().trim(), n.getTitle() + (blank(n.getSiteAssignment()) ? "" : " · " + n.getSiteAssignment()),
                    PositionStepService.labels(PositionStepService.parse(n.getApprovalSteps())), true, n));
        }
        for (Employee e : employees.findByActiveTrue()) {
            if (blank(e.getFullName()) || !names.add(normal(e.getFullName()))) continue;
            OrganizationNode n = new OrganizationNode();
            n.setPersonName(e.getFullName().trim()); n.setEmployeeId(e.getEmployeeNo()); n.setDateHired(e.getDateHired());
            people.add(new Person(n.getPersonName(), "Employee record" + (blank(e.getPosition()) ? "" : " · " + e.getPosition()), List.of(), false, n));
        }
        for (User u : users.findByIsApprovedTrueOrderByNameAsc()) {
            if (blank(u.getName()) || logins.contains(u.getId()) || !names.add(normal(u.getName()))) continue;
            OrganizationNode n = new OrganizationNode();
            n.setPersonName(u.getName().trim()); n.setEmailAddress(u.getEmail()); n.setAccountUserId(u.getId());
            people.add(new Person(n.getPersonName(), "Login account", List.of(), false, n));
        }
        Map<String, String> suggested = new HashMap<>();
        Set<String> used = new HashSet<>();
        for (Row r : rows(old.stream().filter(n -> !blank(n.getPersonName())).toList()))
            if (r.found() != null && used.add(normal(r.found().getPersonName()))) suggested.put(r.box().key(), r.found().getPersonName().trim());
        return new Placing(people, suggested);
    }

    public record Placed(int placed, int extra) {}

    /**
     * Replaces the chart with CBM's own and puts the people in it with their details and login. A name nobody has yet is
     * written as typed. People of the old chart without a position stay as extra boxes, unless they are left off.
     */
    @Transactional
    public Placed startOver(Map<String, String> names, Set<String> leaveOff, boolean publish, String by) {
        List<Person> people = placing().people();
        Map<String, Person> byName = new HashMap<>();
        people.forEach(p -> byName.put(normal(p.name()), p));
        Map<String, String> at = new LinkedHashMap<>();   // person -> position
        Map<String, String> typed = new HashMap<>();
        for (Box b : BOXES) {
            String name = names.get(b.key());
            if (blank(name)) continue;
            name = name.trim();
            if (name.length() > 160) throw new IllegalArgumentException("A name can have up to 160 letters.");
            if (normal(name).isEmpty()) throw new IllegalArgumentException("\"" + name + "\" is not a name.");
            if (at.putIfAbsent(normal(name), b.key()) != null) throw new IllegalArgumentException(name + " is in two positions. Choose one, nothing was changed.");
            typed.put(normal(name), name);
        }
        clear(by);
        Map<String, Long> boxes = apply(BOXES.stream().map(Box::key).toList(), publish).at();
        Set<Long> loginsUsed = new HashSet<>();
        for (String p : at.keySet()) if (byName.containsKey(p) && byName.get(p).details().getAccountUserId() != null) loginsUsed.add(byName.get(p).details().getAccountUserId());
        Map<Long, Long> moved = new HashMap<>();   // old box -> new box, for the supervisors of extra boxes
        at.forEach((p, key) -> {
            OrganizationNode n = nodes.findById(boxes.get(key)).orElseThrow();
            Person who = byName.get(p);
            if (who == null) n.setPersonName(typed.get(p));
            else { details(who.details(), n); if (who.details().getId() != null) moved.put(who.details().getId(), n.getId()); }
            findLogin(n, loginsUsed);
            nodes.save(n);
        });
        List<Person> extra = people.stream().filter(p -> p.kept() && !at.containsKey(normal(p.name())) && !leaveOff.contains(p.name())).toList();
        Map<OrganizationNode, Long> up = new LinkedHashMap<>();
        for (Person p : extra) {
            OrganizationNode o = p.details(), n = new OrganizationNode();
            n.setTitle(o.getTitle()); n.setDepartment(o.getDepartment()); n.setSiteAssignment(o.getSiteAssignment()); n.setApprovalSteps(o.getApprovalSteps());
            n.setPublished(o.isPublished()); n.setSortOrder(BOXES.size() + 1);
            details(o, n);
            n = nodes.save(n);
            if (o.getId() != null) moved.put(o.getId(), n.getId());
            up.put(n, o.getParentId());
        }
        // under the old supervisor when that person is still on the chart, otherwise under the operations manager
        up.forEach((n, old) -> {
            Long parent = old == null ? null : moved.get(old);
            n.setParentId(parent == null || leadsTo(parent, n.getId()) ? boxes.get("OM") : parent);
            nodes.save(n);
        });
        steps.sync();
        return new Placed(at.size(), extra.size());
    }

    /** What belongs to the person, not to the position. */
    private void details(OrganizationNode from, OrganizationNode to) {
        to.setPersonName(from.getPersonName()); to.setPhotoUrl(from.getPhotoUrl()); to.setEmailAddress(from.getEmailAddress());
        to.setContactNumber(from.getContactNumber()); to.setEmployeeId(from.getEmployeeId()); to.setDateHired(from.getDateHired());
        to.setProfession(from.getProfession()); to.setLicenseNumber(from.getLicenseNumber()); to.setLicenseExpiry(from.getLicenseExpiry());
        to.setAccountUserId(from.getAccountUserId() != null && users.existsById(from.getAccountUserId()) ? from.getAccountUserId() : null);
    }

    /** Links the one login account with exactly this name or email, when no one else on the chart uses it. */
    private void findLogin(OrganizationNode n, Set<Long> used) {
        if (n.getAccountUserId() != null) return;
        List<User> same = users.findByIsApprovedTrueOrderByNameAsc().stream().filter(u -> !used.contains(u.getId()))
                .filter(u -> normal(u.getName()).equals(normal(n.getPersonName())) || !blank(n.getEmailAddress()) && n.getEmailAddress().trim().equalsIgnoreCase(u.getEmail())).toList();
        if (same.size() != 1) return;
        n.setAccountUserId(same.get(0).getId()); used.add(same.get(0).getId());
        if (blank(n.getEmailAddress())) n.setEmailAddress(same.get(0).getEmail());
    }

    private static String normal(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim(); }

    private JsonNode read(String key) {
        try { return key.startsWith("tx-") ? fromAudit(key.substring(3)) : json.readTree(backups.findById(Long.valueOf(key)).orElseThrow().getData()); }
        catch (JsonProcessingException e) { throw new IllegalStateException("The saved chart can't be read.", e); }
    }

    /** The boxes of a saved chart, with their old numbers. */
    private List<OrganizationNode> boxesOf(SavedChart s) {
        List<OrganizationNode> out = new ArrayList<>();
        for (JsonNode x : read(s.key()).path("boxes")) out.add(json.convertValue(x, OrganizationNode.class));
        return out;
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
        JsonNode data = read(key);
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
    public List<Row> rows() { return rows(nodes.findAllByOrderBySortOrderAscIdAsc().stream().filter(n -> !n.isResigned()).toList()); }

    private static List<Row> rows(List<OrganizationNode> chart) {
        List<OrganizationNode> free = new ArrayList<>(chart);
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

    public record Added(int added, int updated, Map<String, Long> at) {}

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
        return new Added(added, updated, at);
    }

    /** True when following the supervisors up from one box reaches the other (that would make a loop). */
    private boolean leadsTo(Long from, Long target) {
        Set<Long> seen = new HashSet<>();
        for (Long at = from; at != null && seen.add(at); at = nodes.findById(at).map(OrganizationNode::getParentId).orElse(null)) if (at.equals(target)) return true;
        return false;
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
