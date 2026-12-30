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
import com.asmsi.admin_system.repository.UserSignatureRepository;
import com.asmsi.admin_system.entity.AccessModule;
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
    private final UserSignatureRepository signatures;
    private final AccessService access;

    public PositionStepService(OrganizationNodeRepository nodes, UserRepository users, QuoteApproverRepository quotes,
                               PaymentApproverRepository payments, CanvassSignerRepository canvass, FlowAssignmentRepository flows,
                               UserSignatureRepository signatures, AccessService access) {
        this.nodes = nodes; this.users = users; this.quotes = quotes; this.payments = payments; this.canvass = canvass; this.flows = flows; this.signatures = signatures; this.access = access;
    }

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

    // ------------------------------------------------------------------ by document

    /** A document (or area) and its steps, first to last, as {order, step key}. */
    public record Group(String name, String note, List<String[]> steps) {
        /** Its steps for a list of ticks. */
        public List<Duty> duties() { return steps.stream().map(s -> new Duty(s[1], (s[0].isEmpty() ? "" : s[0] + ": ") + LABELS.get(s[1]))).toList(); }
    }
    private static Group group(String name, String note, String... orderAndStep) {
        List<String[]> s = new ArrayList<>();
        for (int i = 0; i < orderAndStep.length; i += 2) s.add(new String[]{orderAndStep[i], orderAndStep[i + 1]});
        return new Group(name, note, s);
    }
    private static final List<Group> GROUPS = groups();
    private static List<Group> groups() {
        List<Group> g = new ArrayList<>(List.of(
                group("Quotation", "After the last approval it can be sent to the client.", "1st", "QUOTE_CHECK", "2nd", QUOTE),
                group("Job order", null, "", "JO_CREATE"),
                group("Material request (MRF)", "The second approval is only asked when someone is set for it.", "1st", "MRF_APPROVE", "2nd", "MRF_FINAL"),
                group("Canvass and purchase order", null, "1st", "CANVASS_APPROVE", "2nd", "CANVASS_NOTE", "3rd", "CANVASS_PROCESS"),
                group("Client billing", "Progress billing: after the 2nd approval the client signs the letter and Accounting records it. The last approval is for downpayments, retention and billings Accounting makes or changes.",
                        "1st", "BILLREQ_PM", "2nd", "BILLREQ_OM", "Last", "BILLING_APPROVE"),
                group("Payment voucher", null, "", PAYMENT),
                group("Loan and cash advance", "The final approval can be given at any time and does not wait for the others. HR releases the money.", "1st", "LOAN_PM", "2nd", "LOAN_OM", "Final", "LOAN_CEO"),
                group("Overtime and leave", "One approval is enough, from anyone set here.", "", "OT_APPROVE", "", "LEAVE_APPROVE"),
                group("Payroll and accounting", null, "", "PAYROLL", "", "ACCT_DASHBOARD", "", "PERIOD_OVERRIDE", "", "RATE_HISTORY"),
                group("Store", null, "", "POS_SUPERVISE")));
        // a step added later still shows
        Set<String> in = new HashSet<>();
        g.forEach(x -> x.steps().forEach(s -> in.add(s[1])));
        List<String[]> rest = LABELS.keySet().stream().filter(k -> !in.contains(k)).map(k -> new String[]{"", k}).toList();
        if (!rest.isEmpty()) g.add(new Group("Other", null, rest));
        return List.copyOf(g);
    }
    public static List<Group> byDocument() { return GROUPS; }

    /** @param missing what still stops this person from doing the step, or null */
    public record Holder(String position, String name, boolean active, String missing) {}
    /** @param otherwise what happens while nobody can do it */
    public record SummaryStep(String key, String order, String label, List<Holder> holders, String otherwise) {
        public boolean nobody() { return holders.stream().noneMatch(Holder::active); }
        public boolean byHand() { return holders.stream().anyMatch(h -> BY_HAND.equals(h.position())); }
    }
    private static final String BY_HAND = "ticked in Users";
    /** Steps that print the person's signature: they are refused without one on My profile. */
    private static final Set<String> SIGNED = Set.of("QUOTE_CHECK", QUOTE, "CANVASS_APPROVE", "CANVASS_NOTE", "CANVASS_PROCESS", PAYMENT, "BILLING_APPROVE");
    private static final Set<String> ADMINS_ONLY = Set.of("PAYROLL", "RATE_HISTORY");
    /** Steps done on a page of a module; the others are done under Approvals or have their own way in. */
    private static final Map<String, List<AccessModule>> ON_PAGES = Map.of("JO_CREATE", List.of(AccessModule.INQUIRY, AccessModule.IMPLEMENTATION),
            "ACCT_DASHBOARD", List.of(AccessModule.ACCOUNTING), "PERIOD_OVERRIDE", List.of(AccessModule.ACCOUNTING), "POS_SUPERVISE", List.of(AccessModule.POS));

    private static String missing(String step, User u, Set<Long> signed, java.util.function.Function<User, AccessService.Access> accessOf) {
        if (u == null) return "no active login";
        if (ADMINS_ONLY.contains(step) && !AccessService.isAdminRole(u.getRole())) return "has to be an administrator";
        if (SIGNED.contains(step) && !signed.contains(u.getId())) return "no signature on My profile yet";
        if (ON_PAGES.containsKey(step)) {
            AccessService.Access a = accessOf.apply(u);
            List<String> closed = ON_PAGES.get(step).stream().filter(m -> !a.can(m)).map(AccessModule::getLabel).toList();
            if (!closed.isEmpty()) return "can't open " + String.join(" and ", closed);
        }
        return null;
    }

    /** What is left to do before everyone on the summary can do their steps, one line per person or vacant position. */
    public static List<String> toFinish(List<Document> documents) {
        Map<String, Set<String>> by = new LinkedHashMap<>();
        for (Document d : documents) for (SummaryStep s : d.steps()) for (Holder h : s.holders()) {
            String what = h.name() == null ? "vacant" : h.missing();
            if (what != null) by.computeIfAbsent(h.name() == null ? h.position() : h.name() + " (" + h.position() + ")", k -> new LinkedHashSet<>()).add(what);
        }
        List<String> out = new ArrayList<>(by.entrySet().stream().map(e -> e.getKey() + ": " + String.join(", ", e.getValue())).toList());
        for (Document d : documents) for (SummaryStep s : d.steps()) // the final MRF approval is optional
            if (s.holders().isEmpty() && !"MRF_FINAL".equals(s.key())) out.add(s.label() + ": no position is set (for now: " + s.otherwise() + ")");
        return out;
    }

    public record Document(String name, String note, List<SummaryStep> steps) {}
    public record Position(Long id, String position, String name, boolean holds) {}

    private List<OrganizationNode> chart() { return nodes.findAllByOrderBySortOrderAscIdAsc().stream().filter(n -> !n.isResigned()).toList(); }
    private static String nameOf(OrganizationNode n) { return n.getPersonName() == null || n.getPersonName().isBlank() ? null : n.getPersonName().trim(); }
    private static String placeOf(OrganizationNode n) { return n.getTitle() + (n.getSiteAssignment() == null || n.getSiteAssignment().isBlank() ? "" : " · " + n.getSiteAssignment()); }

    /** Every document with who approves it now, first to last. */
    @Transactional(readOnly = true)
    public List<Document> summary() {
        Map<Long, User> active = new LinkedHashMap<>();
        for (User u : users.findByIsApprovedTrueOrderByNameAsc()) active.put(u.getId(), u);
        Set<Long> signed = signatures.findIds();
        Map<Long, AccessService.Access> opened = new HashMap<>();
        java.util.function.Function<User, AccessService.Access> accessOf = u -> opened.computeIfAbsent(u.getId(), k -> access.forUser(u));
        Map<String, Set<Long>> hand = new HashMap<>();
        quotes.findAll().forEach(a -> byHand(hand, QUOTE, a.userId, a.fromPosition));
        payments.findAll().forEach(a -> byHand(hand, PAYMENT, a.userId, a.fromPosition));
        canvass.findAll().forEach(a -> byHand(hand, CANVASS + a.step, a.userId, a.fromPosition));
        flows.findAll().forEach(a -> byHand(hand, a.step, a.userId, a.fromPosition));
        List<OrganizationNode> chart = chart();
        return GROUPS.stream().map(g -> new Document(g.name(), g.note(), g.steps().stream().map(s -> {
            List<Holder> holders = new ArrayList<>();
            for (OrganizationNode n : chart) {
                if (!parse(n.getApprovalSteps()).contains(s[1])) continue;
                User u = nameOf(n) == null || n.getAccountUserId() == null ? null : active.get(n.getAccountUserId());
                holders.add(new Holder(placeOf(n), nameOf(n), u != null, nameOf(n) == null ? null : missing(s[1], u, signed, accessOf)));
            }
            Set<Long> ids = hand.getOrDefault(s[1], Set.of());
            active.values().stream().filter(u -> ids.contains(u.getId())).forEach(u -> holders.add(new Holder(BY_HAND, u.getName(), true, missing(s[1], u, signed, accessOf))));
            return new SummaryStep(s[1], s[0], LABELS.get(s[1]), holders, otherwise(s[1]));
        }).toList())).toList();
    }
    private static void byHand(Map<String, Set<Long>> to, String step, Long user, Boolean fromPosition) {
        if (!Boolean.TRUE.equals(fromPosition)) to.computeIfAbsent(step, k -> new HashSet<>()).add(user);
    }
    private static String otherwise(String step) {
        if ("BILLING_APPROVE".equals(step)) return "the people who approve payment vouchers";
        FlowService.Step s = FlowService.Step.parse(step);
        return s == null || s.getFallback() == FlowService.Fallback.ADMINS ? "administrators do it" : s.getFallback() == FlowService.Fallback.ANYONE ? "anyone with access" : "RATE_HISTORY".equals(step) ? "nobody sees it" : "this step is skipped";
    }

    /** The positions on the chart, marked when they do this step. */
    @Transactional(readOnly = true)
    public List<Position> positions(String step) {
        return chart().stream().map(n -> new Position(n.getId(), placeOf(n), nameOf(n), parse(n.getApprovalSteps()).contains(step))).toList();
    }

    /** Gives a step to exactly these positions. Returns the step's name. */
    @Transactional
    public String setHolders(String step, Collection<Long> boxes) {
        if (!LABELS.containsKey(step)) throw new IllegalArgumentException("Choose a step from the list.");
        List<OrganizationNode> chart = chart();
        if (!chart.stream().map(OrganizationNode::getId).collect(java.util.stream.Collectors.toSet()).containsAll(boxes))
            throw new IllegalArgumentException("The org chart was changed in the meantime. Check the positions and try again.");
        for (OrganizationNode n : chart) {
            List<String> has = new ArrayList<>(parse(n.getApprovalSteps()));
            boolean want = boxes.contains(n.getId());
            if (want == has.contains(step)) continue;
            if (want) has.add(step); else has.remove(step);
            n.setApprovalSteps(join(has)); nodes.save(n);
        }
        sync();
        return LABELS.get(step);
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
