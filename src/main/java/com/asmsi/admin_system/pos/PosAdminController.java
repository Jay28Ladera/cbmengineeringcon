package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.service.AccessService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Store POS › Products and prices, Store stock, Reports (supervisors, because they show costs) and Settings (administrators). */
@Controller
@RequestMapping("/POS")
public class PosAdminController {
    private final PosStoreRepository stores;
    private final PosItemRepository items;
    private final PosStockRepository stocks;
    private final PosStockMoveRepository moves;
    private final PosTransferRepository transfers;
    private final PosTransferLineRepository transferLines;
    private final PosSaleRepository sales;
    private final PosSaleLineRepository saleLines;
    private final PosReturnRepository returns;
    private final PosReturnLineRepository returnLines;
    private final PosPaymentRepository payments;
    private final PosExpenseRepository expenses;
    private final PosCashMoveRepository cashMoves;
    private final PosShiftRepository shifts;
    private final PosDeliveryRepository deliveries;
    private final PosSupplierPaymentRepository supplierPayments;
    private final PosCustomerRepository customers;
    private final PosStockService stockService;
    private final PosCatalogService catalog;
    private final PosApprovalService approvals;

    public PosAdminController(PosStoreRepository stores, PosItemRepository items, PosStockRepository stocks, PosStockMoveRepository moves, PosTransferRepository transfers,
                              PosTransferLineRepository transferLines, PosSaleRepository sales, PosSaleLineRepository saleLines, PosReturnRepository returns, PosReturnLineRepository returnLines,
                              PosPaymentRepository payments, PosExpenseRepository expenses, PosCashMoveRepository cashMoves, PosShiftRepository shifts,
                              PosDeliveryRepository deliveries, PosSupplierPaymentRepository supplierPayments, PosCustomerRepository customers, PosStockService stockService, PosCatalogService catalog, PosApprovalService approvals) {
        this.stores = stores; this.items = items; this.stocks = stocks; this.moves = moves; this.transfers = transfers; this.transferLines = transferLines; this.sales = sales;
        this.saleLines = saleLines; this.returns = returns; this.returnLines = returnLines; this.payments = payments; this.expenses = expenses; this.cashMoves = cashMoves; this.shifts = shifts;
        this.deliveries = deliveries; this.supplierPayments = supplierPayments; this.customers = customers; this.stockService = stockService; this.catalog = catalog; this.approvals = approvals;
    }

    private void supervisorOnly(User u) { if (!approvals.supervisor(u)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only store supervisors can open this page."); }
    private void adminOnly(User u) { if (!AccessService.isAdminRole(u.getRole())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only administrators can change the stores."); }

    private String act(RedirectAttributes ra, String back, java.util.function.Supplier<String> what) {
        try { ra.addFlashAttribute("success", what.get()); }
        catch (PosException | IllegalArgumentException e) { ra.addFlashAttribute("error", e.getMessage()); }
        catch (DataAccessException e) { ra.addFlashAttribute("error", "Someone else saved at the same time, or that value is already used. Please try again."); }
        return "redirect:" + back;
    }

    // ================================================================== products and prices

    public record ProductRow(PosItem i, BigDecimal cost, BigDecimal margin) {}

    private static BigDecimal net(BigDecimal price, boolean vat) { return vat ? price.multiply(new BigDecimal("100")).divide(new BigDecimal("112"), 4, RoundingMode.HALF_UP) : price; }

    @GetMapping("/Products")
    public String products(@AuthenticationPrincipal User u, @RequestParam(required = false) String q, @RequestParam(required = false) String unpriced,
                           @RequestParam(required = false) String page, jakarta.servlet.http.HttpServletRequest request, Model model) {
        supervisorOnly(u);
        List<PosItem> all = items.findAllByOrderByNameAsc(); Map<Long, BigDecimal> cost = catalog.costs(all); boolean vat = catalog.vat();
        String text = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        boolean unpricedOnly = "1".equals(unpriced);
        // the counts cover every item; the table shows the matches a page at a time
        List<ProductRow> rows = new ArrayList<>(); int priced = 0, below = 0; Set<String> cats = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (PosItem i : all) {
            BigDecimal c = cost.get(i.id), margin = null;
            if (i.category != null) cats.add(i.category);
            if (i.isPriced()) {
                priced++;
                BigDecimal n = net(i.price, vat && !i.vatExempt);
                if (c.signum() > 0) { margin = n.subtract(c).multiply(new BigDecimal("100")).divide(n, 1, RoundingMode.HALF_UP); if (margin.signum() < 0 && i.active) below++; }
            }
            if (unpricedOnly && i.isPriced()) continue;
            if (!text.isEmpty() && !has(i.code, text) && !has(i.name, text) && !has(i.barcode, text)) continue;
            rows.add(new ProductRow(i, c, margin));
        }
        var pager = com.asmsi.admin_system.service.Pager.of(request, page, rows.size());
        model.addAttribute("pager", pager); model.addAttribute("q", q == null ? "" : q.trim()); model.addAttribute("unpricedOnly", unpricedOnly);
        model.addAttribute("itemCount", all.size());
        model.addAttribute("rows", pager.slice(rows)); model.addAttribute("priced", priced); model.addAttribute("below", below);
        model.addAttribute("categories", cats); model.addAttribute("vat", vat); model.addAttribute("stores", stores.findByActiveTrueOrderByNameAsc());
        model.addAttribute("activePage", "pos-products");
        return "pos-products";
    }

    private static boolean has(String field, String text) { return field != null && field.toLowerCase(Locale.ROOT).contains(text); }

    @PostMapping("/Products")
    public String saveProduct(@AuthenticationPrincipal User u, @RequestParam(required = false) String id, @RequestParam(required = false) String code, @RequestParam(required = false) String name, @RequestParam(required = false) String unit,
                              @RequestParam(required = false) String category, @RequestParam(required = false) String barcode, @RequestParam(required = false) String price, @RequestParam(required = false) String contractorPrice,
                              @RequestParam(defaultValue = "false") boolean vatExempt, @RequestParam(defaultValue = "false") boolean allowDecimal, @RequestParam(defaultValue = "false") boolean active, RedirectAttributes ra) {
        supervisorOnly(u);
        return act(ra, "/POS/Products", () -> {
            BigDecimal p = PosFmt.num(price), cp = PosFmt.num(contractorPrice);
            if (!PosFmt.blank(price) && p == null || !PosFmt.blank(contractorPrice) && cp == null) throw new PosException("Check the prices.");
            PosItem x = catalog.save(new PosCatalogService.Form(PosFmt.id(id), code, name, unit, category, barcode, p, cp, vatExempt, allowDecimal, PosFmt.id(id) == null || active));
            return x.name + " saved" + (x.isPriced() ? " at ₱" + new PosFmt().m(x.price) : ". It has no price yet, so it doesn't appear at the till") + ".";
        });
    }

    @PostMapping("/Products/markup")
    public String markup(@AuthenticationPrincipal User u, @RequestParam(required = false) String markup, @RequestParam(required = false) String category, @RequestParam(required = false) String roundTo, RedirectAttributes ra) {
        supervisorOnly(u);
        return act(ra, "/POS/Products", () -> {
            int[] n = catalog.markup(PosFmt.num(markup), category, PosFmt.num(roundTo));
            return n[0] + " item(s) priced." + (n[1] > 0 ? " " + n[1] + " skipped because they have no cost yet." : "");
        });
    }

    @GetMapping("/Products/template.csv")
    public ResponseEntity<byte[]> template(@AuthenticationPrincipal User u) {
        supervisorOnly(u);
        return ResponseEntity.ok().header("Content-Type", "text/csv; charset=UTF-8").header("Content-Disposition", "attachment; filename=\"store-items.csv\"").body(("\uFEFF" + PosCatalogService.TEMPLATE).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @PostMapping("/Products/import")
    public String load(@AuthenticationPrincipal User u, @RequestParam(required = false) org.springframework.web.multipart.MultipartFile file, @RequestParam(required = false) String storeId, RedirectAttributes ra) {
        supervisorOnly(u);
        return act(ra, "/POS/Products", () -> {
            if (file == null || file.isEmpty()) throw new PosException("Choose the file.");
            try (var in = file.getInputStream()) {
                var r = catalog.load(file.getOriginalFilename(), in, PosFmt.id(storeId), PosApprovalService.nameOf(u));
                return r.added() + " item(s) added, " + r.updated() + " updated" + (r.stocked() > 0 ? ", opening stock entered for " + r.stocked() : "") + ".";
            } catch (java.io.IOException e) { throw new PosException("The file can't be read. Save it as CSV or Excel (.xlsx) and try again."); }
        });
    }

    // ================================================================== store stock

    public record StockRow(PosItem m, PosStock s) {}
    public record TransferRow(PosTransfer t, String from, String to, List<String> items) {}

    private PosStore pick(Long id) {
        List<PosStore> all = stores.findByActiveTrueOrderByNameAsc();
        return all.stream().filter(s -> s.id.equals(id)).findFirst().orElse(all.isEmpty() ? null : all.get(0));
    }

    @GetMapping("/Stock")
    public String stock(@AuthenticationPrincipal User u, @RequestParam(required = false) Long store, Model model) {
        supervisorOnly(u);
        PosStore st = pick(store);
        Map<Long, PosItem> mm = new LinkedHashMap<>(); items.findAllByOrderByNameAsc().forEach(m -> mm.put(m.id, m));
        Map<Long, PosStock> sm = new HashMap<>(); if (st != null) stocks.findByStoreId(st.id).forEach(s -> sm.put(s.itemId, s));
        List<StockRow> rows = new ArrayList<>(); BigDecimal value = BigDecimal.ZERO; int low = 0;
        for (PosItem m : mm.values()) { PosStock s = sm.get(m.id); if (s == null) continue; rows.add(new StockRow(m, s)); value = value.add(s.getValue()); if (s.isLow()) low++; }
        Map<Long, String> names = new HashMap<>(); stores.findAll().forEach(s -> names.put(s.id, s.name));
        List<PosTransfer> ts = transfers.findTop100ByOrderByIdDesc();
        Map<Long, List<String>> moved = new HashMap<>();
        if (!ts.isEmpty()) for (PosTransferLine l : transferLines.findByTransferIdInOrderByIdAsc(ts.stream().map(t -> t.id).toList())) {
            PosItem m = mm.get(l.itemId);
            moved.computeIfAbsent(l.transferId, k -> new ArrayList<>()).add(PosStockService.plain(l.qty) + " " + (m == null ? "" : m.unit + " " + m.name));
        }
        model.addAttribute("transfers", ts.stream().map(t -> new TransferRow(t, t.fromStoreId == null ? "Warehouse" : names.get(t.fromStoreId), t.toStoreId == null ? "Warehouse" : names.get(t.toStoreId), moved.getOrDefault(t.id, List.of()))).toList());
        model.addAttribute("store", st); model.addAttribute("stores", stores.findByActiveTrueOrderByNameAsc());
        model.addAttribute("rows", rows); model.addAttribute("value", value); model.addAttribute("low", low);
        model.addAttribute("items", mm.values().stream().filter(m -> m.active).toList()); model.addAttribute("today", LocalDate.now());
        model.addAttribute("activePage", "pos-stock");
        return "pos-stock";
    }

    @GetMapping("/Stock/{storeId}/{itemId}")
    public String stockCard(@AuthenticationPrincipal User u, @PathVariable Long storeId, @PathVariable Long itemId, Model model) {
        supervisorOnly(u);
        model.addAttribute("store", stores.findById(storeId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("m", items.findById(itemId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("stock", stocks.findByStoreIdAndItemId(storeId, itemId).orElseGet(PosStock::new));
        model.addAttribute("moves", moves.findTop300ByStoreIdAndItemIdOrderByIdDesc(storeId, itemId));
        model.addAttribute("activePage", "pos-stock");
        return "pos-stock-card";
    }

    @PostMapping("/Stock/transfer")
    public String transfer(@AuthenticationPrincipal User u, @RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(required = false) String movedOn,
                           @RequestParam(required = false) String note, jakarta.servlet.http.HttpServletRequest form, RedirectAttributes ra) {
        supervisorOnly(u);
        List<String> item = PosFmt.all(form, "line_item"), qty = PosFmt.all(form, "line_qty");
        Long f = PosFmt.id(from), t = PosFmt.id(to);
        return act(ra, "/POS/Stock" + (t != null ? "?store=" + t : f != null ? "?store=" + f : ""), () -> {
            List<PosStockService.Item> in = new ArrayList<>();
            for (int i = 0; i < item.size(); i++) {
                BigDecimal q = PosFmt.num(PosFmt.at(qty, i)); Long m = PosFmt.id(item.get(i));
                if (m != null && (q == null || q.signum() <= 0)) throw new PosException("Enter a quantity for every item.");
                in.add(new PosStockService.Item(m, q));
            }
            PosTransfer x = stockService.transfer(f, t, in, PosFmt.date(movedOn), note, PosApprovalService.nameOf(u));
            return x.number + " saved.";
        });
    }

    @PostMapping("/Stock/adjust")
    public String adjust(@AuthenticationPrincipal User u, @RequestParam Long storeId, @RequestParam(required = false) String itemId, @RequestParam(required = false) String reason, @RequestParam(required = false) String qty,
                         @RequestParam(required = false) String unitCost, @RequestParam(required = false) String note, RedirectAttributes ra) {
        supervisorOnly(u);
        return act(ra, "/POS/Stock?store=" + storeId, () -> {
            Long m = PosFmt.id(itemId);
            if (m == null) throw new PosException("Choose the item.");
            BigDecimal d = stockService.adjust(storeId, m, reason, PosFmt.num(qty), PosFmt.num(unitCost), note, PosApprovalService.nameOf(u));
            return d.signum() == 0 ? "The count matches. Nothing changed." : "Stock changed by " + (d.signum() > 0 ? "+" : "") + PosStockService.plain(d) + ".";
        });
    }

    @PostMapping("/Stock/reorder")
    public String reorder(@AuthenticationPrincipal User u, @RequestParam Long storeId, @RequestParam Long itemId, @RequestParam(required = false) String level, RedirectAttributes ra) {
        supervisorOnly(u);
        return act(ra, "/POS/Stock/" + storeId + "/" + itemId, () -> { stockService.setReorder(storeId, itemId, PosFmt.num(level)); return "Reorder level saved."; });
    }

    // ================================================================== reports

    public static class Tot {
        public final String name; public int count; public BigDecimal qty = BigDecimal.ZERO, sales = BigDecimal.ZERO, discount = BigDecimal.ZERO, returned = BigDecimal.ZERO, vat = BigDecimal.ZERO, cost = BigDecimal.ZERO;
        Tot(String name) { this.name = name; }
        public BigDecimal getNet() { return sales.subtract(returned); }
        /** Without VAT, less cost. */
        public BigDecimal getProfit() { return getNet().subtract(vat).subtract(cost); }
    }
    public record Report(LocalDate from, LocalDate to, Tot total, Collection<Tot> days, List<Tot> cashiers, List<Tot> items, Map<String, BigDecimal> methods, int voids, List<PosSale> sales) {}

    /** The store's own books for the dates chosen: what it earned and spent, and what it has and owes today. */
    public static class Income {
        public BigDecimal net = BigDecimal.ZERO, vatOut = BigDecimal.ZERO, vatIn = BigDecimal.ZERO, cost = BigDecimal.ZERO, stockChange = BigDecimal.ZERO, cashDiff = BigDecimal.ZERO, purchases = BigDecimal.ZERO, supplierPaid = BigDecimal.ZERO;
        public BigDecimal stockValue = BigDecimal.ZERO, customersOwe = BigDecimal.ZERO, weOwe = BigDecimal.ZERO;
        public final Map<String, BigDecimal> expenses = new TreeMap<>();
        public BigDecimal getSales() { return net.subtract(vatOut); }
        public BigDecimal getGross() { return getSales().subtract(cost); }
        public BigDecimal getExpenseTotal() { return expenses.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add); }
        public BigDecimal getIncome() { return getGross().add(stockChange).add(cashDiff).subtract(getExpenseTotal()); }
        public BigDecimal getVatDue() { return vatOut.subtract(vatIn); }
    }
    private Income income(Report r, Long store) {
        Income x = new Income(); java.util.function.Predicate<Object> here = id -> store == null || store.equals(id);
        LocalDateTime a = r.from().atStartOfDay(), b = r.to().plusDays(1).atStartOfDay();
        x.net = r.total().getNet(); x.vatOut = r.total().vat; x.cost = r.total().cost;
        for (Object[] v : moves.adjusted(a, b)) if (here.test(v[0])) x.stockChange = x.stockChange.add(((BigDecimal) v[1]).setScale(2, RoundingMode.HALF_UP));
        for (PosShift s : shifts.findByStatusAndClosedAtBetween("CLOSED", a, b.minusNanos(1000))) if (here.test(s.storeId)) x.cashDiff = x.cashDiff.add(s.getDifference());
        for (PosExpense e : expenses.findBySpentOnBetweenOrderBySpentOnDescIdDesc(r.from(), r.to())) if (here.test(e.storeId) && !e.cancelled) x.expenses.merge(e.category, e.amount, BigDecimal::add);
        for (Object[] v : cashMoves.expenses(a, b)) if (here.test(v[0])) { PosCashMove m = (PosCashMove) v[1]; x.expenses.merge(m.category == null ? "Other" : m.category, m.amount, BigDecimal::add); }
        for (PosDelivery d : deliveries.findByReceivedOnBetween(r.from(), r.to())) if (here.test(d.storeId) && !d.cancelled) { x.purchases = x.purchases.add(d.total); x.vatIn = x.vatIn.add(d.vat); }
        for (PosSupplierPayment p : supplierPayments.findByPaidOnBetweenAndCancelledFalse(r.from(), r.to())) if (here.test(p.storeId)) x.supplierPaid = x.supplierPaid.add(p.amount);
        for (PosStock s : stocks.findAll()) if (here.test(s.storeId)) x.stockValue = x.stockValue.add(s.getValue());
        for (PosDelivery d : deliveries.unpaid()) if (here.test(d.storeId)) x.weOwe = x.weOwe.add(d.getBalance());
        for (PosCustomer c : customers.findAll()) x.customersOwe = x.customersOwe.add(c.balance);
        return x;
    }

    private Report report(LocalDate from, LocalDate to, Long store) {
        LocalDateTime a = from.atStartOfDay(), b = to.plusDays(1).atStartOfDay();
        Tot total = new Tot("Total"); Map<String, Tot> days = new TreeMap<>(), cashiers = new HashMap<>(); Map<Long, Tot> items = new HashMap<>();
        int voids = 0; List<PosSale> list = new ArrayList<>(); Map<Long, PosSale> ok = new HashMap<>();
        for (PosSale s : sales.findBySoldAtBetweenOrderByIdAsc(a, b.minusNanos(1000))) {
            if (store != null && !store.equals(s.storeId)) continue;
            list.add(s);
            if (s.isVoided()) { voids++; continue; }
            ok.put(s.id, s);
            for (Tot t : List.of(total, days.computeIfAbsent(s.soldAt.toLocalDate().toString(), Tot::new), cashiers.computeIfAbsent(String.valueOf(s.cashierName), Tot::new))) {
                t.count++; t.sales = t.sales.add(s.total); t.discount = t.discount.add(s.discount); t.vat = t.vat.add(s.vat); t.cost = t.cost.add(s.cost);
            }
        }
        List<Long> ids = new ArrayList<>(ok.keySet());
        for (int i = 0; i < ids.size(); i += 1000) for (PosSaleLine l : saleLines.findBySaleIdIn(ids.subList(i, Math.min(ids.size(), i + 1000)))) {
            Tot t = items.computeIfAbsent(l.itemId, k -> new Tot(l.code + " · " + l.name));
            t.count++; t.qty = t.qty.add(l.qty); t.sales = t.sales.add(l.amount); t.cost = t.cost.add(l.unitCost.multiply(l.qty));
            if (!l.vatExempt && ok.get(l.saleId).vat.signum() > 0) t.vat = t.vat.add(vatIn(l.amount));
        }
        Map<Long, PosReturn> rs = new HashMap<>();
        for (PosReturn r : returns.findByReturnedAtBetweenOrderByIdAsc(a, b.minusNanos(1000))) {
            if (store != null && !store.equals(r.storeId)) continue;
            rs.put(r.id, r);
            for (Tot t : List.of(total, days.computeIfAbsent(r.returnedAt.toLocalDate().toString(), Tot::new), cashiers.computeIfAbsent(String.valueOf(r.createdBy), Tot::new))) {
                t.returned = t.returned.add(r.total); t.vat = t.vat.subtract(r.vat); if (r.restocked) t.cost = t.cost.subtract(r.cost);
            }
        }
        List<PosReturnLine> back = rs.isEmpty() ? List.of() : returnLines.findByReturnIdIn(rs.keySet());
        Map<Long, Boolean> exempt = new HashMap<>(); saleLines.findAllById(back.stream().map(l -> l.saleLineId).distinct().toList()).forEach(l -> exempt.put(l.id, l.vatExempt));
        for (PosReturnLine l : back) {
            PosReturn r = rs.get(l.returnId);
            Tot t = items.computeIfAbsent(l.itemId, k -> new Tot(l.name));
            t.qty = t.qty.subtract(l.qty); t.returned = t.returned.add(l.amount);
            if (r.vat.signum() > 0 && !exempt.getOrDefault(l.saleLineId, false)) t.vat = t.vat.subtract(vatIn(l.amount));
            if (r.restocked) t.cost = t.cost.subtract(l.unitCost.multiply(l.qty));
        }
        Map<String, BigDecimal> by = new HashMap<>(), methods = new LinkedHashMap<>();
        for (Object[] r : payments.between(a, b)) if (store == null || store.equals(r[0])) by.merge((String) r[1], (BigDecimal) r[2], BigDecimal::add);
        PosMethod.all().forEach((k, v) -> { if (by.containsKey(k) && by.get(k).signum() != 0) methods.put(v, by.get(k)); });
        return new Report(from, to, total, days.values(), cashiers.values().stream().sorted(Comparator.comparing(Tot::getNet).reversed()).toList(),
                items.values().stream().sorted(Comparator.comparing(Tot::getNet).reversed()).toList(), methods, voids, list);
    }
    private static BigDecimal vatIn(BigDecimal v) { return v.multiply(new BigDecimal("12")).divide(new BigDecimal("112"), 2, RoundingMode.HALF_UP); }

    private Report read(String from, String to, String store) {
        LocalDate t = Optional.ofNullable(PosFmt.date(to)).orElse(LocalDate.now()), f = Optional.ofNullable(PosFmt.date(from)).orElse(t.withDayOfMonth(1));
        if (f.isAfter(t)) { LocalDate x = f; f = t; t = x; }
        return report(f, t, PosFmt.id(store));
    }

    @GetMapping("/Reports")
    @Transactional(readOnly = true)
    public String reports(@AuthenticationPrincipal User u, @RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(required = false) String store, Model model) {
        supervisorOnly(u);
        Report r = read(from, to, store);
        model.addAttribute("r", r); model.addAttribute("inc", income(r, PosFmt.id(store))); model.addAttribute("storeId", PosFmt.id(store)); model.addAttribute("stores", stores.findAllByOrderByNameAsc());
        model.addAttribute("activePage", "pos-reports");
        return "pos-reports";
    }

    @GetMapping("/Reports.csv")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> csv(@AuthenticationPrincipal User u, @RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(required = false) String store) {
        supervisorOnly(u);
        Report r = read(from, to, store);
        StringBuilder b = new StringBuilder("\uFEFFReceipt,Date,Cashier,Customer,TIN,BIR invoice no.,Status,Subtotal,Discount,Total,VATable sales,VAT,Exempt or non-VAT,On account,Returned later,Cost\r\n");
        for (PosSale s : r.sales()) {
            Object[] v = {s.number, s.soldAt.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")), s.cashierName, s.customerName, s.customerTin, s.invoiceNo, s.status, s.subtotal, s.discount, s.total, s.vatable, s.vat, s.exempt, s.onAccount, s.returned, s.cost};
            for (int i = 0; i < v.length; i++) b.append(i == 0 ? "" : ",").append(cell(v[i]));
            b.append("\r\n");
        }
        return ResponseEntity.ok().header("Content-Type", "text/csv; charset=UTF-8").header("Content-Disposition", "attachment; filename=\"store-sales-" + r.from() + "-to-" + r.to() + ".csv\"")
                .body(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    /** Text that Excel would run as a formula is kept as text. */
    private static String cell(Object v) {
        if (v == null) return "";
        String s = v.toString();
        if (!(v instanceof BigDecimal) && s.matches("(?s)^[=+\\-@\\t\\r].*")) s = "'" + s;
        return s.matches("(?s).*[\",\\r\\n].*") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    // ================================================================== settings

    @GetMapping("/Settings")
    public String settings(@AuthenticationPrincipal User u, Model model) {
        supervisorOnly(u);
        model.addAttribute("stores", stores.findAllByOrderByNameAsc());
        model.addAttribute("hasPin", approvals.hasPin(u)); model.addAttribute("approvers", approvals.approvers());
        model.addAttribute("admin", AccessService.isAdminRole(u.getRole()));
        model.addAttribute("activePage", "pos-settings");
        return "pos-settings";
    }

    @PostMapping("/Settings/pin")
    public String pin(@AuthenticationPrincipal User u, @RequestParam(required = false) String pin, @RequestParam(required = false) String again, RedirectAttributes ra) {
        supervisorOnly(u);
        return act(ra, "/POS/Settings", () -> {
            if (pin == null || !pin.equals(again)) throw new PosException("The two PINs are not the same.");
            approvals.setPin(u, pin);
            return "Your PIN is saved. Use it to approve at the till.";
        });
    }

    @PostMapping("/Settings/store")
    @Transactional
    public String saveStore(@AuthenticationPrincipal User u, @RequestParam(required = false) String id, @RequestParam(required = false) String name, @RequestParam(required = false) String code,
                            @RequestParam(required = false) String address, @RequestParam(required = false) String phone, @RequestParam(required = false) String receiptFooter, @RequestParam(required = false) String businessName,
                            @RequestParam(required = false) String tin, @RequestParam(defaultValue = "false") boolean vatRegistered, @RequestParam(required = false) String maxDiscount,
                            @RequestParam(defaultValue = "false") boolean active, RedirectAttributes ra) {
        adminOnly(u);
        Long sid = PosFmt.id(id);
        PosStore s = sid == null ? new PosStore() : stores.lock(sid).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String n = PosFmt.cut(name, 80), c = code == null ? "" : code.trim().toUpperCase(Locale.ROOT), error = null;
        BigDecimal max = PosFmt.num(maxDiscount);
        List<PosStore> all = stores.findAll();
        if (n == null) error = "Enter the store's name.";
        else if (sid == null && !c.matches("[A-Z0-9]{2,6}")) error = "The receipt code must be 2 to 6 letters or numbers, e.g. CAR.";
        else if (all.stream().anyMatch(x -> !x.id.equals(sid) && (x.name.equalsIgnoreCase(n) || sid == null && x.code.equals(c)))) error = "Another store already uses that name or code.";
        else if (max == null || max.signum() < 0 || max.compareTo(new BigDecimal("100")) > 0) error = "The discount limit must be from 0 to 100.";
        if (error != null) { ra.addFlashAttribute("error", error); return "redirect:/POS/Settings"; }
        s.name = n; if (sid == null) s.code = c; // the code stays, so receipt numbers never repeat
        s.address = PosFmt.cut(address, 300); s.phone = PosFmt.cut(phone, 60); s.receiptFooter = PosFmt.cut(receiptFooter, 300);
        s.businessName = PosFmt.cut(businessName, 160); s.tin = PosFmt.cut(tin, 40); s.vatRegistered = vatRegistered; s.maxDiscount = max.setScale(2, RoundingMode.HALF_UP); s.active = sid == null || active;
        stores.save(s);
        ra.addFlashAttribute("success", s.name + " saved.");
        return "redirect:/POS/Settings";
    }
}
