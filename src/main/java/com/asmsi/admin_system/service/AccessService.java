package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.DepartmentAccessRepository;
import com.asmsi.admin_system.repository.OrganizationNodeRepository;
import com.asmsi.admin_system.repository.UserAccessRepository;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Works out which modules a person can open.
 *
 *  1. Admins (role admin / ceo): everything.
 *  2. Custom access set by an admin on the Users page: exactly those modules.
 *  3. Otherwise, the department of their box on the Organizational Chart, using the table on
 *     Administration → Department Access (or suggested defaults if that department hasn't been saved yet).
 *  4. Accounts not linked to anyone on the chart keep full staff access, so existing accounts
 *     aren't locked out; the Users page flags them so an admin can link them or set access.
 *
 * The result is cached in the session and recalculated after any access change.
 */
@Service
public class AccessService {

    public static final Set<AccessModule> ALL = Collections.unmodifiableSet(EnumSet.allOf(AccessModule.class));
    private static final String SESSION_KEY = "cbm.access";

    /** Bumped on every access change so cached session values are recalculated. */
    private final AtomicLong version = new AtomicLong(1);

    private final UserAccessRepository userAccess;
    private final DepartmentAccessRepository departmentAccess;
    private final OrganizationNodeRepository nodes;

    public AccessService(UserAccessRepository userAccess, DepartmentAccessRepository departmentAccess,
                         OrganizationNodeRepository nodes) {
        this.userAccess = userAccess;
        this.departmentAccess = departmentAccess;
        this.nodes = nodes;
    }

    /** What a person can open, and why (shown on the Users page). */
    public record Access(boolean admin, Set<AccessModule> modules, String source, String department, Set<String> off) implements java.io.Serializable {
        public Access(boolean admin, Set<AccessModule> modules, String source, String department) { this(admin, modules, source, department, Set.of()); }
        /** The page is not one of those switched off inside its module. */
        public boolean opens(String url) { if (admin || off.isEmpty()) return true; String p = PortalPages.of(url); return p == null || !off.contains(p); }
        private String offNote() { long n = PortalPages.all().stream().filter(i -> modules.contains(i.module()) && off.contains(i.path())).count(); return n == 0 ? "" : " (" + n + (n == 1 ? " page" : " pages") + " off)"; }
        public boolean can(AccessModule m) { return admin || modules.contains(m); }
        public Set<String> keys() { return modules.stream().map(Enum::name).collect(Collectors.toSet()); }
        public String summary() {
            if (admin) return "Full access (admin)";
            if (modules.isEmpty()) return "Dashboard and org chart only";
            if (modules.size() == ALL.size()) return "All modules" + offNote();
            return modules.stream().map(AccessModule::getLabel).collect(Collectors.joining(", ")) + offNote();
        }
    }

    private record Cached(long version, Long userId, Access access) implements java.io.Serializable {}

    public void changed() { version.incrementAndGet(); deptOff.clear(); }

    private final java.util.concurrent.ConcurrentHashMap<String, Set<String>> deptOff = new java.util.concurrent.ConcurrentHashMap<>();
    /** Pages switched off for a department. */
    public Set<String> departmentOff(String department) {
        return deptOff.computeIfAbsent(DepartmentAccess.keyOf(department), k -> departmentAccess.findByDepartmentKey(k).or(() -> k.contains("safety") ? engineering() : Optional.empty())
                .map(d -> PortalPages.parse(d.getPagesOff())).orElse(Set.of()));
    }
    private Optional<DepartmentAccess> engineering() {
        return departmentAccess.findAll().stream().filter(d -> d.getDepartmentKey().contains("engineer")).findFirst();
    }

    public long version() { return version.get(); }

    // ------------------------------------------------------------------ heads

    /** Who has people under them on the chart: modules by login, and the heads of each department by name. */
    private record Heads(long version, long at, Map<Long, Set<AccessModule>> access, Map<String, List<String>> names) {}
    private volatile Heads heads;

    /** What someone with boxes under them opens: all of their own department and of every team below. Null for the others. */
    public Set<AccessModule> headAccess(Long userId) { return userId == null ? null : heads().access().get(userId); }

    /** The heads in a department, by department key. */
    public Map<String, List<String>> headNames() { return heads().names(); }

    private Heads heads() {
        Heads h = heads;
        long v = version.get();
        if (h != null && h.version() == v && System.nanoTime() - h.at() < 10_000_000_000L) return h;
        List<OrganizationNode> chart = nodes.findAllByOrderBySortOrderAscIdAsc().stream().filter(n -> !n.isResigned()).toList();
        Map<Long, List<OrganizationNode>> under = new HashMap<>();
        for (OrganizationNode n : chart) if (n.getParentId() != null) under.computeIfAbsent(n.getParentId(), k -> new ArrayList<>()).add(n);
        Map<String, DepartmentAccess> saved = new HashMap<>();
        departmentAccess.findAll().forEach(d -> saved.put(d.getDepartmentKey(), d));
        Map<String, Set<AccessModule>> byDept = new HashMap<>();
        Map<Long, Set<AccessModule>> access = new HashMap<>();
        Map<String, List<String>> names = new HashMap<>();
        for (OrganizationNode n : chart) {
            if (!under.containsKey(n.getId())) continue;
            String own = DepartmentAccess.keyOf(n.getDepartment());
            if (!own.isEmpty()) names.computeIfAbsent(own, k -> new ArrayList<>())
                    .add((n.getPersonName() == null || n.getPersonName().isBlank() ? "Vacant" : n.getPersonName().trim()) + " (" + n.getTitle() + ")");
            if (n.getAccountUserId() == null) continue;
            Set<AccessModule> all = access.computeIfAbsent(n.getAccountUserId(), k -> EnumSet.noneOf(AccessModule.class));
            Set<Long> seen = new HashSet<>();
            Deque<OrganizationNode> next = new ArrayDeque<>(List.of(n));
            while (!next.isEmpty()) {
                OrganizationNode x = next.pop();
                if (!seen.add(x.getId())) continue;
                String d = DepartmentAccess.keyOf(x.getDepartment());
                if (!d.isEmpty()) all.addAll(byDept.computeIfAbsent(d, k -> headModules(k, saved.get(k))));
                next.addAll(under.getOrDefault(x.getId(), List.of()));
            }
        }
        return heads = new Heads(v, System.nanoTime(), access, names);
    }

    /** Modules of a department's heads: as ticked, or everything usual for the department until they are ticked. */
    public Set<AccessModule> headModules(String department, DepartmentAccess saved) {
        if (saved != null && saved.getHeadModules() != null) return parse(saved.getHeadModules());
        Set<AccessModule> m = EnumSet.noneOf(AccessModule.class);
        m.addAll(departmentModules(department)); m.addAll(suggested(department));
        return m;
    }

    /** Access for the signed-in user, cached in the session. */
    public Access current(User user, HttpSession session) {
        if (user == null) return new Access(false, Set.of(), "Not signed in", null);
        if (session != null) {
            Object c = session.getAttribute(SESSION_KEY);
            if (c instanceof Cached cached && cached.version == version.get() && Objects.equals(cached.userId, user.getId())) {
                return cached.access;
            }
        }
        Access access = forUser(user);
        if (session != null) session.setAttribute(SESSION_KEY, new Cached(version.get(), user.getId(), access));
        return access;
    }

    public Access forUser(User user) {
        return forUser(user, () -> userAccess.findById(user.getId()).orElse(null), nodes.findByAccountUserId(user.getId()), this::departmentModules);
    }

    /**
     * Same, from data already loaded: the person's saved access, their boxes on the org chart, and a lookup of department
     * modules. The Users page loads these for everyone at once instead of a few queries per person.
     */
    public Access forUser(User user, java.util.function.Supplier<UserAccess> saved, List<OrganizationNode> boxes,
                          java.util.function.Function<String, Set<AccessModule>> deptModules) {
        String dept = departmentOf(boxes);
        if (isAdminRole(user.getRole())) return new Access(true, ALL, "Admin", dept);
        UserAccess ua = saved.get();
        if (ua != null && !ua.isFollowDepartment()) {
            return new Access(false, parse(ua.getModules()), "Custom", dept, PortalPages.parse(ua.getPagesOff()));
        }
        Set<AccessModule> head = headAccess(user.getId());
        if (head != null) return new Access(false, head, "Head", dept); // every page of their modules
        if (dept != null) {
            return new Access(false, deptModules.apply(dept), "Department", dept, departmentOff(dept));
        }
        if (boxes.stream().anyMatch(n -> !n.isResigned())) {
            // On the chart but no department written on their box.
            return new Access(false, Set.of(), "No department", null);
        }
        String last = ua == null ? null : ua.getLastDepartment();
        if (last != null) return last.isBlank() ? new Access(false, Set.of(), "No department", null)
                : new Access(false, deptModules.apply(last), "Last department", last, departmentOff(last));
        return new Access(false, ALL, "Not on org chart", null);
    }

    /** People not in a box now whose menu access still comes from this department, their last one. */
    public long stillUsing(String department) {
        String key = DepartmentAccess.keyOf(department);
        return userAccess.findAll().stream().filter(a -> a.isFollowDepartment() && a.getLastDepartment() != null && DepartmentAccess.keyOf(a.getLastDepartment()).equals(key))
                .filter(a -> !isLinked(a.getUserId())).count();
    }

    /** Call before a box is deleted: the person linked to it keeps the menu access they have. */
    public void keepAccess(OrganizationNode box) {
        Long id = box.getAccountUserId();
        if (id == null || box.isResigned()) return;
        String d = departmentOf(id);
        UserAccess ua = userAccess.findById(id).orElse(new UserAccess(id));
        ua.setLastDepartment(d == null ? "" : d);
        userAccess.save(ua);
    }

    /** Department written on the person's (non-resigned) box on the org chart, if any. */
    public String departmentOf(Long userId) {
        if (userId == null) return null;
        return departmentOf(nodes.findByAccountUserId(userId));
    }

    private static String departmentOf(List<OrganizationNode> boxes) {
        return boxes.stream()
                .filter(n -> !n.isResigned())
                .map(OrganizationNode::getDepartment)
                .filter(d -> d != null && !d.isBlank())
                .findFirst().orElse(null);
    }

    public boolean isLinked(Long userId) {
        return userId != null && nodes.findByAccountUserId(userId).stream().anyMatch(n -> !n.isResigned());
    }

    /** Saved modules for a department, or suggested defaults if it hasn't been saved yet. */
    public Set<AccessModule> departmentModules(String department) {
        return departmentAccess.findByDepartmentKey(DepartmentAccess.keyOf(department))
                .map(d -> { Set<AccessModule> m = parse(d.getModules()); if (!d.isSalesSet() && isSales(d.getDepartmentKey())) m.add(AccessModule.SALES); return m; })
                // Safety works under Engineering: until it has its own ticks it opens what Engineering opens
                .orElseGet(() -> DepartmentAccess.keyOf(department).contains("safety")
                        ? engineering().map(d -> parse(d.getModules())).orElseGet(() -> suggested("engineering")) : suggested(department));
    }

    public boolean isSaved(String department) {
        return departmentAccess.findByDepartmentKey(DepartmentAccess.keyOf(department)).isPresent();
    }

    private static boolean isSales(String key) { return has(key, "sales", "marketing", "business dev"); }

    /** Starting suggestion for a department, based on words in its name. Admins can change it. */
    public static Set<AccessModule> suggested(String department) {
        String d = DepartmentAccess.keyOf(department);
        EnumSet<AccessModule> s = EnumSet.noneOf(AccessModule.class);
        if (d.isEmpty()) return s;
        if (has(d, "management", "executive", "general manager", "owner", "president")) return EnumSet.allOf(AccessModule.class);
        if (has(d, "engineer", "project", "operation", "implement", "technical", "site", "construction", "hvac", "electrical", "mechanical", "safety", "quality", "qa")) {
            s.add(AccessModule.INQUIRY); s.add(AccessModule.IMPLEMENTATION);
        }
        if (has(d, "quantity survey", "qs")) { s.add(AccessModule.INQUIRY); s.add(AccessModule.IMPLEMENTATION); s.add(AccessModule.PURCHASING); }
        if (has(d, "sales", "marketing", "business", "estimat")) s.add(AccessModule.INQUIRY);
        if (isSales(d)) s.add(AccessModule.SALES);
        if (has(d, "purchas", "procure", "supply")) { s.add(AccessModule.PURCHASING); s.add(AccessModule.INVENTORY); }
        if (has(d, "store", "retail", "cashier")) s.add(AccessModule.POS);
        if (has(d, "warehouse", "inventory", "logistic", "stock")) s.add(AccessModule.INVENTORY);
        if (has(d, "financ", "account", "billing", "treasur")) { s.add(AccessModule.ACCOUNTING); s.add(AccessModule.REPORTS); }
        if (has(d, "admin")) { s.add(AccessModule.PURCHASING); s.add(AccessModule.ACCOUNTING); }
        if (has(d, "human", "hr", "personnel", "payroll")) s.add(AccessModule.HR);
        return s;
    }

    private static boolean has(String text, String... words) {
        for (String w : words) {
            if (w.length() <= 3 ? Arrays.asList(text.split("[^a-z]+")).contains(w) : text.contains(w)) return true;
        }
        return false;
    }

    public static Set<AccessModule> parse(String csv) {
        EnumSet<AccessModule> set = EnumSet.noneOf(AccessModule.class);
        if (csv == null) return set;
        for (String part : csv.split(",")) {
            AccessModule m = AccessModule.parse(part);
            if (m != null) set.add(m);
        }
        return set;
    }

    public static String join(Collection<AccessModule> modules) {
        return modules.stream().sorted().map(Enum::name).collect(Collectors.joining(","));
    }

    public static boolean isAdminRole(String role) {
        if (role == null) return false;
        String r = role.replace("ROLE_", "");
        return r.equalsIgnoreCase("admin") || r.equalsIgnoreCase("ceo");
    }
}
