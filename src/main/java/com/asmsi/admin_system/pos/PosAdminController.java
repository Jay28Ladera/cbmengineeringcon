package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.accounting.*;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.inventory.Material;
import com.asmsi.admin_system.inventory.MaterialCategoryRepository;
import com.asmsi.admin_system.inventory.MaterialRepository;
import com.asmsi.admin_system.service.AccessService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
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
    private final PosProductRepository products;
    private final PosStockRepository stocks;
    private final PosStockMoveRepository moves;
    private final PosTransferRepository transfers;
    private final PosTransferLineRepository transferLines;
    private final PosSaleRepository sales;
    private final PosSaleLineRepository saleLines;
    private final PosReturnRepository returns;
    private final PosReturnLineRepository returnLines;
    private final PosPaymentRepository payments;
    private final MaterialRepository materials;
    private final MaterialCategoryRepository categories;
    private final BankAccountRepository banks;
    private final AccountRepository accounts;
    private final ExpenseOfficeRepository offices;
    private final PosStockService stockService;
    private final PosApprovalService approvals;
    @Value("${app.accounting.vat-registered:true}") private boolean vatRegistered;

    public PosAdminController(PosStoreRepository stores, PosProductRepository products, PosStockRepository stocks, PosStockMoveRepository moves, PosTransferRepository transfers,
                              PosTransferLineRepository transferLines, PosSaleRepository sales, PosSaleLineRepository saleLines, PosReturnRepository returns, PosReturnLineRepository returnLines,
                              PosPaymentRepository payments, MaterialRepository materials, MaterialCategoryRepository categories, BankAccountRepository banks, AccountRepository accounts,
                              ExpenseOfficeRepository offices, PosStockService stockService, PosApprovalService approvals) {
        this.stores = stores; this.products = products; this.stocks = stocks; this.moves = moves; this.transfers = transfers; this.transferLines = transferLines; this.sales = sales;
        this.saleLines = saleLines; this.returns = returns; this.returnLines = returnLines; this.payments = payments; this.materials = materials; this.categories = categories; this.banks = banks;
        this.accounts = accounts; this.offices = offices; this.stockService = stockService; this.approvals = approvals;
    }

    private void supervisorOnly(User u) { if (!approvals.supervisor(u)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only store supervisors can open this page."); }
    private void adminOnly(User u) { if (!AccessService.isAdminRole(u.getRole())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only administrators can change the stores."); }

    private String act(RedirectAttributes ra, String back, java.util.function.Supplier<String> what) {
        try { ra.addFlashAttribute("success", what.get()); }
        catch (PosException | com.asmsi.admin_system.inventory.InventoryService.StockException | IllegalStateException | IllegalArgumentException e) { ra.addFlashAttribute("error", e.getMessage()); }
        catch (DataAccessException e) { ra.addFlashAttribute("error", "Someone else saved at the same time, or that value is already used. Please try again."); }
        return "redirect:" + back;
    }

    private Map<Long, String> categoryMap() { Map<Long, String> m = new LinkedHashMap<>(); categories.findAllByOrderByNameAsc().forEach(c -> m.put(c.id, c.name)); return m; }

    // ================================================================== products and prices

    public record ProductRow(Material m, PosProduct p, BigDecimal cost, BigDecimal margin) {
        public boolean priced() { return p != null && p.price.signum() > 0; }
    }

    private BigDecimal net(BigDecimal price, boolean exempt) { return vatRegistered && !exempt ? price.multiply(new BigDecimal("100")).divide(new BigDecimal("112"), 4, RoundingMode.HALF_UP) : price; }
    private static BigDecimal costOf(Material m) { return m.avgCost.signum() > 0 ? m.avgCost : m.lastCost == null ? BigDecimal.ZERO : m.lastCost; }

    @GetMapping("/Products")
    public String products(@AuthenticationPrincipal User u, Model model) {
        supervisorOnly(u);
        Map<Long, PosProduct> pm = new HashMap<>(); products.findAll().forEach(p -> pm.put(p.materialId, p));
        Map<Long, BigDecimal> storeCost = new HashMap<>();
        for (PosStock s : stocks.findAll()) if (s.avgCost.signum() > 0) storeCost.merge(s.materialId, s.avgCost, BigDecimal::max);
        List<ProductRow> rows = new ArrayList<>(); int priced = 0, below = 0;
        for (Material m : materials.findByActiveTrueOrderByNameAsc()) {
            PosProduct p = pm.get(m.id);
            BigDecimal c = storeCost.getOrDefault(m.id, costOf(m)), margin = null;
            if (p != null && p.price.signum() > 0) {
                priced++;
                BigDecimal n = net(p.price, p.vatExempt);
                if (c.signum() > 0) { margin = n.subtract(c).multiply(new BigDecimal("100")).divide(n, 1, RoundingMode.HALF_UP); if (margin.signum() < 0) below++; }
            }
            rows.add(new ProductRow(m, p, c, margin));
        }
        model.addAttribute("rows", rows); model.addAttribute("priced", priced); model.addAttribute("below", below);
        model.addAttribute("categoryMap", categoryMap()); model.addAttribute("vatRegistered", vatRegistered);
        model.addAttribute("activePage", "pos-products");
        return "pos-products";
    }

    @PostMapping("/Products")
    public String saveProduct(@AuthenticationPrincipal User u, @RequestParam Long materialId, @RequestParam(required = false) String barcode, @RequestParam(required = false) String price,
                              @RequestParam(required = false) String contractorPrice, @RequestParam(defaultValue = "false") boolean vatExempt, @RequestParam(defaultValue = "false") boolean allowDecimal,
                              @RequestParam(defaultValue = "false") boolean active, RedirectAttributes ra) {
        supervisorOnly(u);
        return act(ra, "/POS/Products", () -> {
            Material m = materials.findById(materialId).orElseThrow(() -> new PosException("That item no longer exists."));
            BigDecimal p = PosFmt.num(price), cp = PosFmt.num(contractorPrice);
            if (p == null || p.signum() <= 0) throw new PosException("Enter the selling price of " + m.name + ".");
            if (!PosFmt.blank(contractorPrice) && (cp == null || cp.signum() < 0)) throw new PosException("Check the contractor price.");
            if (cp != null && cp.compareTo(p) > 0) throw new PosException("The contractor price is higher than the regular price.");
            String b = PosFmt.cut(barcode, 60);
            if (b != null) {
                products.findByBarcode(b).filter(x -> !x.materialId.equals(m.id)).ifPresent(x -> { throw new PosException("Barcode " + b + " is already used by " + materials.findById(x.materialId).map(y -> y.name).orElse("another item") + "."); });
                if (materials.existsByCode(b) && !b.equals(m.code)) throw new PosException("Barcode " + b + " is the code of another item.");
            }
            PosProduct x = products.findById(m.id).orElseGet(PosProduct::new);
            x.materialId = m.id; x.barcode = b; x.price = PosFmt.r2(p); x.contractorPrice = cp == null || cp.signum() == 0 ? null : PosFmt.r2(cp);
            x.vatExempt = vatExempt; x.allowDecimal = allowDecimal; x.active = active;
            products.save(x);
            return m.name + " saved at ₱" + new PosFmt().m(x.price) + ".";
        });
    }

    private static final Set<String> MEASURED = Set.of("m", "mtr", "mtrs", "meter", "meters", "metre", "metres", "ft", "feet", "foot", "kg", "kgs", "kilo", "kilos", "g", "l", "ltr", "liter", "liters", "litre", "sqm", "sq.m", "sq m", "cu.m", "cum", "yd", "yard");

    /** Prices every item that has a cost but no price yet: cost, plus the markup, plus VAT, rounded up. */
    @PostMapping("/Products/markup")
    @Transactional
    public String markup(@AuthenticationPrincipal User u, @RequestParam(required = false) String markup, @RequestParam(required = false) String categoryId, @RequestParam(required = false) String roundTo, RedirectAttributes ra) {
        supervisorOnly(u);
        BigDecimal pct = PosFmt.num(markup), step = PosFmt.num(roundTo);
        if (pct == null || pct.signum() < 0 || pct.compareTo(new BigDecimal("1000")) > 0) { ra.addFlashAttribute("error", "Enter the markup in percent, e.g. 25."); return "redirect:/POS/Products"; }
        if (step == null || step.signum() <= 0) step = new BigDecimal("0.25");
        Long cat = PosFmt.id(categoryId);
        Map<Long, PosProduct> pm = new HashMap<>(); products.findAll().forEach(p -> pm.put(p.materialId, p));
        int n = 0, noCost = 0;
        for (Material m : materials.findByActiveTrueOrderByNameAsc()) {
            PosProduct p = pm.get(m.id);
            if (p != null && p.price.signum() > 0 || cat != null && !cat.equals(m.categoryId)) continue;
            BigDecimal c = costOf(m);
            if (c.signum() <= 0) { noCost++; continue; }
            if (p == null) { p = new PosProduct(); p.materialId = m.id; p.allowDecimal = MEASURED.contains(m.unit.trim().toLowerCase()); }
            BigDecimal v = c.multiply(BigDecimal.ONE.add(pct.movePointLeft(2)));
            if (vatRegistered && !p.vatExempt) v = v.multiply(new BigDecimal("1.12"));
            p.price = v.divide(step, 0, RoundingMode.UP).multiply(step).setScale(2, RoundingMode.HALF_UP);
            products.save(p); n++;
        }
        ra.addFlashAttribute("success", n + " item(s) priced." + (noCost > 0 ? " " + noCost + " skipped because they have no cost yet." : ""));
        return "redirect:/POS/Products";
    }

    // ================================================================== store stock

    public record StockRow(Material m, PosStock s) {}
    public record TransferRow(PosTransfer t, String from, String to, List<String> items) {}

    private PosStore pick(Long id) {
        List<PosStore> all = stores.findByActiveTrueOrderByNameAsc();
        return all.stream().filter(s -> s.id.equals(id)).findFirst().orElse(all.isEmpty() ? null : all.get(0));
    }

    @GetMapping("/Stock")
    public String stock(@AuthenticationPrincipal User u, @RequestParam(required = false) Long store, Model model) {
        supervisorOnly(u);
        PosStore st = pick(store);
        Map<Long, Material> mm = new LinkedHashMap<>(); materials.findAllByOrderByNameAsc().forEach(m -> mm.put(m.id, m));
        Map<Long, PosStock> sm = new HashMap<>(); if (st != null) stocks.findByStoreId(st.id).forEach(s -> sm.put(s.materialId, s));
        List<StockRow> rows = new ArrayList<>(); BigDecimal value = BigDecimal.ZERO; int low = 0;
        for (Material m : mm.values()) { PosStock s = sm.get(m.id); if (s == null) continue; rows.add(new StockRow(m, s)); value = value.add(s.getValue()); if (s.isLow()) low++; }
        Map<Long, String> names = new HashMap<>(); stores.findAll().forEach(s -> names.put(s.id, s.name));
        List<PosTransfer> ts = transfers.findTop100ByOrderByIdDesc();
        Map<Long, List<String>> items = new HashMap<>();
        if (!ts.isEmpty()) for (PosTransferLine l : transferLines.findByTransferIdInOrderByIdAsc(ts.stream().map(t -> t.id).toList())) {
            Material m = mm.get(l.materialId);
            items.computeIfAbsent(l.transferId, k -> new ArrayList<>()).add(PosStockService.plain(l.qty) + " " + (m == null ? "" : m.unit + " " + m.name));
        }
        model.addAttribute("transfers", ts.stream().map(t -> new TransferRow(t, t.fromStoreId == null ? "Warehouse" : names.get(t.fromStoreId), t.toStoreId == null ? "Warehouse" : names.get(t.toStoreId), items.getOrDefault(t.id, List.of()))).toList());
        model.addAttribute("store", st); model.addAttribute("stores", stores.findByActiveTrueOrderByNameAsc());
        model.addAttribute("rows", rows); model.addAttribute("value", value); model.addAttribute("low", low);
        model.addAttribute("materials", mm.values().stream().filter(m -> m.active).toList()); model.addAttribute("today", LocalDate.now());
        model.addAttribute("activePage", "pos-stock");
        return "pos-stock";
    }

    @GetMapping("/Stock/{storeId}/{materialId}")
    public String stockCard(@AuthenticationPrincipal User u, @PathVariable Long storeId, @PathVariable Long materialId, Model model) {
        supervisorOnly(u);
        model.addAttribute("store", stores.findById(storeId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("m", materials.findById(materialId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("stock", stocks.findByStoreIdAndMaterialId(storeId, materialId).orElseGet(PosStock::new));
        model.addAttribute("moves", moves.findTop300ByStoreIdAndMaterialIdOrderByIdDesc(storeId, materialId));
        model.addAttribute("activePage", "pos-stock");
        return "pos-stock-card";
    }

    /** from and to: a store id, or W for the warehouse. */
    @PostMapping("/Stock/transfer")
    public String transfer(@AuthenticationPrincipal User u, @RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(required = false) String movedOn,
                           @RequestParam(required = false) String note, @RequestParam(name = "line_material", required = false) List<String> item, @RequestParam(name = "line_qty", required = false) List<String> qty, RedirectAttributes ra) {
        supervisorOnly(u);
        Long f = PosFmt.id(from), t = PosFmt.id(to);
        return act(ra, "/POS/Stock" + (t != null ? "?store=" + t : f != null ? "?store=" + f : ""), () -> {
            if (f == null && !"W".equals(from) || t == null && !"W".equals(to)) throw new PosException("Choose where the stock comes from and where it goes.");
            List<PosStockService.Item> in = new ArrayList<>();
            for (int i = 0; item != null && i < item.size(); i++) {
                BigDecimal q = PosFmt.num(PosFmt.at(qty, i)); Long m = PosFmt.id(item.get(i));
                if (m != null && (q == null || q.signum() <= 0)) throw new PosException("Enter a quantity for every item.");
                in.add(new PosStockService.Item(m, q));
            }
            PosTransfer x = stockService.transfer(f, t, in, PosFmt.date(movedOn), note, PosApprovalService.nameOf(u));
            return x.number + " saved.";
        });
    }

    @PostMapping("/Stock/adjust")
    public String adjust(@AuthenticationPrincipal User u, @RequestParam Long storeId, @RequestParam(required = false) String materialId, @RequestParam(required = false) String reason, @RequestParam(required = false) String qty,
                         @RequestParam(required = false) String unitCost, @RequestParam(required = false) String note, RedirectAttributes ra) {
        supervisorOnly(u);
        return act(ra, "/POS/Stock?store=" + storeId, () -> {
            Long m = PosFmt.id(materialId);
            if (m == null) throw new PosException("Choose the item.");
            BigDecimal d = stockService.adjust(storeId, m, reason, PosFmt.num(qty), PosFmt.num(unitCost), note, PosApprovalService.nameOf(u));
            return d.signum() == 0 ? "The count matches. Nothing changed." : "Stock changed by " + (d.signum() > 0 ? "+" : "") + PosStockService.plain(d) + ".";
        });
    }

    @PostMapping("/Stock/reorder")
    public String reorder(@AuthenticationPrincipal User u, @RequestParam Long storeId, @RequestParam Long materialId, @RequestParam(required = false) String level, RedirectAttributes ra) {
        supervisorOnly(u);
        return act(ra, "/POS/Stock/" + storeId + "/" + materialId, () -> { stockService.setReorder(storeId, materialId, PosFmt.num(level)); return "Reorder level saved."; });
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
            Tot t = items.computeIfAbsent(l.materialId, k -> new Tot(l.code + " · " + l.name));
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
            Tot t = items.computeIfAbsent(l.materialId, k -> new Tot(l.name));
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
        model.addAttribute("r", read(from, to, store)); model.addAttribute("storeId", PosFmt.id(store)); model.addAttribute("stores", stores.findAllByOrderByNameAsc());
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
        model.addAttribute("banks", banks.findByActiveTrueOrderByKindAscNameAsc().stream().filter(b -> !b.isPetty()).toList());
        model.addAttribute("cashId", accounts.findByCode(Acct.CASH_ON_HAND).flatMap(a -> banks.findFirstByAccountId(a.id)).map(b -> b.id).orElse(null));
        model.addAttribute("offices", offices.findAll().stream().filter(o -> o.active).toList());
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
                            @RequestParam(required = false) String address, @RequestParam(required = false) String phone, @RequestParam(required = false) String receiptFooter, @RequestParam(required = false) String officeId,
                            @RequestParam(required = false) String cashBankId, @RequestParam(required = false) String otherBankId, @RequestParam(required = false) String maxDiscount,
                            @RequestParam(defaultValue = "false") boolean active, RedirectAttributes ra) {
        adminOnly(u);
        Long sid = PosFmt.id(id);
        PosStore s = sid == null ? new PosStore() : stores.lock(sid).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String n = PosFmt.cut(name, 80), c = code == null ? "" : code.trim().toUpperCase(Locale.ROOT), error = null;
        BigDecimal max = PosFmt.num(maxDiscount);
        Long cash = PosFmt.id(cashBankId), other = PosFmt.id(otherBankId);
        List<PosStore> all = stores.findAll();
        if (n == null) error = "Enter the store's name.";
        else if (sid == null && !c.matches("[A-Z0-9]{2,6}")) error = "The receipt code must be 2 to 6 letters or numbers, e.g. CAR.";
        else if (all.stream().anyMatch(x -> !x.id.equals(sid) && (x.name.equalsIgnoreCase(n) || sid == null && x.code.equals(c)))) error = "Another store already uses that name or code.";
        else if (max == null || max.signum() < 0 || max.compareTo(new BigDecimal("100")) > 0) error = "The discount limit must be from 0 to 100.";
        else if (cash == null || banks.findById(cash).filter(b -> b.active && !b.isPetty()).isEmpty()) error = "Choose where the cash goes.";
        else if (other != null && banks.findById(other).filter(b -> b.active && !b.isPetty()).isEmpty()) error = "Choose where e-wallet and card payments go.";
        if (error != null) { ra.addFlashAttribute("error", error); return "redirect:/POS/Settings"; }
        s.name = n; if (sid == null) s.code = c; // the code stays, so receipt numbers never repeat
        s.address = PosFmt.cut(address, 300); s.phone = PosFmt.cut(phone, 60); s.receiptFooter = PosFmt.cut(receiptFooter, 300);
        s.officeId = PosFmt.id(officeId); s.cashBankId = cash; s.otherBankId = other == null ? collectionsAccount() : other; s.maxDiscount = max.setScale(2, RoundingMode.HALF_UP); s.active = sid == null || active;
        stores.save(s);
        ra.addFlashAttribute("success", s.name + " saved.");
        return "redirect:/POS/Settings";
    }

    /** Money account for GCash, card and other payments until they are moved to the bank; made the first time it is needed. */
    private Long collectionsAccount() {
        Account a = accounts.findByCode(Acct.STORE_OTHER_PAYMENTS).orElseThrow();
        return banks.findFirstByAccountId(a.id).map(b -> b.id).orElseGet(() -> {
            BankAccount b = new BankAccount(); b.name = a.name; b.kind = "CASH"; b.accountId = a.id;
            return banks.save(b).id;
        });
    }
}
