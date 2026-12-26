package com.asmsi.admin_system.accounting;

import com.asmsi.admin_system.inventory.Lookups;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static com.asmsi.admin_system.accounting.F.date;

/** Reports › Billing Monitoring (billed vs collected per job) and Payment Listing (client collections for a period). */
@Controller
public class BillingReportsController {
    private final ClientBillingService service;
    private final JobContractRepository contracts;
    private final ClientCollectionRepository collections;
    private final BankAccountRepository banks;
    private final Lookups lookups;
    @org.springframework.beans.factory.annotation.Autowired private AccountRepository accounts;
    @org.springframework.beans.factory.annotation.Autowired private Ledger ledger;
    @org.springframework.beans.factory.annotation.Autowired private SubconBillingRepository subconBillings;
    @org.springframework.beans.factory.annotation.Autowired private SubconContractRepository subconContracts;

    public BillingReportsController(ClientBillingService service, JobContractRepository contracts, ClientCollectionRepository collections,
                                    BankAccountRepository banks, Lookups lookups) {
        this.service = service; this.contracts = contracts; this.collections = collections; this.banks = banks; this.lookups = lookups;
    }

    @org.springframework.beans.factory.annotation.Autowired private ExpenseOfficeRepository offices;
    @org.springframework.beans.factory.annotation.Autowired private ClientBillingRepository clientBillings;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.JobOrderRepository jobOrders;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.QuotationRepository quotations;

    public record JobRow(com.asmsi.admin_system.entity.JobOrder job, String client, String project, BigDecimal amount) {}
    public record QuoteRow(com.asmsi.admin_system.entity.Quotation quote, String client, String project) {}
    public record Count(String status, long count, BigDecimal amount) {}

    private static boolean in(java.time.LocalDateTime at, LocalDate f, LocalDate t) {
        return at != null && (f == null || !at.toLocalDate().isBefore(f)) && (t == null || !at.toLocalDate().isAfter(t));
    }
    private static String client(com.asmsi.admin_system.entity.Inquiry i) {
        return i == null ? "" : i.getCompany() == null || i.getCompany().isBlank() ? i.getFullName() : i.getCompany();
    }
    private static String keepStatus(String s) { return s != null && s.matches("[A-Z_]{1,30}") ? "&status=" + s : ""; }
    private static List<Count> counts(Map<String, BigDecimal[]> m) {
        List<Count> out = new ArrayList<>();
        m.forEach((k, v) -> out.add(new Count(k, v[0].longValue(), v[1])));
        return out;
    }
    private static void tally(Map<String, BigDecimal[]> m, String status, BigDecimal amount) {
        BigDecimal[] v = m.computeIfAbsent(status, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
        v[0] = v[0].add(BigDecimal.ONE); v[1] = v[1].add(amount);
    }

    /** Job orders by date (created, or completed), client, contract amount and status. */
    @GetMapping("/Reports/JobOrderListing")
    @Transactional(readOnly = true)
    public String jobOrderListing(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                  @RequestParam(required = false) String status, @RequestParam(defaultValue = "created") String by, Model model) {
        LocalDate f = date(from), t = date(to);
        boolean completed = "completed".equals(by);
        Map<Long, BigDecimal> contract = new HashMap<>();
        contracts.findAll().forEach(c -> contract.put(c.jobOrderId, c.contractAmount));
        List<JobRow> rows = new ArrayList<>();
        Map<String, BigDecimal[]> m = new TreeMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (var j : jobOrders.findAllByOrderByCreatedAtDesc()) {
            if (completed ? !in(j.getCompletedAt(), f, t) : !in(j.getCreatedAt(), f, t)) continue;
            if (status != null && !status.isBlank() && !status.equals(j.getStatus())) continue;
            var q = j.getQuotation(); var i = q == null ? null : q.getInquiry();
            BigDecimal amt = contract.containsKey(j.getId()) ? contract.get(j.getId()) : q == null ? BigDecimal.ZERO : q.getGrandTotal();
            rows.add(new JobRow(j, client(i), i == null ? "" : i.getProjectName(), amt));
            tally(m, j.getStatus(), amt); total = total.add(amt);
        }
        model.addAttribute("rows", rows); model.addAttribute("total", total); model.addAttribute("counts", counts(m));
        model.addAttribute("from", f); model.addAttribute("to", t); model.addAttribute("status", status); model.addAttribute("by", completed ? "completed" : "created");
        model.addAttribute("statuses", jobOrders.findAllByOrderByCreatedAtDesc().stream().map(j -> j.getStatus()).distinct().sorted().toList());
        model.addAttribute("extra", "by=" + (completed ? "completed" : "created") + keepStatus(status));
        model.addAttribute("activePage", "report-job-orders");
        return "rpt-job-orders";
    }

    @GetMapping("/Reports/QuotationListing")
    @Transactional(readOnly = true)
    public String quotationListing(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                   @RequestParam(required = false) String status, Model model) {
        LocalDate f = date(from), t = date(to);
        List<QuoteRow> rows = new ArrayList<>();
        Map<String, BigDecimal[]> m = new TreeMap<>();
        BigDecimal total = BigDecimal.ZERO;
        var all = quotations.findAllByOrderByCreatedAtDesc();
        for (var q : all) {
            if (!in(q.getCreatedAt(), f, t) || status != null && !status.isBlank() && !status.equals(q.getStatus())) continue;
            rows.add(new QuoteRow(q, client(q.getInquiry()), q.getInquiry() == null ? "" : q.getInquiry().getProjectName()));
            tally(m, q.getStatus(), q.getGrandTotal()); total = total.add(q.getGrandTotal());
        }
        model.addAttribute("rows", rows); model.addAttribute("total", total); model.addAttribute("counts", counts(m));
        model.addAttribute("from", f); model.addAttribute("to", t); model.addAttribute("status", status);
        model.addAttribute("statuses", all.stream().map(q -> q.getStatus()).distinct().sorted().toList());
        model.addAttribute("extra", keepStatus(status).replaceFirst("^&", ""));
        model.addAttribute("activePage", "report-quotations");
        return "rpt-quotations";
    }

    private static LocalDate[] range(String from, String to) {
        LocalDate t = Optional.ofNullable(date(to)).orElse(LocalDate.now());
        LocalDate f = Optional.ofNullable(date(from)).orElse(t.withDayOfMonth(1));
        return new LocalDate[]{f, t};
    }

    public record ExpRow(Ledger.LedgerRow row, Account account) {}

    @GetMapping("/Reports/AdminExpenseListing")
    @Transactional(readOnly = true)
    public String adminExpenses(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                @RequestParam(required = false) String office, Model model) {
        LocalDate[] r = range(from, to);
        Long only = com.asmsi.admin_system.accounting.F.id(office); // -1 = no office set
        Map<Long, BigDecimal> perOffice = new HashMap<>();
        List<ExpRow> rows = new ArrayList<>();
        Map<Account, BigDecimal> byAcc = new LinkedHashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        List<Account> expense = accounts.findAllByOrderByCodeAsc().stream().filter(a -> a.code.startsWith("6")).toList();
        var moves = ledger.movements(expense.stream().map(a -> a.id).toList(), r[0], r[1]); // one query, not two per account
        for (Account a : expense) {
            for (Ledger.LedgerRow lr : moves.getOrDefault(a.id, List.of())) {
                BigDecimal v = lr.line().debit.subtract(lr.line().credit);
                Long oid = lr.line().officeId == null ? -1L : lr.line().officeId;
                perOffice.merge(oid, v, BigDecimal::add);
                if (only != null && !only.equals(oid)) continue;
                rows.add(new ExpRow(lr, a)); byAcc.merge(a, v, BigDecimal::add); total = total.add(v);
            }
        }
        rows.sort(Comparator.comparing((ExpRow x) -> x.row().entry().entryDate).thenComparing(x -> x.row().entry().id));
        Map<String, BigDecimal> byOffice = new LinkedHashMap<>();
        for (ExpenseOffice o : offices.findAllByOrderBySortOrderAscIdAsc()) if (o.active || perOffice.containsKey(o.id)) byOffice.put(o.name, perOffice.getOrDefault(o.id, BigDecimal.ZERO));
        if (perOffice.containsKey(-1L)) byOffice.put("No office set", perOffice.get(-1L));
        model.addAttribute("byOffice", byOffice); model.addAttribute("offices", offices.findAllByOrderBySortOrderAscIdAsc()); model.addAttribute("officeMap", offices.byId());
        model.addAttribute("office", only);
        model.addAttribute("rows", rows); model.addAttribute("byAcc", byAcc); model.addAttribute("total", total);
        model.addAttribute("from", r[0]); model.addAttribute("to", r[1]);
        model.addAttribute("jobMap", lookups.jobMap()); model.addAttribute("supplierMap", lookups.supplierMap());
        model.addAttribute("activePage", "report-admin-expenses");
        return "rpt-admin-expenses";
    }

    public record LaborRow(Lookups.JobRef job, BigDecimal amount) {}

    @GetMapping("/Reports/ProjectSalaryCost")
    @Transactional(readOnly = true)
    public String salaryCost(@RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        LocalDate t = Optional.ofNullable(date(to)).orElse(LocalDate.now());
        LocalDate f = Optional.ofNullable(date(from)).orElse(t.withDayOfYear(1));
        var jm = lookups.jobMap();
        Map<Long, BigDecimal> byJob = new LinkedHashMap<>();
        BigDecimal office = BigDecimal.ZERO, total = BigDecimal.ZERO;
        for (Ledger.LedgerRow lr : ledger.accountLedger(ledger.id(Acct.DIRECT_LABOR), f, t).getValue()) {
            BigDecimal v = lr.line().debit.subtract(lr.line().credit);
            byJob.merge(lr.line().jobOrderId == null ? -1L : lr.line().jobOrderId, v, BigDecimal::add); total = total.add(v);
        }
        for (Ledger.LedgerRow lr : ledger.accountLedger(ledger.id(Acct.SALARIES_OFFICE), f, t).getValue()) office = office.add(lr.line().debit.subtract(lr.line().credit));
        List<LaborRow> rows = new ArrayList<>();
        byJob.forEach((k, v) -> rows.add(new LaborRow(jm.get(k), v)));
        rows.sort(Comparator.comparing((LaborRow x) -> x.amount()).reversed());
        model.addAttribute("rows", rows); model.addAttribute("total", total); model.addAttribute("office", office);
        model.addAttribute("from", f); model.addAttribute("to", t);
        model.addAttribute("activePage", "report-project-salary-cost");
        return "rpt-salary-cost";
    }

    @GetMapping("/Reports/SubconBillingListing")
    @Transactional(readOnly = true)
    public String subconListing(@RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        LocalDate[] r = range(from, to);
        List<SubconBilling> rows = subconBillings.findAll().stream()
                .filter(b -> !b.billingDate.isBefore(r[0]) && !b.billingDate.isAfter(r[1]) && !"DRAFT".equals(b.status))
                .sorted(Comparator.comparing((SubconBilling b) -> b.billingDate)).toList();
        BigDecimal gross = BigDecimal.ZERO, due = BigDecimal.ZERO;
        for (SubconBilling b : rows) if (b.isPosted()) { gross = gross.add(b.gross); due = due.add(b.amountDue); }
        Map<Long, SubconContract> cm = new HashMap<>(); subconContracts.findAll().forEach(c -> cm.put(c.id, c));
        model.addAttribute("rows", rows); model.addAttribute("gross", gross); model.addAttribute("due", due);
        model.addAttribute("contractMap", cm);
        model.addAttribute("from", r[0]); model.addAttribute("to", r[1]);
        model.addAttribute("jobMap", lookups.jobMap()); model.addAttribute("supplierMap", lookups.supplierMap());
        model.addAttribute("activePage", "report-subcon-billings");
        return "rpt-subcon-billings";
    }

    /** Billed and collected inside the chosen period, beside the job's totals to date. */
    public record Row(Lookups.JobRef job, JobContract c, ClientBillingService.Summary s, LocalDate retentionDue, BigDecimal billedIn, BigDecimal collectedIn) {}

    @GetMapping("/Reports/BillingMonitoring")
    @Transactional(readOnly = true)
    public String monitoring(@RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        var jm = lookups.jobMap();
        LocalDate pf = date(from), pt = date(to);
        boolean ranged = pf != null || pt != null;
        Map<Long, BigDecimal> billedIn = new HashMap<>(), collectedIn = new HashMap<>();
        if (ranged) {
            for (ClientBilling b : clientBillings.findAll()) if (b.isIssued() && in(b.billingDate.atStartOfDay(), pf, pt)) billedIn.merge(b.jobOrderId, b.amountDue, BigDecimal::add);
            for (ClientCollection x : collections.findAll()) if (x.isPosted() && in(x.receivedDate.atStartOfDay(), pf, pt)) collectedIn.merge(x.jobOrderId, x.applied, BigDecimal::add);
        }
        Map<Long, java.time.LocalDateTime> done = new HashMap<>();
        jobOrders.findAll().forEach(j -> done.put(j.getId(), j.getCompletedAt()));
        model.addAttribute("from", pf); model.addAttribute("to", pt); model.addAttribute("ranged", ranged);
        List<Row> rows = new ArrayList<>();
        BigDecimal[] t = new BigDecimal[9];
        Arrays.fill(t, BigDecimal.ZERO);
        for (JobContract c : contracts.findAll()) {
            var j = jm.get(c.jobOrderId);
            if (j == null || ranged && !billedIn.containsKey(c.jobOrderId) && !collectedIn.containsKey(c.jobOrderId)) continue;
            var s = service.summary(c.jobOrderId);
            BigDecimal bi = billedIn.getOrDefault(c.jobOrderId, BigDecimal.ZERO), ci = collectedIn.getOrDefault(c.jobOrderId, BigDecimal.ZERO);
            rows.add(new Row(j, c, s, c.retentionDue(done.get(c.jobOrderId)), bi, ci));
            t[7] = t[7].add(bi); t[8] = t[8].add(ci);
            t[0] = t[0].add(s.contract()); t[1] = t[1].add(s.accomplished()); t[2] = t[2].add(s.billed()); t[3] = t[3].add(s.collected());
            t[4] = t[4].add(s.getBalance()); t[5] = t[5].add(s.getRetentionUnbilled()); t[6] = t[6].add(s.getUnbilled());
        }
        rows.sort(Comparator.comparing((Row r) -> r.job().number()));
        model.addAttribute("rows", rows);
        model.addAttribute("t", t);
        model.addAttribute("activePage", "report-billing-monitoring");
        return "rpt-billing-monitoring";
    }

    @GetMapping("/Reports/PaymentListing")
    @Transactional(readOnly = true)
    public String payments(@RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        LocalDate t = Optional.ofNullable(date(to)).orElse(LocalDate.now());
        LocalDate f = Optional.ofNullable(date(from)).orElse(t.withDayOfMonth(1));
        List<ClientCollection> rows = collections.findAll().stream()
                .filter(x -> !x.receivedDate.isBefore(f) && !x.receivedDate.isAfter(t))
                .sorted(Comparator.comparing((ClientCollection x) -> x.receivedDate).thenComparing(x -> x.id)).toList();
        BigDecimal applied = BigDecimal.ZERO, cwt = BigDecimal.ZERO, cash = BigDecimal.ZERO;
        for (ClientCollection x : rows) if (x.isPosted()) { applied = applied.add(x.applied); cwt = cwt.add(x.cwt); cash = cash.add(x.cash); }
        Map<Long, BankAccount> bm = new HashMap<>(); banks.findAll().forEach(b -> bm.put(b.id, b));
        model.addAttribute("rows", rows); model.addAttribute("from", f); model.addAttribute("to", t);
        model.addAttribute("applied", applied); model.addAttribute("cwt", cwt); model.addAttribute("cash", cash);
        model.addAttribute("jobMap", lookups.jobMap()); model.addAttribute("bankMap", bm);
        model.addAttribute("activePage", "report-payments");
        return "rpt-payment-listing";
    }
}
