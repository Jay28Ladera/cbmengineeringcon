package com.asmsi.admin_system.accounting;

import com.asmsi.admin_system.inventory.*;
import com.asmsi.admin_system.repository.PayrollPeriodRepository;
import com.asmsi.admin_system.service.AuthUtil;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static com.asmsi.admin_system.accounting.F.*;

/** Accounting › Dashboard, statements and closing; Reports › project and inventory reports. */
@Controller
public class FinanceController {

    private final FinanceService finance;
    private final Ledger ledger;
    private final BankAccountRepository banks;
    private final BillRepository bills;
    private final ClientBillingRepository clientBillings;
    private final PaymentVoucherRepository vouchers;
    private final PayrollPostingRepository postings;
    private final PayrollPeriodRepository periods;
    private final RemittanceService remit;
    private final YearCloseRepository closes;
    private final MaterialRepository materials;
    private final StockMovementRepository movements;
    private final Lookups lookups;
    private final AuthUtil auth;

    public FinanceController(FinanceService finance, Ledger ledger, BankAccountRepository banks, BillRepository bills, ClientBillingRepository clientBillings,
                             PaymentVoucherRepository vouchers, PayrollPostingRepository postings, PayrollPeriodRepository periods, RemittanceService remit,
                             YearCloseRepository closes, MaterialRepository materials, StockMovementRepository movements, Lookups lookups, AuthUtil auth) {
        this.finance = finance; this.ledger = ledger; this.banks = banks; this.bills = bills; this.clientBillings = clientBillings; this.vouchers = vouchers;
        this.postings = postings; this.periods = periods; this.remit = remit; this.closes = closes; this.materials = materials; this.movements = movements;
        this.lookups = lookups; this.auth = auth;
    }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.FlowService flows;
    private static final com.asmsi.admin_system.service.FlowService.Step OVERRIDE = com.asmsi.admin_system.service.FlowService.Step.PERIOD_OVERRIDE;
    private boolean mayOverride() { return flows.can(auth.getCurrentUser(), OVERRIDE); }

    private String me() { var u = auth.getCurrentUser(); return u == null ? "system" : u.getName(); }

    // ================================================================== dashboard

    public record Cash(BankAccount bank, BigDecimal balance) {}

    @GetMapping("/Accounting/Dashboard")
    @Transactional(readOnly = true)
    public String dashboard(Model model) {
        LocalDate today = LocalDate.now();
        List<Cash> cash = new ArrayList<>();
        BigDecimal cashTotal = BigDecimal.ZERO;
        var bal = ledger.balancesAsOf(today); // every balance in one query, not one per account
        for (BankAccount b : banks.findByActiveTrueOrderByKindAscNameAsc()) { BigDecimal v = bal.of(b.accountId); cash.add(new Cash(b, v)); cashTotal = cashTotal.add(v); }
        BigDecimal ar = bal.of(Acct.AR_CLIENTS), ret = bal.of(Acct.RETENTION_RECEIVABLE);
        BigDecimal ap = bal.of(Acct.AP_SUPPLIERS).add(bal.of(Acct.AP_SUBCONTRACTORS));
        List<Bill> openBills = bills.findByStatusInOrderByDueDateAscIdAsc(PayablesService.OPEN);
        List<Bill> dueSoon = openBills.stream().filter(b -> !b.dueDate.isAfter(today.plusDays(7))).limit(8).toList();
        BigDecimal dueSoonTotal = openBills.stream().filter(b -> !b.dueDate.isAfter(today.plusDays(7))).map(Bill::getBalance).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<ClientBilling> overdue = clientBillings.findByStatusInOrderByDueDateAscIdAsc(List.of("ISSUED", "PARTIAL")).stream().filter(ClientBilling::isOverdue).toList();
        YearMonth m = YearMonth.now();
        var month = finance.incomeStatement(m.atDay(1), m.atEndOfMonth());
        var ytd = finance.incomeStatement(LocalDate.of(today.getYear(), 1, 1), today);
        List<FinanceService.JobProfit> jobs = finance.jobs(LocalDate.of(2000, 1, 1), today).stream()
                .filter(j -> j.revenue().signum() != 0 || j.getCost().signum() != 0).toList();
        List<FinanceService.JobProfit> watch = jobs.stream().filter(j -> !"OK".equals(j.getFlag())).toList();
        int unposted = 0;
        Set<Long> posted = new HashSet<>(postings.postedPeriodIds()); // one query, not one per period
        for (var p : periods.findAllByOrderByStartDateDesc()) if (p.isLocked() && !posted.contains(p.getId())) unposted++;
        BigDecimal owed = remit.owed().values().stream().filter(v -> v.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        model.addAttribute("cash", cash); model.addAttribute("cashTotal", cashTotal);
        model.addAttribute("ar", ar); model.addAttribute("retention", ret); model.addAttribute("ap", ap);
        model.addAttribute("dueSoon", dueSoon); model.addAttribute("dueSoonTotal", dueSoonTotal);
        model.addAttribute("overdue", overdue);
        model.addAttribute("overdueTotal", overdue.stream().map(ClientBilling::getBalance).reduce(BigDecimal.ZERO, BigDecimal::add));
        model.addAttribute("month", month); model.addAttribute("ytd", ytd); model.addAttribute("monthLabel", m);
        model.addAttribute("jobs", jobs.stream().sorted(Comparator.comparing(FinanceService.JobProfit::getGrossProfit).reversed()).limit(6).toList());
        model.addAttribute("watch", watch);
        model.addAttribute("forApproval", vouchers.findByStatusInOrderByIdDesc(List.of("FOR_APPROVAL")).size() + clientBillings.findByStatusOrderByIdAsc("FOR_APPROVAL").size());
        model.addAttribute("toRelease", vouchers.findByStatusInOrderByIdDesc(List.of("APPROVED")).size());
        model.addAttribute("unpostedPayroll", unposted);
        model.addAttribute("taxOwed", owed);
        model.addAttribute("jobMap", lookups.jobMap()); model.addAttribute("supplierMap", lookups.supplierMap());
        model.addAttribute("activePage", "acc-dashboard");
        return "acc-dashboard";
    }

    // ================================================================== statements

    private static LocalDate[] period(String from, String to, String preset) {
        LocalDate today = LocalDate.now();
        if (preset != null) switch (preset) {
            case "week" -> { LocalDate w = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)); return new LocalDate[]{w, w.plusDays(6)}; }
            case "month" -> { return new LocalDate[]{today.withDayOfMonth(1), YearMonth.now().atEndOfMonth()}; }
            case "lastmonth" -> { YearMonth p = YearMonth.now().minusMonths(1); return new LocalDate[]{p.atDay(1), p.atEndOfMonth()}; }
            case "quarter" -> { int q = (today.getMonthValue() - 1) / 3; LocalDate s = LocalDate.of(today.getYear(), q * 3 + 1, 1); return new LocalDate[]{s, s.plusMonths(3).minusDays(1)}; }
            case "year" -> { return new LocalDate[]{LocalDate.of(today.getYear(), 1, 1), LocalDate.of(today.getYear(), 12, 31)}; }
            case "lastyear" -> { return new LocalDate[]{LocalDate.of(today.getYear() - 1, 1, 1), LocalDate.of(today.getYear() - 1, 12, 31)}; }
            default -> { }
        }
        LocalDate t = Optional.ofNullable(date(to)).orElse(YearMonth.now().atEndOfMonth());
        LocalDate f = Optional.ofNullable(date(from)).orElse(t.withDayOfMonth(1));
        if (f.isAfter(t)) f = t.withDayOfMonth(1);
        return new LocalDate[]{f, t};
    }

    @GetMapping("/Accounting/IncomeStatement")
    @Transactional(readOnly = true)
    public String incomeStatement(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                  @RequestParam(required = false) String preset, Model model) {
        LocalDate[] p = period(from, to, preset);
        model.addAttribute("s", finance.incomeStatement(p[0], p[1]));
        model.addAttribute("activePage", "acc-income");
        return "acc-income-statement";
    }

    @GetMapping("/Accounting/BalanceSheet")
    @Transactional(readOnly = true)
    public String balanceSheet(@RequestParam(required = false) String asOf, Model model) {
        model.addAttribute("s", finance.balanceSheet(Optional.ofNullable(date(asOf)).orElse(LocalDate.now())));
        model.addAttribute("activePage", "acc-balance-sheet");
        return "acc-balance-sheet";
    }

    @GetMapping("/Accounting/CashFlow")
    @Transactional(readOnly = true)
    public String cashFlow(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                           @RequestParam(required = false) String preset, Model model) {
        LocalDate[] p = period(from, to, preset);
        model.addAttribute("s", finance.cash(p[0], p[1]));
        model.addAttribute("activePage", "acc-cash-flow");
        return "acc-cash-flow";
    }

    // ================================================================== closing

    @GetMapping("/Accounting/Closing")
    @Transactional(readOnly = true)
    public String closing(Model model) {
        model.addAttribute("lock", finance.lock());
        model.addAttribute("mayOverride", mayOverride());
        model.addAttribute("overrideNames", flows.names(OVERRIDE));
        model.addAttribute("closes", closes.findAllByOrderByYearDesc());
        model.addAttribute("lastMonthEnd", YearMonth.now().minusMonths(1).atEndOfMonth());
        model.addAttribute("lastYear", LocalDate.now().getYear() - 1);
        model.addAttribute("activePage", "acc-closing");
        return "acc-closing";
    }

    @PostMapping("/Accounting/Closing/lock")
    public String lock(@RequestParam(required = false) String through, RedirectAttributes ra) {
        LocalDate d = date(through);
        try {
            if (d == null && !blank(through)) throw new IllegalArgumentException("Enter a valid date.");
            finance.changeLock(d, mayOverride(), me());
            ra.addFlashAttribute("success", d == null ? "All periods are open again." : "Books closed through " + d + ". Nothing can be posted on or before that date.");
        } catch (IllegalArgumentException | IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/Accounting/Closing";
    }

    @PostMapping("/Accounting/Closing/override")
    public String override(@RequestParam(required = false) String from, @RequestParam(required = false) String hours, @RequestParam(required = false) String reason, RedirectAttributes ra) {
        try {
            if (!mayOverride()) throw new IllegalStateException("Only " + flows.names(OVERRIDE) + " can override a closed period.");
            BigDecimal h = num(hours);
            PeriodLock l = finance.override(date(from), h == null ? 0 : h.intValue(), reason, me());
            ra.addFlashAttribute("success", "Closed dates from " + l.openFrom + " accept postings until " + l.openUntil.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, h:mm a")) + ".");
        } catch (IllegalArgumentException | IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/Accounting/Closing";
    }

    @PostMapping("/Accounting/Closing/override/end")
    public String endOverride(RedirectAttributes ra) {
        finance.endOverride();
        ra.addFlashAttribute("success", "Override ended. Closed dates refuse postings again.");
        return "redirect:/Accounting/Closing";
    }

    @PostMapping("/Accounting/Closing/year")
    public String closeYear(@RequestParam(required = false) String year, RedirectAttributes ra) {
        try {
            YearClose c = finance.closeYear(Integer.parseInt(year.trim()), me());
            ra.addFlashAttribute("success", c.year + " closed: net " + (c.netIncome.signum() >= 0 ? "income" : "loss") + " of ₱" + String.format("%,.2f", c.netIncome.abs()) + " moved to retained earnings.");
        } catch (NumberFormatException | NullPointerException e) { ra.addFlashAttribute("error", "Enter the year to close.");
        } catch (IllegalArgumentException | IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/Accounting/Closing";
    }

    @PostMapping("/Accounting/Closing/year/{id}/reopen")
    public String reopen(@PathVariable Long id, RedirectAttributes ra) {
        if (!mayOverride()) {
            ra.addFlashAttribute("error", "Only " + flows.names(OVERRIDE) + " can reopen a closed year.");
            return "redirect:/Accounting/Closing";
        }
        closes.findById(id).ifPresent(c -> {
            try { finance.reopenYear(c, me()); ra.addFlashAttribute("success", c.year + " reopened; its closing entry was undone."); }
            catch (IllegalArgumentException | IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
        });
        return "redirect:/Accounting/Closing";
    }

    // ================================================================== project reports

    /** All job orders' expenses, their net, the admin expenses taken from it, and the net profit: monthly, quarterly or yearly. */
    @GetMapping("/Reports/NetProfit")
    @Transactional(readOnly = true)
    public String netProfit(@RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(required = false) String by, Model model) {
        String g = "YEAR".equals(by) || "QUARTER".equals(by) ? by : "MONTH";
        LocalDate t = Optional.ofNullable(date(to)).orElse(LocalDate.of(LocalDate.now().getYear(), 12, 31));
        LocalDate f = Optional.ofNullable(date(from)).orElse(LocalDate.of("YEAR".equals(g) ? t.getYear() - 4 : t.getYear(), 1, 1));
        var rows = finance.netProfit(f, t, g);
        BigDecimal[] s = new BigDecimal[4]; Arrays.fill(s, BigDecimal.ZERO);
        for (var r : rows) { s[0] = s[0].add(r.revenue()); s[1] = s[1].add(r.jobCost()); s[2] = s[2].add(r.admin()); s[3] = s[3].add(r.other()); }
        model.addAttribute("rows", rows);
        model.addAttribute("total", new FinanceService.NetRow(f, "Total", s[0], s[1], s[2], s[3]));
        model.addAttribute("jobs", finance.jobs(f, t).stream().filter(j -> j.revenue().signum() != 0 || j.getCost().signum() != 0).toList());
        model.addAttribute("statement", finance.incomeStatement(f, t));
        model.addAttribute("by", g); model.addAttribute("from", f); model.addAttribute("to", t);
        model.addAttribute("activePage", "report-net-profit");
        return "rpt-net-profit";
    }

    @GetMapping("/Reports/ProjectProfitability")
    @Transactional(readOnly = true)
    public String profitability(@RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        LocalDate f = date(from), t = date(to);
        boolean ranged = f != null || t != null;
        LocalDate a = f == null ? LocalDate.of(2000, 1, 1) : f, b = t == null ? LocalDate.of(2999, 12, 31) : t;
        List<FinanceService.JobProfit> jobs = finance.jobs(a, b).stream()
                .filter(j -> !ranged || j.revenue().signum() != 0 || j.getCost().signum() != 0).toList();
        model.addAttribute("from", f); model.addAttribute("to", t); model.addAttribute("ranged", ranged);
        BigDecimal rev = BigDecimal.ZERO, cost = BigDecimal.ZERO, contract = BigDecimal.ZERO, committed = BigDecimal.ZERO;
        for (var j : jobs) { rev = rev.add(j.revenue()); cost = cost.add(j.getCost()); contract = contract.add(FinanceService.z(j.contract())); committed = committed.add(j.committed()); }
        model.addAttribute("jobs", jobs);
        model.addAttribute("rev", rev); model.addAttribute("cost", cost); model.addAttribute("contract", contract); model.addAttribute("committed", committed);
        model.addAttribute("margin", FinanceService.pct(rev.subtract(cost), rev));
        model.addAttribute("activePage", "report-project-profitability");
        return "rpt-profitability";
    }

    @GetMapping("/Reports/ProjectProfitability/{jobId}")
    @Transactional(readOnly = true)
    public String jobProfit(@PathVariable Long jobId, Model model) {
        model.addAttribute("j", finance.job(jobId));
        model.addAttribute("months", finance.monthly(LocalDate.of(2000, 1, 1), LocalDate.of(2999, 12, 31)).stream().filter(r -> r.jobId().equals(jobId)).toList());
        model.addAttribute("activePage", "report-project-profitability");
        return "rpt-job-profit";
    }

    @GetMapping("/Reports/ProjectExpenseBreakdown")
    @Transactional(readOnly = true)
    public String breakdown(@RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        LocalDate t = Optional.ofNullable(date(to)).orElse(LocalDate.now());
        LocalDate f = Optional.ofNullable(date(from)).orElse(LocalDate.of(t.getYear(), 1, 1));
        List<FinanceService.JobProfit> jobs = finance.jobs(f, t).stream().filter(j -> j.getCost().signum() != 0).toList();
        BigDecimal[] tot = new BigDecimal[7]; Arrays.fill(tot, BigDecimal.ZERO);
        for (var j : jobs) {
            tot[0] = tot[0].add(j.materials()); tot[1] = tot[1].add(j.labor()); tot[2] = tot[2].add(j.subcon()); tot[3] = tot[3].add(j.equipment());
            tot[4] = tot[4].add(j.otherDirect()); tot[5] = tot[5].add(j.siteExpenses()); tot[6] = tot[6].add(j.getCost());
        }
        model.addAttribute("jobs", jobs); model.addAttribute("t", tot); model.addAttribute("from", f); model.addAttribute("to", t);
        model.addAttribute("activePage", "report-project-expenses");
        return "rpt-expense-breakdown";
    }

    @GetMapping("/Reports/ProjectMonthlySummary")
    @Transactional(readOnly = true)
    public String monthly(@RequestParam(required = false) String year, @RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        int y; try { y = Integer.parseInt(year); } catch (Exception e) { y = LocalDate.now().getYear(); }
        LocalDate t = Optional.ofNullable(date(to)).orElse(LocalDate.of(y, 12, 31));
        LocalDate f = Optional.ofNullable(date(from)).orElse(LocalDate.of(to == null ? y : t.getYear(), 1, 1));
        var rows = finance.monthly(f, t);
        model.addAttribute("from", f); model.addAttribute("to", t);
        Map<YearMonth, BigDecimal[]> byMonth = new TreeMap<>();
        for (var r : rows) {
            BigDecimal[] v = byMonth.computeIfAbsent(r.month(), k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            v[0] = v[0].add(r.revenue()); v[1] = v[1].add(r.cost());
        }
        model.addAttribute("rows", rows); model.addAttribute("byMonth", byMonth); model.addAttribute("year", y);
        model.addAttribute("jobMap", lookups.jobMap());
        model.addAttribute("activePage", "report-project-monthly");
        return "rpt-project-monthly";
    }

    // ================================================================== inventory reports

    @GetMapping("/Reports/InventorySummary")
    @Transactional(readOnly = true)
    public String inventorySummary(Model model) {
        List<Material> ms = materials.findAllByOrderByNameAsc();
        BigDecimal value = ms.stream().map(Material::getStockValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        model.addAttribute("materials", ms); model.addAttribute("value", value);
        model.addAttribute("ledgerValue", ledger.balanceOf(ledger.id(Acct.INVENTORY), LocalDate.now()));
        model.addAttribute("low", ms.stream().filter(Material::isLow).count());
        model.addAttribute("categoryMap", lookups.categoryMap());
        model.addAttribute("activePage", "report-inventory-summary");
        return "rpt-inventory-summary";
    }

    public record MoveRow(Material material, BigDecimal opening, BigDecimal in, BigDecimal out, BigDecimal closing, BigDecimal inValue, BigDecimal outValue) {}

    @GetMapping("/Reports/InventoryMovement")
    @Transactional(readOnly = true)
    public String inventoryMovement(@RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        LocalDate t = Optional.ofNullable(date(to)).orElse(LocalDate.now());
        LocalDate f = Optional.ofNullable(date(from)).orElse(t.withDayOfMonth(1));
        Map<Long, BigDecimal[]> m = new HashMap<>();
        for (StockMovement s : movements.findAll()) {
            if ("MOVE".equals(s.kind)) continue; // between our own locations: nothing came in or went out
            BigDecimal[] v = m.computeIfAbsent(s.materialId, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            if (s.movedOn.isBefore(f)) v[0] = v[0].add(s.qty);
            else if (!s.movedOn.isAfter(t)) {
                if (s.qty.signum() > 0) { v[1] = v[1].add(s.qty); v[3] = v[3].add(s.getAmount()); }
                else { v[2] = v[2].add(s.qty.negate()); v[4] = v[4].add(s.getAmount().negate()); }
            }
        }
        List<MoveRow> rows = new ArrayList<>();
        for (Material mt : materials.findAllByOrderByNameAsc()) {
            BigDecimal[] v = m.get(mt.id);
            if (v == null) continue;
            if (v[1].signum() == 0 && v[2].signum() == 0 && v[0].signum() == 0) continue;
            rows.add(new MoveRow(mt, v[0], v[1], v[2], v[0].add(v[1]).subtract(v[2]), v[3], v[4]));
        }
        model.addAttribute("rows", rows); model.addAttribute("from", f); model.addAttribute("to", t);
        model.addAttribute("activePage", "report-inventory-movement");
        return "rpt-inventory-movement";
    }
}
