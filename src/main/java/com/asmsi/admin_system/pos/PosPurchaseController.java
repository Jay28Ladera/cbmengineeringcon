package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.entity.User;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Store POS › Deliveries (with suppliers and what is owed to them) and Expenses. Supervisors only. */
@Controller
@RequestMapping("/POS")
public class PosPurchaseController {
    private final PosDeliveryRepository deliveries;
    private final PosDeliveryLineRepository lines;
    private final PosSupplierPaymentRepository payments;
    private final PosSupplierRepository suppliers;
    private final PosExpenseRepository expenses;
    private final PosCashMoveRepository cashMoves;
    private final PosStoreRepository stores;
    private final PosItemRepository items;
    private final PosPurchaseService service;
    private final PosCatalogService catalog;
    private final PosApprovalService approvals;

    public PosPurchaseController(PosDeliveryRepository deliveries, PosDeliveryLineRepository lines, PosSupplierPaymentRepository payments, PosSupplierRepository suppliers, PosExpenseRepository expenses,
                                 PosCashMoveRepository cashMoves, PosStoreRepository stores, PosItemRepository items, PosPurchaseService service, PosCatalogService catalog, PosApprovalService approvals) {
        this.deliveries = deliveries; this.lines = lines; this.payments = payments; this.suppliers = suppliers; this.expenses = expenses; this.cashMoves = cashMoves;
        this.stores = stores; this.items = items; this.service = service; this.catalog = catalog; this.approvals = approvals;
    }

    @ModelAttribute
    void supervisorOnly(@AuthenticationPrincipal User u) { if (!approvals.supervisor(u)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only store supervisors can open this page."); }
    private static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND); }

    private String act(RedirectAttributes ra, String back, java.util.function.Supplier<String> what) {
        try { ra.addFlashAttribute("success", what.get()); }
        catch (PosException e) { ra.addFlashAttribute("error", e.getMessage()); }
        catch (DataAccessException e) { ra.addFlashAttribute("error", "Someone else saved at the same time. Please try again."); }
        return "redirect:" + back;
    }
    private Map<Long, String> storeNames() { Map<Long, String> m = new HashMap<>(); stores.findAll().forEach(s -> m.put(s.id, s.name)); return m; }
    private static Map<String, String> methods() { Map<String, String> m = new LinkedHashMap<>(PosMethod.all()); m.remove(PosMethod.ACCOUNT); return m; }

    // ================================================================== deliveries

    public record SupplierRow(PosSupplier s, BigDecimal owed, boolean overdue) {}

    @GetMapping("/Deliveries")
    public String list(Model model) {
        Map<Long, BigDecimal> owed = new HashMap<>(); Set<Long> late = new HashSet<>(); BigDecimal total = BigDecimal.ZERO, overdue = BigDecimal.ZERO;
        for (PosDelivery d : deliveries.unpaid()) {
            owed.merge(d.supplierId, d.getBalance(), BigDecimal::add); total = total.add(d.getBalance());
            if (d.isOverdue()) { late.add(d.supplierId); overdue = overdue.add(d.getBalance()); }
        }
        List<PosSupplier> all = suppliers.findAllByOrderByNameAsc(); Map<Long, String> names = new HashMap<>(); all.forEach(s -> names.put(s.id, s.name));
        model.addAttribute("rows", deliveries.findTop200ByOrderByIdDesc()); model.addAttribute("supplierMap", names); model.addAttribute("storeMap", storeNames());
        model.addAttribute("suppliers", all.stream().map(s -> new SupplierRow(s, owed.getOrDefault(s.id, BigDecimal.ZERO), late.contains(s.id))).toList());
        model.addAttribute("owed", total); model.addAttribute("overdue", overdue);
        model.addAttribute("activePage", "pos-deliveries");
        return "pos-deliveries";
    }

    @GetMapping("/Deliveries/new")
    public String form(@RequestParam(required = false) Long store, Model model) {
        model.addAttribute("items", items.findByActiveTrueOrderByNameAsc()); model.addAttribute("stores", stores.findByActiveTrueOrderByNameAsc()); model.addAttribute("storeId", store);
        model.addAttribute("suppliers", suppliers.findAllByOrderByNameAsc().stream().filter(s -> s.active).toList());
        model.addAttribute("methods", methods()); model.addAttribute("vat", catalog.vat()); model.addAttribute("today", LocalDate.now());
        if (!model.containsAttribute("f")) model.addAttribute("f", new HashMap<String, String>());
        if (!model.containsAttribute("typed")) model.addAttribute("typed", Collections.singletonList(new String[3]));
        model.addAttribute("activePage", "pos-deliveries");
        return "pos-delivery-form";
    }

    @PostMapping("/Deliveries")
    public String receive(@AuthenticationPrincipal User u, @RequestParam(required = false) Long storeId, @RequestParam(required = false) String supplierId, @RequestParam(required = false) String refNo,
                          @RequestParam(required = false) String receivedOn, @RequestParam(defaultValue = "false") boolean supplierVat, @RequestParam(required = false) String paid,
                          @RequestParam(required = false) String method, @RequestParam(required = false) String reference, @RequestParam(required = false) String note,
                          jakarta.servlet.http.HttpServletRequest form, RedirectAttributes ra) {
        List<String> item = PosFmt.all(form, "line_item"), qty = PosFmt.all(form, "line_qty"), price = PosFmt.all(form, "line_price");
        List<PosPurchaseService.Line> in = new ArrayList<>(); List<String[]> typed = new ArrayList<>();
        for (int i = 0; i < item.size(); i++) {
            in.add(new PosPurchaseService.Line(PosFmt.id(item.get(i)), PosFmt.num(PosFmt.at(qty, i)), PosFmt.num(PosFmt.at(price, i))));
            typed.add(new String[]{item.get(i), PosFmt.at(qty, i), PosFmt.at(price, i)});
        }
        try {
            if (!PosFmt.blank(paid) && PosFmt.num(paid) == null) throw new PosException("Check the amount paid.");
            PosDelivery d = service.receive(storeId, PosFmt.id(supplierId), refNo, PosFmt.date(receivedOn), supplierVat, in, PosFmt.num(paid), method, reference, note, PosApprovalService.nameOf(u));
            ra.addFlashAttribute("success", d.number + " saved. The items are in the store's stock.");
            return "redirect:/POS/Deliveries/" + d.id;
        } catch (PosException e) { ra.addFlashAttribute("error", e.getMessage()); }
        catch (DataAccessException e) { ra.addFlashAttribute("error", "Someone else saved at the same time. Please try again."); }
        // Nothing was saved: show the form again with what was typed.
        Map<String, String> f = new HashMap<>();
        f.put("supplierId", supplierId); f.put("refNo", refNo); f.put("receivedOn", receivedOn); f.put("paid", paid); f.put("method", method); f.put("reference", reference); f.put("note", note); f.put("noVat", supplierVat ? null : "1");
        if (!typed.isEmpty()) ra.addFlashAttribute("typed", typed);
        ra.addFlashAttribute("f", f);
        return "redirect:/POS/Deliveries/new" + (storeId == null ? "" : "?store=" + storeId);
    }

    @GetMapping("/Deliveries/{id}")
    public String delivery(@PathVariable Long id, Model model) {
        PosDelivery d = deliveries.findById(id).orElseThrow(PosPurchaseController::missing);
        model.addAttribute("d", d); model.addAttribute("lines", lines.findByDeliveryIdOrderByIdAsc(id)); model.addAttribute("payments", payments.findByDeliveryIdOrderByIdAsc(id));
        model.addAttribute("supplier", suppliers.findById(d.supplierId).orElseThrow()); model.addAttribute("store", stores.findById(d.storeId).orElseThrow());
        model.addAttribute("methods", methods()); model.addAttribute("today", LocalDate.now());
        model.addAttribute("activePage", "pos-deliveries");
        return "pos-delivery";
    }

    @PostMapping("/Deliveries/{id}/pay")
    public String pay(@AuthenticationPrincipal User u, @PathVariable Long id, @RequestParam(required = false) String amount, @RequestParam(required = false) String method, @RequestParam(required = false) String reference,
                      @RequestParam(required = false) String paidOn, RedirectAttributes ra) {
        return act(ra, "/POS/Deliveries/" + id, () -> {
            PosDelivery d = service.pay(id, PosFmt.num(amount), method, reference, PosFmt.date(paidOn), PosApprovalService.nameOf(u));
            return "Payment saved. " + (d.getBalance().signum() == 0 ? "This delivery is fully paid." : "Still owed: ₱" + new PosFmt().m(d.getBalance()) + ".");
        });
    }

    @PostMapping("/Deliveries/{id}/cancel")
    public String cancel(@AuthenticationPrincipal User u, @PathVariable Long id, @RequestParam(required = false) String reason, RedirectAttributes ra) {
        return act(ra, "/POS/Deliveries/" + id, () -> service.cancel(id, reason, PosApprovalService.nameOf(u)).number + " is cancelled. Its items left the stock.");
    }

    @PostMapping("/Suppliers")
    public String supplier(@RequestParam(required = false) String id, @RequestParam(required = false) String name, @RequestParam(required = false) String contact, @RequestParam(required = false) String phone, @RequestParam(required = false) String tin,
                           @RequestParam(required = false) String address, @RequestParam(required = false) String termsDays, @RequestParam(defaultValue = "false") boolean active, RedirectAttributes ra) {
        return act(ra, "/POS/Deliveries", () -> {
            Long sid = PosFmt.id(id);
            PosSupplier s = sid == null ? new PosSupplier() : suppliers.findById(sid).orElseThrow(PosPurchaseController::missing);
            if (PosFmt.blank(name)) throw new PosException("Enter the supplier's name.");
            if (suppliers.findAllByOrderByNameAsc().stream().anyMatch(x -> !x.id.equals(sid) && x.name.equalsIgnoreCase(name.trim()))) throw new PosException(name.trim() + " is already in the list.");
            if (!PosFmt.blank(termsDays) && !termsDays.trim().matches("\\d{1,3}")) throw new PosException("Enter the days to pay as a number, e.g. 30.");
            s.name = PosFmt.cut(name, 160); s.contact = PosFmt.cut(contact, 120); s.phone = PosFmt.cut(phone, 60); s.tin = PosFmt.cut(tin, 40); s.address = PosFmt.cut(address, 300);
            s.termsDays = PosFmt.blank(termsDays) ? 0 : Integer.parseInt(termsDays.trim()); s.active = sid == null || active;
            return suppliers.save(s).name + " saved.";
        });
    }

    // ================================================================== expenses

    /** id is empty for expenses paid from the drawer: those belong to their shift. */
    public record ExpenseRow(Long id, LocalDate on, String store, String category, String description, String refNo, BigDecimal amount, boolean cancelled, String by) {}

    @GetMapping("/Expenses")
    public String expenses(@RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        LocalDate t = Optional.ofNullable(PosFmt.date(to)).orElse(LocalDate.now()), f = Optional.ofNullable(PosFmt.date(from)).orElse(t.withDayOfMonth(1));
        if (f.isAfter(t)) { LocalDate x = f; f = t; t = x; }
        Map<Long, String> names = storeNames(); List<ExpenseRow> rows = new ArrayList<>(); BigDecimal total = BigDecimal.ZERO;
        for (PosExpense e : expenses.findBySpentOnBetweenOrderBySpentOnDescIdDesc(f, t)) rows.add(new ExpenseRow(e.id, e.spentOn, names.get(e.storeId), e.category, e.description, e.refNo, e.amount, e.cancelled, e.createdBy));
        for (Object[] r : cashMoves.expenses(f.atStartOfDay(), t.plusDays(1).atStartOfDay())) {
            PosCashMove m = (PosCashMove) r[1];
            rows.add(new ExpenseRow(null, m.createdAt.toLocalDate(), names.get((Long) r[0]), m.category == null ? "Other" : m.category, m.reason, "From the drawer", m.amount, false, m.createdBy));
        }
        rows.sort(Comparator.comparing(ExpenseRow::on).reversed());
        for (ExpenseRow r : rows) if (!r.cancelled()) total = total.add(r.amount());
        model.addAttribute("rows", rows); model.addAttribute("total", total); model.addAttribute("from", f); model.addAttribute("to", t); model.addAttribute("today", LocalDate.now());
        model.addAttribute("stores", stores.findByActiveTrueOrderByNameAsc()); model.addAttribute("kinds", PosExpense.KINDS);
        model.addAttribute("activePage", "pos-expenses");
        return "pos-expenses";
    }

    @PostMapping("/Expenses")
    public String addExpense(@AuthenticationPrincipal User u, @RequestParam(required = false) Long storeId, @RequestParam(required = false) String spentOn, @RequestParam(required = false) String category, @RequestParam(required = false) String description,
                             @RequestParam(required = false) String amount, @RequestParam(required = false) String refNo, RedirectAttributes ra) {
        return act(ra, "/POS/Expenses", () -> {
            PosStore s = stores.findById(storeId == null ? -1L : storeId).orElseThrow(() -> new PosException("Choose the store."));
            BigDecimal a = PosFmt.r2(PosFmt.num(amount)); LocalDate on = Optional.ofNullable(PosFmt.date(spentOn)).orElse(LocalDate.now());
            if (a.signum() <= 0) throw new PosException("Enter the amount.");
            if (PosFmt.blank(category)) throw new PosException("Choose the kind of expense.");
            if (PosFmt.blank(description)) throw new PosException("Enter what it is for.");
            if (on.isAfter(LocalDate.now())) throw new PosException("The date can't be in the future.");
            PosExpense e = new PosExpense();
            e.storeId = s.id; e.spentOn = on; e.category = PosFmt.cut(category, 60); e.description = PosFmt.cut(description, 200); e.amount = a; e.refNo = PosFmt.cut(refNo, 60); e.createdBy = PosApprovalService.nameOf(u);
            expenses.save(e);
            return "Expense of ₱" + new PosFmt().m(e.amount) + " saved.";
        });
    }

    @PostMapping("/Expenses/{id}/cancel")
    public String cancelExpense(@PathVariable Long id, RedirectAttributes ra) {
        return act(ra, "/POS/Expenses", () -> { PosExpense e = expenses.findById(id).orElseThrow(PosPurchaseController::missing); e.cancelled = true; expenses.save(e); return "Expense cancelled."; });
    }
}
