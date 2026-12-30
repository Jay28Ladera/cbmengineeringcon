package com.asmsi.admin_system.service;

import com.asmsi.admin_system.accounting.PaymentApprover;
import com.asmsi.admin_system.accounting.PaymentApproverRepository;
import com.asmsi.admin_system.entity.FlowAssignment;
import com.asmsi.admin_system.entity.OrganizationNode;
import com.asmsi.admin_system.entity.QuoteApprover;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.inventory.CanvassSigner;
import com.asmsi.admin_system.inventory.CanvassSignerRepository;
import com.asmsi.admin_system.repository.FlowAssignmentRepository;
import com.asmsi.admin_system.repository.OrganizationNodeRepository;
import com.asmsi.admin_system.repository.QuoteApproverRepository;
import com.asmsi.admin_system.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Approval steps that belong to a position on the Organizational Chart. Whoever holds the position (a named box
 * linked to an active login account) gets its steps; when they leave the position, they lose them.
 *
 * The steps are written into the same tables as the ticks in Users, marked "from position", so every screen and
 * email that looks up an approver works the same. Ticks made by hand in Users are never removed here.
 */
@Service
public class PositionStepService {

    public record Duty(String key, String label) {}

    /** A usual position at CBM, its default steps and the position it reports to. */
    public record Standard(String key, String title, String department, String reportsTo, List<String> steps) {}

    /** A usual position, with the boxes already on the chart for it. */
    public record StandardRow(Standard standard, List<String> stepLabels, List<OrganizationNode> found) {}

    public static final String QUOTE = "QUOTE_APPROVE", PAYMENT = "PAYMENT_APPROVE", CANVASS = "CANVASS_";

    private static final Map<String, String> LABELS = new LinkedHashMap<>();
    static {
        LABELS.put("QUOTE_CHECK", FlowService.Step.QUOTE_CHECK.getLabel());
        LABELS.put(QUOTE, "Approves quotations");
        LABELS.put("JO_CREATE", FlowService.Step.JO_CREATE.getLabel());
        LABELS.put("MRF_APPROVE", FlowService.Step.MRF_APPROVE.getLabel());
        LABELS.put("CANVASS_APPROVE", "Approves the canvass (brand, details)");
        LABELS.put("CANVASS_NOTE", "Gives final approval on the canvass (budget)");
        LABELS.put("CANVASS_PROCESS", "Processes payments");
        LABELS.put(PAYMENT, "Approves payment vouchers");
        for (FlowService.Step s : FlowService.Step.values()) LABELS.putIfAbsent(s.name(), s.getLabel());
    }

    private static final List<Standard> STANDARD = List.of(
            new Standard("GM", "General Manager", "Management", null,
                    List.of(QUOTE, "CANVASS_NOTE", PAYMENT, "BILLING_APPROVE", "LOAN_CEO", "PERIOD_OVERRIDE")),
            new Standard("OM", "Operations Manager", "Operations", "GM", List.of("QUOTE_CHECK", "CANVASS_APPROVE", "MRF_APPROVE", "OT_APPROVE", "LEAVE_APPROVE", "LOAN_OM", "BILLREQ_OM")),
            new Standard("PM", "Project Manager", "Project Implementation", "OM", List.of("MRF_APPROVE", "OT_APPROVE", "LEAVE_APPROVE", "LOAN_PM", "BILLREQ_PM")),
            new Standard("QS", "Quantity Surveyor (QS)", "Quantity Surveying", "OM", List.of("JO_CREATE")),
            new Standard("QA", "Quality Assurance (QA)", "Quality Assurance", "OM", List.of("JO_CREATE")),
            new Standard("PE", "Project Engineer", "Project Implementation", "PM", List.of()),
            new Standard("SE", "Site Engineer", "Project Implementation", "PE", List.of()),
            new Standard("SO", "Safety Officer", "Safety", "PM", List.of()),
            new Standard("FIN", "Finance Officer", "Finance", "GM", List.of("CANVASS_PROCESS")),
            new Standard("PUR", "Purchasing Officer", "Purchasing", "GM", List.of("CANVASS_PROCESS")),
            new Standard("HR", "HR Officer", "Human Resources", "GM", List.of("OT_APPROVE", "LEAVE_APPROVE")),
            new Standard("WH", "Warehouseman", "Warehouse", "PUR", List.of()),
            new Standard("SUP", "Store Supervisor", "Store", "OM", List.of("POS_SUPERVISE")),
            new Standard("CSH", "Store Cashier", "Store", "SUP", List.of()));

    private final OrganizationNodeRepository nodes;
    private final UserRepository users;
    private final QuoteApproverRepository quotes;
    private final PaymentApproverRepository payments;
    private final CanvassSignerRepository canvass;
    private final FlowAssignmentRepository flows;

    public PositionStepService(OrganizationNodeRepository nodes, UserRepository users, QuoteApproverRepository quotes,
                               PaymentApproverRepository payments, CanvassSignerRepository canvass, FlowAssignmentRepository flows) {
        this.nodes = nodes; this.users = users; this.quotes = quotes; this.payments = payments; this.canvass = canvass; this.flows = flows;
    }

    public static List<Duty> duties() { return LABELS.entrySet().stream().map(e -> new Duty(e.getKey(), e.getValue())).toList(); }
    public static List<String> labels(Collection<String> steps) {
        return LABELS.entrySet().stream().filter(e -> steps.contains(e.getKey())).map(Map.Entry::getValue).toList();
    }

    /** The known steps in a saved or submitted list, in a fixed order. */
    public static List<String> clean(Collection<String> steps) {
        return steps == null ? List.of() : LABELS.keySet().stream().filter(steps::contains).toList();
    }
    public static List<String> parse(String csv) { return csv == null ? List.of() : clean(Arrays.asList(csv.split(","))); }
    public static String join(Collection<String> steps) { List<String> s = clean(steps); return s.isEmpty() ? null : String.join(",", s); }

    // ------------------------------------------------------------------ who holds what

    /** Steps each active account gets from the position it holds. */
    @Transactional(readOnly = true)
    public Map<Long, Set<String>> byUser() {
        Set<Long> active = new HashSet<>();
        for (User u : users.findByIsApprovedTrueOrderByNameAsc()) active.add(u.getId());
        Map<Long, Set<String>> out = new HashMap<>();
        for (OrganizationNode n : nodes.findAll()) {
            boolean held = !n.isResigned() && n.getPersonName() != null && !n.getPersonName().isBlank();
            if (!held || !active.contains(n.getAccountUserId())) continue; // an invited person starts once they activate
            List<String> steps = parse(n.getApprovalSteps());
            if (!steps.isEmpty()) out.computeIfAbsent(n.getAccountUserId(), k -> new LinkedHashSet<>()).addAll(steps);
        }
        return out;
    }

    /** A step and the people who do it now; without anyone, what happens instead. */
    public record Approvers(String label, List<String> names, String otherwise) {}

    @Transactional(readOnly = true)
    public List<Approvers> approvers() {
        Map<String, Set<Long>> by = new HashMap<>();
        quotes.findAll().forEach(a -> by.computeIfAbsent(QUOTE, k -> new HashSet<>()).add(a.userId));
        payments.findAll().forEach(a -> by.computeIfAbsent(PAYMENT, k -> new HashSet<>()).add(a.userId));
        canvass.findAll().forEach(a -> by.computeIfAbsent(CANVASS + a.step, k -> new HashSet<>()).add(a.userId));
        flows.findAll().forEach(a -> by.computeIfAbsent(a.step, k -> new HashSet<>()).add(a.userId));
        List<User> active = users.findByIsApprovedTrueOrderByNameAsc();
        return LABELS.entrySet().stream().map(e -> {
            FlowService.Step s = FlowService.Step.parse(e.getKey());
            String none = s == null || s.getFallback() == FlowService.Fallback.ADMINS ? "Administrators" : s.getFallback() == FlowService.Fallback.ANYONE ? "Anyone with access" : "Skipped";
            return new Approvers(e.getValue(), active.stream().filter(u -> by.getOrDefault(e.getKey(), Set.of()).contains(u.getId())).map(User::getName).toList(), none);
        }).toList();
    }

    /** Brings the approvers in line with the chart. Call after a box, a link or an account's status changes. */
    @Transactional
    public void sync() {
        Set<String> want = new HashSet<>();
        byUser().forEach((u, steps) -> steps.forEach(s -> want.add(u + ":" + s)));
        Set<String> have = new HashSet<>();

        for (QuoteApprover a : quotes.findAll())
            if (keep(a.userId, QUOTE, a.fromPosition, want)) have.add(a.userId + ":" + QUOTE); else quotes.delete(a);
        for (PaymentApprover a : payments.findAll())
            if (keep(a.userId, PAYMENT, a.fromPosition, want)) have.add(a.userId + ":" + PAYMENT); else payments.delete(a);
        for (CanvassSigner a : canvass.findAll())
            if (keep(a.userId, CANVASS + a.step, a.fromPosition, want)) have.add(a.userId + ":" + CANVASS + a.step); else canvass.delete(a);
        for (FlowAssignment a : flows.findAll())
            if (keep(a.userId, a.step, a.fromPosition, want)) have.add(a.userId + ":" + a.step); else flows.delete(a);

        for (String w : want) {
            if (have.contains(w)) continue;
            Long user = Long.valueOf(w.substring(0, w.indexOf(':')));
            String step = w.substring(w.indexOf(':') + 1);
            if (QUOTE.equals(step)) { QuoteApprover a = new QuoteApprover(user); a.fromPosition = true; quotes.save(a); }
            else if (PAYMENT.equals(step)) { PaymentApprover a = new PaymentApprover(user); a.fromPosition = true; payments.save(a); }
            else if (step.startsWith(CANVASS)) { CanvassSigner a = new CanvassSigner(user, step.substring(CANVASS.length())); a.fromPosition = true; canvass.save(a); }
            else { FlowAssignment a = new FlowAssignment(user, step); a.fromPosition = true; flows.save(a); }
        }
    }

    private static boolean keep(Long user, String step, Boolean fromPosition, Set<String> want) {
        return !Boolean.TRUE.equals(fromPosition) || want.contains(user + ":" + step);
    }

    // ------------------------------------------------------------------ the usual positions

    /** The usual steps of a position, by its key (GM, OM, PM...). */
    static List<String> usualSteps(String key) {
        return STANDARD.stream().filter(s -> s.key().equals(key)).findFirst().map(s -> clean(s.steps())).orElse(List.of());
    }

    private static boolean matches(Standard s, String title) {
        String t = " " + (title == null ? "" : title.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim()) + " ";
        return switch (s.key()) {
            case "GM" -> t.contains(" general manager ") || t.contains(" ceo ");
            case "OM" -> t.contains(" operations manager ") || t.contains(" operation manager ");
            case "PM" -> t.contains(" project manager ") && !OrgTemplate.isAssistant(title);
            case "QS" -> t.contains(" quantity surveyor ") || t.contains(" qs ");
            case "QA" -> t.contains(" quality assurance ") || t.contains(" qa ");
            case "PE" -> t.contains(" project engineer ");
            case "SE" -> t.contains(" site engineer ");
            case "FIN" -> t.contains(" finance ") || t.contains(" accountant ") || t.contains(" accounting ");
            case "PUR" -> t.contains(" purchas") || t.contains(" procurement ");
            case "HR" -> t.contains(" human resource") || t.contains(" hr ");
            case "WH" -> t.contains(" warehouse");
            case "SUP" -> t.contains(" store supervisor ") || t.contains(" store manager ") || t.contains(" branch manager ");
            case "CSH" -> t.contains(" cashier ");
            default -> false;
        };
    }

    @Transactional(readOnly = true)
    public List<StandardRow> standard() {
        List<OrganizationNode> chart = nodes.findAllByOrderBySortOrderAscIdAsc().stream().filter(n -> !n.isResigned()).toList();
        return STANDARD.stream().map(s -> new StandardRow(s, labels(s.steps()), chart.stream().filter(n -> matches(s, n.getTitle())).toList())).toList();
    }

    /** What the position title dropdown fills in: the usual department, steps, and the box it reports to if it is on the chart. */
    public record Usual(String title, String department, List<String> steps, Long parentId) {}

    public static List<Usual> usual(List<StandardRow> rows) {
        Map<String, StandardRow> byKey = new HashMap<>();
        rows.forEach(r -> byKey.put(r.standard().key(), r));
        return rows.stream().map(r -> {
            String up = r.standard().reportsTo();
            while (up != null && byKey.get(up).found().isEmpty()) up = byKey.get(up).standard().reportsTo();
            return new Usual(r.standard().title(), r.standard().department(), clean(r.standard().steps()), up == null ? null : byKey.get(up).found().get(0).getId());
        }).toList();
    }

    public record Added(int boxes, int updated) {}

    /** Adds the chosen usual positions as vacant drafts, and sets the default steps on the chosen boxes already there. */
    @Transactional
    public Added addStandard(Collection<String> add, Collection<Long> setSteps) {
        Map<String, Long> at = new HashMap<>();
        int n = 0, updated = 0;
        for (StandardRow r : standard()) {
            Standard s = r.standard();
            if (!r.found().isEmpty()) {
                at.put(s.key(), r.found().get(0).getId());
                for (OrganizationNode x : r.found()) if (setSteps.contains(x.getId())) {
                    x.setApprovalSteps(join(s.steps())); nodes.save(x); updated++;
                }
            } else if (add.contains(s.key())) {
                OrganizationNode x = new OrganizationNode();
                x.setTitle(s.title()); x.setDepartment(s.department()); x.setApprovalSteps(join(s.steps())); x.setSortOrder(n);
                // Reports to the usual supervisor, or the next one up when that position isn't on the chart
                String up = s.reportsTo();
                while (up != null && !at.containsKey(up)) {
                    String k = up;
                    up = STANDARD.stream().filter(y -> y.key().equals(k)).findFirst().map(Standard::reportsTo).orElse(null);
                }
                x.setParentId(up == null ? null : at.get(up));
                at.put(s.key(), nodes.save(x).getId());
                n++;
            }
        }
        sync();
        return new Added(n, updated);
    }
}
