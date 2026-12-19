package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.accounting.AccountRepository;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.inventory.Material;
import com.asmsi.admin_system.inventory.MaterialCategory;
import com.asmsi.admin_system.inventory.MaterialCategoryRepository;
import com.asmsi.admin_system.inventory.MaterialRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The counter: selling, shifts, receipts, voids, returns and customers' payments. Open to everyone with the Store POS module.
 * Handlers that change something must not load the record first: the services lock it, and a copy loaded earlier would be stale.
 */
@Controller
@RequestMapping("/POS")
public class PosTillController {
    private final PosStoreRepository stores;
    private final PosProductRepository products;
    private final PosStockRepository stocks;
    private final PosCustomerRepository customers;
    private final PosShiftRepository shifts;
    private final PosSaleRepository sales;
    private final PosSaleLineRepository lines;
    private final PosPaymentRepository payments;
    private final PosReturnRepository returns;
    private final PosReturnLineRepository returnLines;
    private final PosCashMoveRepository cashMoves;
    private final PosCollectionRepository collections;
    private final PosHoldRepository holds;
    private final MaterialRepository materials;
    private final MaterialCategoryRepository categories;
    private final AccountRepository accounts;
    private final PosSaleService saleService;
    private final PosShiftService shiftService;
    private final PosApprovalService approvals;

    public PosTillController(PosStoreRepository stores, PosProductRepository products, PosStockRepository stocks, PosCustomerRepository customers, PosShiftRepository shifts,
                             PosSaleRepository sales, PosSaleLineRepository lines, PosPaymentRepository payments, PosReturnRepository returns, PosReturnLineRepository returnLines,
                             PosCashMoveRepository cashMoves, PosCollectionRepository collections, PosHoldRepository holds, MaterialRepository materials,
                             MaterialCategoryRepository categories, AccountRepository accounts, PosSaleService saleService, PosShiftService shiftService, PosApprovalService approvals) {
        this.stores = stores; this.products = products; this.stocks = stocks; this.customers = customers; this.shifts = shifts; this.sales = sales; this.lines = lines;
        this.payments = payments; this.returns = returns; this.returnLines = returnLines; this.cashMoves = cashMoves; this.collections = collections; this.holds = holds;
        this.materials = materials; this.categories = categories; this.accounts = accounts; this.saleService = saleService; this.shiftService = shiftService; this.approvals = approvals;
    }

    private static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND); }

    /** Runs a form action and reports the result on the next page. */
    private String act(RedirectAttributes ra, String back, java.util.function.Supplier<String> what) {
        try { ra.addFlashAttribute("success", what.get()); }
        catch (PosException e) { ra.addFlashAttribute("error", e.getMessage()); }
        catch (DataAccessException e) { ra.addFlashAttribute("error", "Someone else saved at the same time. Please try again."); }
        return "redirect:" + back;
    }

    private void common(Model model, User u, String page) {
        model.addAttribute("activePage", page);
        model.addAttribute("supervisor", approvals.supervisor(u));
        model.addAttribute("approvers", approvals.approvers());
        model.addAttribute("methods", PosMethod.all());
    }

    // ================================================================== selling

    @GetMapping({"", "/"})
    public String sell(@AuthenticationPrincipal User u, Model model) {
        common(model, u, "pos-sell");
        PosShift s = shiftService.current(u).orElse(null);
        model.addAttribute("shift", s);
        model.addAttribute("stores", stores.findByActiveTrueOrderByNameAsc());
        if (s != null) {
            model.addAttribute("store", stores.findById(s.storeId).orElseThrow());
            model.addAttribute("oldShift", s.openedAt.toLocalDate().isBefore(LocalDate.now()));
        }
        return "pos-sell";
    }

    public record ItemRow(Long id, String code, String barcode, String name, String unit, Long category, BigDecimal price, BigDecimal contractorPrice, boolean decimal, BigDecimal stock) {}
    public record CustomerRow(Long id, String name, String phone, boolean contractor, BigDecimal limit, BigDecimal balance) {}
    public record Catalog(List<ItemRow> items, List<CustomerRow> customers, Map<Long, String> categories, long held) {}

    /** Everything the till needs to search and price without asking the server for each item. Costs are never sent. */
    @GetMapping("/api/catalog")
    @ResponseBody
    public ResponseEntity<?> catalog(@AuthenticationPrincipal User u) {
        PosShift s = shiftService.current(u).orElse(null);
        if (s == null) return error("Open your shift first.", false);
        Map<Long, PosProduct> prod = new HashMap<>(); products.findAll().forEach(p -> prod.put(p.materialId, p));
        Map<Long, BigDecimal> onHand = new HashMap<>(); stocks.findByStoreId(s.storeId).forEach(k -> onHand.put(k.materialId, k.onHand));
        List<ItemRow> items = new ArrayList<>();
        for (Material m : materials.findByActiveTrueOrderByNameAsc()) {
            PosProduct p = prod.get(m.id);
            if (p == null || !p.active || p.price.signum() <= 0) continue;
            items.add(new ItemRow(m.id, m.code, p.barcode, m.name, m.unit, m.categoryId, p.price, p.priceFor(true), p.allowDecimal, onHand.getOrDefault(m.id, BigDecimal.ZERO)));
        }
        Map<Long, String> cat = new LinkedHashMap<>();
        for (MaterialCategory c : categories.findAllByOrderByNameAsc()) cat.put(c.id, c.name);
        return ResponseEntity.ok(new Catalog(items, customers.findByActiveTrueOrderByNameAsc().stream().map(PosTillController::row).toList(), cat, holds.countByStoreId(s.storeId)));
    }
    private static CustomerRow row(PosCustomer c) { return new CustomerRow(c.id, c.name, c.phone, c.contractor, c.creditLimit, c.balance); }

    private static ResponseEntity<Map<String, Object>> error(String message, boolean approval) { return ResponseEntity.badRequest().body(Map.of("error", message, "approval", approval)); }
    private static ResponseEntity<?> api(java.util.function.Supplier<Object> what) {
        try { return ResponseEntity.ok(what.get()); }
        catch (PosException e) { return error(e.getMessage(), e.approval); }
        catch (DataAccessException e) { return error("Someone else saved at the same time. Please try again.", false); }
    }

    @PostMapping("/api/checkout")
    @ResponseBody
    public ResponseEntity<?> checkout(@AuthenticationPrincipal User u, @RequestBody PosSaleService.Checkout c) {
        return api(() -> {
            PosSale s = saleService.checkout(u, c, approvals.authorize(u, c.approverId(), c.pin()));
            return Map.of("id", s.id, "number", s.number, "total", s.total, "change", s.changeDue);
        });
    }

    public record HoldForm(String label, String cart) {}

    @PostMapping("/api/holds")
    @ResponseBody
    public ResponseEntity<?> hold(@AuthenticationPrincipal User u, @RequestBody HoldForm f) {
        return api(() -> {
            PosShift s = shiftService.current(u).orElseThrow(() -> new PosException("Open your shift first."));
            if (PosFmt.blank(f.cart()) || f.cart().length() > 20000) throw new PosException("This cart can't be put on hold.");
            if (holds.countByStoreId(s.storeId) >= 50) throw new PosException("There are already 50 sales on hold. Finish or delete some first.");
            PosHold h = new PosHold();
            h.storeId = s.storeId; h.label = Optional.ofNullable(PosFmt.cut(f.label(), 80)).orElse("Customer"); h.cart = f.cart(); h.createdBy = PosApprovalService.nameOf(u);
            holds.save(h);
            return Map.of("held", holds.countByStoreId(s.storeId));
        });
    }

    @GetMapping("/api/holds")
    @ResponseBody
    public ResponseEntity<?> holds(@AuthenticationPrincipal User u) {
        return api(() -> {
            PosShift s = shiftService.current(u).orElseThrow(() -> new PosException("Open your shift first."));
            return holds.findByStoreIdOrderByIdAsc(s.storeId);
        });
    }

    @PostMapping("/api/holds/{id}/delete")
    @ResponseBody
    public ResponseEntity<?> dropHold(@AuthenticationPrincipal User u, @PathVariable Long id) {
        return api(() -> {
            PosShift s = shiftService.current(u).orElseThrow(() -> new PosException("Open your shift first."));
            holds.findById(id).filter(h -> h.storeId.equals(s.storeId)).ifPresent(holds::delete);
            return Map.of("held", holds.countByStoreId(s.storeId));
        });
    }

    public record NewCustomer(String name, String phone, String tin, String address) {}

    /** Quick add at the till: regular price and no credit. A supervisor sets those in Customers. */
    @PostMapping("/api/customers")
    @ResponseBody
    public ResponseEntity<?> addCustomer(@RequestBody NewCustomer f) {
        return api(() -> {
            if (PosFmt.blank(f.name())) throw new PosException("Enter the customer's name.");
            PosCustomer c = new PosCustomer();
            c.name = PosFmt.cut(f.name(), 160); c.phone = PosFmt.cut(f.phone(), 60); c.tin = PosFmt.cut(f.tin(), 40); c.address = PosFmt.cut(f.address(), 300);
            return row(customers.save(c));
        });
    }

    // ================================================================== shifts

    @PostMapping("/open")
    public String open(@AuthenticationPrincipal User u, @RequestParam(required = false) Long storeId, @RequestParam(required = false) String cash, RedirectAttributes ra) {
        return act(ra, "/POS", () -> "Shift " + shiftService.open(u, storeId, PosFmt.num(cash)).number + " is open.");
    }

    @PostMapping("/cash")
    public String cash(@AuthenticationPrincipal User u, @RequestParam(required = false) String kind, @RequestParam(required = false) String amount, @RequestParam(required = false) String reason,
                       @RequestParam(required = false) String accountId, @RequestParam(required = false) String approverId, @RequestParam(required = false) String pin,
                       @RequestParam(required = false) Long shiftId, RedirectAttributes ra) {
        return act(ra, shiftId == null ? "/POS/Shifts" : "/POS/Shifts/" + shiftId, () -> {
            Long account = PosFmt.id(accountId);
            if ("EXPENSE".equals(kind) && expenseAccounts().stream().noneMatch(a -> a.id.equals(account))) throw new PosException("Choose the kind of expense.");
            PosCashMove m = shiftService.cashMove(u, kind, PosFmt.num(amount), reason, account, approvals.authorize(u, PosFmt.id(approverId), pin));
            return ("IN".equals(m.kind) ? "Cash added: ₱" : "Cash taken out: ₱") + new PosFmt().m(m.amount) + ".";
        });
    }

    private List<com.asmsi.admin_system.accounting.Account> expenseAccounts() {
        return accounts.findByActiveTrueOrderByCodeAsc().stream().filter(a -> "EXPENSE".equals(a.type) && a.code.startsWith("6") && !a.systemAccount || com.asmsi.admin_system.accounting.Acct.MISC_EXPENSE.equals(a.code)).toList();
    }

    @GetMapping("/Shifts")
    public String shifts(@AuthenticationPrincipal User u, Model model) {
        common(model, u, "pos-shifts");
        model.addAttribute("rows", approvals.supervisor(u) ? shifts.findTop100ByOrderByIdDesc() : shifts.findTop100ByCashierIdOrderByIdDesc(u.getId()));
        model.addAttribute("storeMap", storeMap());
        return "pos-shifts";
    }
    private Map<Long, PosStore> storeMap() { Map<Long, PosStore> m = new HashMap<>(); stores.findAll().forEach(s -> m.put(s.id, s)); return m; }

    private PosShift visible(User u, Long id) {
        PosShift s = shifts.findById(id).orElseThrow(PosTillController::missing);
        if (!s.cashierId.equals(u.getId()) && !approvals.supervisor(u)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "That is another cashier's shift.");
        return s;
    }
    private void shiftModel(User u, PosShift s, Model model) {
        common(model, u, "pos-shifts");
        model.addAttribute("shift", s); model.addAttribute("mine", s.cashierId.equals(u.getId()));
        model.addAttribute("store", stores.findById(s.storeId).orElseThrow());
        model.addAttribute("sum", shiftService.summary(s));
        // The cashier counts first and sees the expected cash only after closing.
        model.addAttribute("showExpected", !s.isOpen() || approvals.supervisor(u));
        model.addAttribute("cashMoves", cashMoves.findByShiftIdOrderByIdAsc(s.id));
    }

    @GetMapping("/Shifts/{id}")
    public String shift(@AuthenticationPrincipal User u, @PathVariable Long id, Model model) {
        PosShift s = visible(u, id);
        shiftModel(u, s, model);
        model.addAttribute("sales", sales.findByShiftIdOrderByIdDesc(id));
        model.addAttribute("returns", returns.findByShiftIdOrderByIdAsc(id));
        model.addAttribute("bills", PosShiftService.BILLS);
        model.addAttribute("expenseAccounts", expenseAccounts());
        return "pos-shift";
    }

    @GetMapping("/Shifts/{id}/print")
    public String shiftPrint(@AuthenticationPrincipal User u, @PathVariable Long id, Model model) {
        shiftModel(u, visible(u, id), model);
        return "pos-reading";
    }

    @PostMapping("/Shifts/{id}/close")
    public String close(@AuthenticationPrincipal User u, @PathVariable Long id, @RequestParam Map<String, String> form, RedirectAttributes ra) {
        return act(ra, "/POS/Shifts/" + id, () -> {
            BigDecimal counted = BigDecimal.ZERO; StringBuilder d = new StringBuilder(); boolean any = false;
            for (int b : PosShiftService.BILLS) {
                String v = form.get("d" + b);
                if (PosFmt.blank(v)) continue;
                if (!v.trim().matches("\\d{1,6}")) throw new PosException("Enter whole numbers for the bills and coins.");
                long n = Long.parseLong(v.trim()); any = true;
                if (n > 0) { counted = counted.add(BigDecimal.valueOf(b * n)); d.append(d.length() > 0 ? ", " : "").append(b).append(" x ").append(n); }
            }
            if (!PosFmt.blank(form.get("coins"))) {
                BigDecimal c = PosFmt.num(form.get("coins"));
                if (c == null || c.signum() < 0) throw new PosException("Check the amount of centavo coins.");
                any = true; counted = counted.add(c);
                if (c.signum() > 0) d.append(d.length() > 0 ? ", " : "").append("centavos ").append(new PosFmt().m(c));
            }
            if (!any) throw new PosException("Count the cash in the drawer first (type 0 if it is empty).");
            PosShift s = shiftService.close(u, approvals.supervisor(u), id, counted, d.toString(), form.get("note"));
            int sign = s.getDifference().signum();
            return s.number + " is closed. " + (sign == 0 ? "The cash is exact." : (sign < 0 ? "Cash is short by ₱" : "Cash is over by ₱") + new PosFmt().m(s.getDifference().abs()) + ".");
        });
    }

    // ================================================================== sales

    @GetMapping("/Sales")
    public String sales(@AuthenticationPrincipal User u, @RequestParam(required = false) String date, @RequestParam(required = false) String q, Model model) {
        common(model, u, "pos-sales");
        LocalDate d = Optional.ofNullable(PosFmt.date(date)).orElse(LocalDate.now());
        boolean search = !PosFmt.blank(q);
        String s = search ? q.trim() : null;
        model.addAttribute("rows", search ? sales.findTop50ByNumberContainingIgnoreCaseOrInvoiceNoContainingIgnoreCaseOrCustomerNameContainingIgnoreCaseOrderByIdDesc(s, s, s)
                : sales.findTop300BySoldAtBetweenOrderByIdDesc(d.atStartOfDay(), d.plusDays(1).atStartOfDay().minusNanos(1000)));
        model.addAttribute("date", d); model.addAttribute("q", s); model.addAttribute("storeMap", storeMap());
        return "pos-sales";
    }

    private PosSale saleModel(Long id, Model model) {
        PosSale s = sales.findById(id).orElseThrow(PosTillController::missing);
        model.addAttribute("sale", s); model.addAttribute("lines", lines.findBySaleIdOrderByIdAsc(id));
        List<PosPayment> all = payments.findBySaleIdOrderByIdAsc(id);
        model.addAttribute("payments", all.stream().filter(p -> p.amount.signum() > 0).toList());
        model.addAttribute("store", stores.findById(s.storeId).orElseThrow());
        model.addAttribute("vatRegistered", saleService.isVatRegistered());
        return s;
    }

    @GetMapping("/Sales/{id}")
    public String sale(@AuthenticationPrincipal User u, @PathVariable Long id, Model model) {
        common(model, u, "pos-sales");
        PosSale s = saleModel(id, model);
        List<PosReturn> rs = returns.findBySaleIdOrderByIdAsc(id);
        Map<Long, List<PosReturnLine>> rl = new HashMap<>();
        if (!rs.isEmpty()) for (PosReturnLine l : returnLines.findByReturnIdIn(rs.stream().map(r -> r.id).toList())) rl.computeIfAbsent(l.returnId, k -> new ArrayList<>()).add(l);
        model.addAttribute("returns", rs); model.addAttribute("returnLines", rl);
        PosShift of = shifts.findById(s.shiftId).orElseThrow();
        model.addAttribute("canVoid", !s.isVoided() && of.isOpen() && s.returned.signum() == 0);
        PosShift mine = shiftService.current(u).orElse(null);
        model.addAttribute("canReturn", !s.isVoided() && s.getNet().signum() > 0);
        model.addAttribute("myShift", mine != null && mine.storeId.equals(s.storeId));
        model.addAttribute("owed", s.onAccount.subtract(s.accountReturned));
        return "pos-sale";
    }

    @GetMapping("/Sales/{id}/receipt")
    public String receipt(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean copy, Model model) {
        saleModel(id, model);
        model.addAttribute("copy", copy);
        return "pos-receipt";
    }

    @GetMapping("/Returns/{id}/receipt")
    public String returnSlip(@PathVariable Long id, Model model) {
        PosReturn r = returns.findById(id).orElseThrow(PosTillController::missing);
        saleModel(r.saleId, model);
        model.addAttribute("ret", r); model.addAttribute("back", returnLines.findByReturnIdIn(List.of(id)));
        model.addAttribute("copy", false);
        return "pos-receipt";
    }

    @PostMapping("/Sales/{id}/void")
    public String voidSale(@AuthenticationPrincipal User u, @PathVariable Long id, @RequestParam(required = false) String reason, @RequestParam(required = false) String approverId,
                           @RequestParam(required = false) String pin, RedirectAttributes ra) {
        return act(ra, "/POS/Sales/" + id, () -> saleService.voidSale(u, id, reason, approvals.authorize(u, PosFmt.id(approverId), pin)).number + " is void. The items are back in stock.");
    }

    @PostMapping("/Sales/{id}/return")
    public String returnItems(@AuthenticationPrincipal User u, @PathVariable Long id, @RequestParam Map<String, String> form, RedirectAttributes ra) {
        return act(ra, "/POS/Sales/" + id, () -> {
            Map<Long, BigDecimal> qty = new HashMap<>();
            for (var e : form.entrySet()) if (e.getKey().matches("qty_\\d{1,18}") && !PosFmt.blank(e.getValue())) {
                BigDecimal v = PosFmt.num(e.getValue());
                if (v == null) throw new PosException("Check the quantities.");
                qty.put(Long.valueOf(e.getKey().substring(4)), v);
            }
            PosReturn r = saleService.returnItems(u, id, qty, !"false".equals(form.get("restock")), form.get("method"), form.get("reference"), form.get("reason"),
                    approvals.authorize(u, PosFmt.id(form.get("approverId")), form.get("pin")));
            BigDecimal refund = r.total.subtract(r.credited);
            return r.number + " saved." + (refund.signum() > 0 ? " Refund ₱" + new PosFmt().m(refund) + "." : "") + (r.credited.signum() > 0 ? " ₱" + new PosFmt().m(r.credited) + " taken off the customer's account." : "");
        });
    }

    // ================================================================== customers

    @GetMapping("/Customers")
    public String customers(@AuthenticationPrincipal User u, Model model) {
        common(model, u, "pos-customers");
        List<PosCustomer> all = customers.findAllByOrderByNameAsc();
        model.addAttribute("rows", all);
        model.addAttribute("owed", all.stream().map(c -> c.balance).reduce(BigDecimal.ZERO, BigDecimal::add));
        return "pos-customers";
    }

    @PostMapping("/Customers")
    @org.springframework.transaction.annotation.Transactional
    public String saveCustomer(@AuthenticationPrincipal User u, @RequestParam(required = false) String id, @RequestParam(required = false) String name, @RequestParam(required = false) String phone,
                               @RequestParam(required = false) String tin, @RequestParam(required = false) String address, @RequestParam(defaultValue = "false") boolean contractor,
                               @RequestParam(required = false) String creditLimit, @RequestParam(defaultValue = "false") boolean active, RedirectAttributes ra) {
        Long cid = PosFmt.id(id);
        if (PosFmt.blank(name)) { ra.addFlashAttribute("error", "Enter the customer's name."); return "redirect:/POS/Customers"; }
        PosCustomer c = cid == null ? new PosCustomer() : customers.lock(cid).orElseThrow(PosTillController::missing);
        c.name = PosFmt.cut(name, 160); c.phone = PosFmt.cut(phone, 60); c.tin = PosFmt.cut(tin, 40); c.address = PosFmt.cut(address, 300);
        if (approvals.supervisor(u)) {
            BigDecimal l = PosFmt.num(creditLimit);
            if (!PosFmt.blank(creditLimit) && (l == null || l.signum() < 0)) { ra.addFlashAttribute("error", "Check the credit limit."); return "redirect:/POS/Customers"; }
            c.contractor = contractor; c.creditLimit = PosFmt.r2(l); c.active = cid == null || active;
        }
        customers.save(c);
        ra.addFlashAttribute("success", c.name + " saved.");
        return "redirect:/POS/Customers";
    }

    @GetMapping("/Customers/{id}")
    public String customer(@AuthenticationPrincipal User u, @PathVariable Long id, Model model) {
        common(model, u, "pos-customers");
        model.addAttribute("c", customers.findById(id).orElseThrow(PosTillController::missing));
        model.addAttribute("sales", sales.findTop200ByCustomerIdOrderByIdDesc(id));
        model.addAttribute("collections", collections.findTop200ByCustomerIdOrderByIdDesc(id));
        model.addAttribute("myShift", shiftService.current(u).isPresent());
        return "pos-customer";
    }

    @PostMapping("/Customers/{id}/collect")
    public String collect(@AuthenticationPrincipal User u, @PathVariable Long id, @RequestParam(required = false) String amount, @RequestParam(required = false) String method,
                          @RequestParam(required = false) String reference, RedirectAttributes ra) {
        return act(ra, "/POS/Customers/" + id, () -> {
            BigDecimal a = PosFmt.num(amount);
            if (a == null) throw new PosException("Enter the amount received.");
            PosCollection x = saleService.collect(u, id, a, method, reference);
            return x.number + ": ₱" + new PosFmt().m(x.amount) + " received. Balance: ₱" + new PosFmt().m(x.balanceAfter) + ".";
        });
    }
}
