package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.FlowAssignment;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.FlowAssignmentRepository;
import com.asmsi.admin_system.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Who is assigned to each step of the company's flows. The people are ticked in Users › Edit, so an
 * assignment can be changed at any time without touching the code.
 *
 * While nobody is ticked for a step, the step falls back to what {@link Fallback} says, so a new step
 * never locks the team out.
 */
@Service("flows")
public class FlowService {

    public enum Fallback { ADMINS, ANYONE, SKIPPED }

    public enum Step {
        QUOTE_CHECK("Checks quotations", "Operations Manager. Quotations go to this person first, then to the approver (General Manager).", Fallback.SKIPPED),
        JO_CREATE("Creates job orders and clears them to proceed", "QS or QA. Administrators can always do this.", Fallback.ANYONE),
        MRF_APPROVE("Approves material requests (MRF)", "Project Manager or Operations Manager. Any one of them can approve.", Fallback.ADMINS),
        MRF_FINAL("Gives final approval on material requests (MRF)", "Optional: the General Manager. Leave everyone unticked and the first approval is enough.", Fallback.SKIPPED),
        BILLREQ_PM("Approves billing requests from the site: first", "Project Manager. For progress billings.", Fallback.ADMINS),
        BILLREQ_OM("Approves billing requests from the site: second", "Operations Manager. After this the client signs the billing letter and it goes to Accounting.", Fallback.ADMINS),
        BILLING_APPROVE("Approves client billings", "Leave everyone unticked to use the people who approve payment vouchers.", Fallback.ADMINS),
        OT_APPROVE("Approves overtime", "Project Manager, Operations Manager and HR. All of them are notified; any one can approve.", Fallback.ADMINS),
        LEAVE_APPROVE("Approves leave", "Operations Manager, HR or Project Manager. Any one of them can approve.", Fallback.ADMINS),
        LOAN_PM("Approves loans and cash advances: first", "Project Manager.", Fallback.ADMINS),
        LOAN_OM("Approves loans and cash advances: second", "Operations Manager.", Fallback.ADMINS),
        LOAN_CEO("Approves loans and cash advances: final", "General Manager. Can approve at any step, also before the PM and OM. HR releases the money after this.", Fallback.ADMINS),
        PAYROLL("Opens pay sheets, rates of deductions and pay rules", "Joan and Carl only. Must also be administrators. While nobody is ticked, every administrator can.", Fallback.ADMINS),
        ACCT_DASHBOARD("Opens the accounting dashboard", "Carl and Joan only. While nobody is ticked, every administrator can.", Fallback.ADMINS),
        PERIOD_OVERRIDE("Closes and overrides accounting periods", "General Manager. Can reopen periods and years, and post into a closed period.", Fallback.ADMINS),
        POS_SUPERVISE("Supervises the store (voids, returns, discounts, prices, stock)", "Store supervisor. Approves at the till with a PIN and sees store costs and reports.", Fallback.ADMINS),
        RATE_HISTORY("Sees rate history", "Carl only. Must also be an administrator. While nobody is ticked, nobody sees it.", Fallback.SKIPPED);

        private final String label, hint;
        private final Fallback fallback;
        Step(String label, String hint, Fallback fallback) { this.label = label; this.hint = hint; this.fallback = fallback; }
        public String getKey() { return name(); }
        public String getLabel() { return label; }
        public String getHint() { return hint; }
        public Fallback getFallback() { return fallback; }

        static Step parse(String v) { try { return valueOf(v); } catch (RuntimeException e) { return null; } }
    }

    private final FlowAssignmentRepository assignments;
    private final UserRepository users;

    @org.springframework.beans.factory.annotation.Autowired private RosterCache roster;

    public FlowService(FlowAssignmentRepository assignments, UserRepository users) {
        this.assignments = assignments; this.users = users;
    }

    /** Ids of the people ticked for a step (kept in memory, see {@link RosterCache}). */
    private Set<Long> ticked(Step step) { return roster.flowSteps().getOrDefault(step.name(), Set.of()); }

    public boolean assigned(Step step) { return !ticked(step).isEmpty(); }

    /** People who do this step: those ticked in Users, or (when nobody is) the administrators. Empty for a skipped step. */
    @Transactional(readOnly = true)
    public List<User> people(Step step) {
        Set<Long> ids = ticked(step);
        if (ids.isEmpty() && step.fallback == Fallback.SKIPPED) return List.of();
        List<User> out = new ArrayList<>();
        for (User u : roster.approvedUsers(users::findByIsApprovedTrueOrderByNameAsc))
            if (ids.isEmpty() ? AccessService.isAdminRole(u.getRole()) : ids.contains(u.getId())) out.add(u);
        return out;
    }

    public boolean can(User u, Step step) {
        if (u == null) return false;
        Set<Long> set = ticked(step);
        if (set.isEmpty()) return switch (step.fallback) {
            case ANYONE -> true;
            case ADMINS -> AccessService.isAdminRole(u.getRole());
            case SKIPPED -> false;
        };
        return set.contains(u.getId());
    }

    /** The people ticked for the step, and always an administrator (so the GM can step in or override). */
    public boolean canOrAdmin(User u, Step step) {
        return u != null && (AccessService.isAdminRole(u.getRole()) || can(u, step));
    }

    /** Past rates of employees: an administrator who is also ticked for it. The other administrators see current rates only. */
    public boolean seesRateHistory(User u) {
        return u != null && AccessService.isAdminRole(u.getRole()) && can(u, Step.RATE_HISTORY);
    }

    /** Pay sheets, locking payroll and pay rules: an administrator ticked for it (Joan and Carl), or any administrator while nobody is. */
    public boolean payroll(User u) { return u != null && AccessService.isAdminRole(u.getRole()) && can(u, Step.PAYROLL); }

    /** Every step this user does. Steps nobody is ticked for go to administrators. */
    public Set<Step> stepsOf(User u) {
        Set<Step> out = EnumSet.noneOf(Step.class);
        if (u == null) return out;
        Set<String> used = new HashSet<>(), mine = new HashSet<>();
        roster.flowSteps().forEach((step, ids) -> { used.add(step); if (ids.contains(u.getId())) mine.add(step); });
        boolean admin = AccessService.isAdminRole(u.getRole());
        for (Step s : Step.values())
            if (mine.contains(s.name()) || (!used.contains(s.name()) && s.fallback != Fallback.SKIPPED && admin)) out.add(s);
        return out;
    }

    /** Same, by step name, for templates and interceptors. */
    public boolean can(User u, String step) { Step s = Step.parse(step); return s != null && can(u, s); }

    public String names(Step step) {
        return String.join(", ", people(step).stream().map(User::getName).toList());
    }

    /** Step names ticked per user, for the Users page. */
    public Map<Long, Set<String>> byUser() {
        Map<Long, Set<String>> out = new HashMap<>();
        for (FlowAssignment a : assignments.findAll()) out.computeIfAbsent(a.userId, k -> new TreeSet<>()).add(a.step);
        return out;
    }

    /** Replaces what one person is ticked for. */
    @Transactional
    public void assign(Long userId, Collection<String> steps) {
        Set<String> want = new HashSet<>();
        if (steps != null) for (String s : steps) if (Step.parse(s) != null) want.add(s);
        for (FlowAssignment a : assignments.findByUserId(userId)) if (!want.remove(a.step)) assignments.delete(a);
        for (String s : want) assignments.save(new FlowAssignment(userId, s));
    }
}
