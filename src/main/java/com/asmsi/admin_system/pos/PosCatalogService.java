package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.admin.ImportService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The stores' own list of items: adding, pricing and bringing them in from a file. */
@Service
public class PosCatalogService {
    public record Form(Long id, String code, String name, String unit, String category, String barcode, BigDecimal price, BigDecimal contractorPrice, boolean vatExempt, boolean allowDecimal, boolean active) {}

    private static final Set<String> MEASURED = Set.of("m", "mtr", "mtrs", "meter", "meters", "metre", "metres", "ft", "feet", "foot", "kg", "kgs", "kilo", "kilos", "g", "l", "ltr", "liter", "liters", "litre", "sqm", "sq.m", "sq m", "cu.m", "cum", "yd", "yard");
    static final BigDecimal VAT_FACTOR = new BigDecimal("1.12");

    private final PosItemRepository items;
    private final PosStoreRepository stores;
    private final PosStockRepository stocks;
    private final PosStockMoveRepository moves;
    private final PosStockService stock;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.sync.SyncSite site;

    public PosCatalogService(PosItemRepository items, PosStoreRepository stores, PosStockRepository stocks, PosStockMoveRepository moves, PosStockService stock) {
        this.items = items; this.stores = stores; this.stocks = stocks; this.moves = moves; this.stock = stock;
    }

    /** Prices carry VAT when any open store is VAT-registered. */
    public boolean vat() { List<PosStore> all = stores.findByActiveTrueOrderByNameAsc(); return all.isEmpty() || all.stream().anyMatch(PosStore::isVat); }

    /** Highest average cost in the stores, or the latest cost when none has stock. */
    public Map<Long, BigDecimal> costs(Collection<PosItem> of) {
        Map<Long, BigDecimal> m = new HashMap<>();
        for (PosStock s : stocks.findAll()) if (s.avgCost.signum() > 0 && s.onHand.signum() > 0) m.merge(s.itemId, s.avgCost, BigDecimal::max);
        for (PosItem i : of) m.putIfAbsent(i.id, i.lastCost);
        return m;
    }

    @Transactional
    public PosItem save(Form f) {
        PosItem x = f.id() == null ? new PosItem() : items.findById(f.id()).orElseThrow(() -> new PosException("That item no longer exists."));
        if (PosFmt.blank(f.name())) throw new PosException("Enter the item's name.");
        String name = PosFmt.cut(f.name(), 200), unit = PosFmt.cut(f.unit(), 20);
        BigDecimal p = f.price(), cp = f.contractorPrice();
        if (p != null && p.signum() < 0 || cp != null && cp.signum() < 0) throw new PosException(name + ": a price can't be negative.");
        if (cp != null && cp.compareTo(p == null ? BigDecimal.ZERO : p) > 0) throw new PosException(name + ": the contractor price is higher than the regular price.");
        String code = PosFmt.blank(f.code()) ? x.code : f.code().trim(), bar = PosFmt.blank(f.barcode()) ? null : f.barcode().trim();
        if (code == null) for (long n = items.lastId() + 1; ; n++) { code = site.prefix("ITM-") + String.format("%05d", n); if (items.findByCodeIgnoreCase(code).isEmpty()) break; }
        if (code.length() > 40) throw new PosException(name + ": the code is too long.");
        if (bar != null && bar.length() > 60) throw new PosException(name + ": the barcode is too long.");
        // A code and a barcode must never point to two items, because the till accepts both.
        free(x.id, code, "Code"); if (bar != null) free(x.id, bar, "Barcode");
        x.code = code; x.barcode = bar; x.name = name; x.unit = unit == null ? "pc" : unit; x.category = PosFmt.cut(f.category(), 80);
        x.price = PosFmt.r2(p); x.contractorPrice = cp == null || cp.signum() == 0 ? null : PosFmt.r2(cp);
        x.vatExempt = f.vatExempt(); x.allowDecimal = f.allowDecimal(); x.active = f.active();
        return items.saveAndFlush(x);
    }
    private void free(Long id, String v, String what) {
        for (var o : List.of(items.findByCodeIgnoreCase(v), items.findByBarcodeIgnoreCase(v)))
            if (o.isPresent() && !o.get().id.equals(id)) throw new PosException(what + " " + v + " is already used by " + o.get().name + ".");
    }

    /** Prices every item that has a cost but no price yet: cost, plus the markup, plus VAT, rounded up. Returns {priced, without a cost}. */
    @Transactional
    public int[] markup(BigDecimal pct, String category, BigDecimal step) {
        if (pct == null || pct.signum() < 0 || pct.compareTo(new BigDecimal("1000")) > 0) throw new PosException("Enter the markup in percent, e.g. 25.");
        if (step == null || step.signum() <= 0) step = new BigDecimal("0.25");
        List<PosItem> all = items.findByActiveTrueOrderByNameAsc(); Map<Long, BigDecimal> cost = costs(all); boolean vat = vat();
        int n = 0, none = 0;
        for (PosItem p : all) {
            if (p.isPriced() || !PosFmt.blank(category) && !category.equalsIgnoreCase(p.category)) continue;
            BigDecimal c = cost.get(p.id);
            if (c.signum() <= 0) { none++; continue; }
            BigDecimal v = c.multiply(BigDecimal.ONE.add(pct.movePointLeft(2)));
            if (vat && !p.vatExempt) v = v.multiply(VAT_FACTOR);
            p.price = v.divide(step, 0, RoundingMode.UP).multiply(step).setScale(2, RoundingMode.HALF_UP);
            items.save(p); n++;
        }
        return new int[]{n, none};
    }

    // ------------------------------------------------------------------ from a file

    public static final String TEMPLATE = "Code,Name,Unit,Category,Barcode,Price,Contractor price,Cost,Quantity,VAT exempt,Sold in parts\r\n"
            + "PVC-050,PVC Pipe 1/2 x 3m,pc,Plumbing,4801234567890,112.00,105.00,75.00,40,No,No\r\n"
            + "THHN-20,THHN Wire 2.0mm,m,Electrical,,15.75,,9.50,300,No,Yes\r\n";

    private static String norm(String h) { return h == null ? "" : h.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", ""); }
    private static final Map<String, String> HEADERS = Map.ofEntries(Map.entry("itemcode", "code"), Map.entry("sku", "code"), Map.entry("item", "name"), Map.entry("itemname", "name"), Map.entry("description", "name"),
            Map.entry("uom", "unit"), Map.entry("sellingprice", "price"), Map.entry("srp", "price"), Map.entry("unitcost", "cost"), Map.entry("qty", "quantity"), Map.entry("stock", "quantity"));

    public record Result(int added, int updated, int stocked) {}

    /**
     * Adds and updates items from a CSV or Excel file. All or nothing: one wrong row and nothing is saved.
     * Cost and Quantity enter the opening stock of the chosen store, only for items that never had stock there.
     */
    @Transactional
    public Result load(String file, java.io.InputStream in, Long storeId, String by) throws java.io.IOException {
        List<List<String>> raw = file != null && file.toLowerCase(Locale.ROOT).matches(".*\\.xlsx?$") ? ImportService.readExcel(in) : ImportService.readCsv(in);
        if (raw.isEmpty()) throw new PosException("The file is empty.");
        if (raw.size() > 5001) throw new PosException("A file can have up to 5,000 items. Split it.");
        Map<String, Integer> at = new HashMap<>();
        for (int i = 0; i < raw.get(0).size(); i++) { String h = norm(raw.get(0).get(i)); at.putIfAbsent(HEADERS.getOrDefault(h, h), i); }
        if (!at.containsKey("name")) throw new PosException("The first row must have the column names. Download the template to see them.");
        List<String> errors = new ArrayList<>(); Set<Long> seen = new HashSet<>(); int added = 0, updated = 0, stocked = 0, wrong = 0;
        for (int r = 1; r < raw.size(); r++) {
            List<String> row = raw.get(r);
            if (row.stream().allMatch(PosFmt::blank)) continue;
            java.util.function.Function<String, String> get = k -> { Integer c = at.get(k); return c == null || c >= row.size() || PosFmt.blank(row.get(c)) ? null : row.get(c).trim(); };
            try {
                String code = get.apply("code"), name = get.apply("name"), unit = get.apply("unit"), cat = get.apply("category"), bar = get.apply("barcode"), ve = get.apply("vatexempt"), dec = get.apply("soldinparts");
                // A row without a code updates the item with the same barcode and name, so loading a file twice doesn't add items twice.
                PosItem old = code != null ? items.findByCodeIgnoreCase(code).orElse(null) : bar == null ? null : items.findByBarcodeIgnoreCase(bar).filter(i -> i.name.equalsIgnoreCase(name)).orElse(null);
                BigDecimal price = amount(get, "price"), cp = amount(get, "contractorprice"), cost = amount(get, "cost"), qty = amount(get, "quantity");
                boolean known = old != null;
                boolean parts = dec != null ? yes(dec) : known ? old.allowDecimal : unit != null && MEASURED.contains(unit.toLowerCase(Locale.ROOT));
                PosItem x = save(new Form(known ? old.id : null, code, name == null && known ? old.name : name, unit == null && known ? old.unit : unit, cat == null && known ? old.category : cat,
                        bar == null && known ? old.barcode : bar, price == null && known ? old.price : price, cp == null && known ? old.contractorPrice : cp,
                        ve != null ? yes(ve) : known && old.vatExempt, parts, !known || old.active));
                if (!seen.add(x.id)) throw new PosException(x.name + " is in the file twice.");
                if (known) updated++; else added++;
                if (qty != null && qty.signum() > 0) {
                    if (storeId == null) throw new PosException("Choose the store for the quantities.");
                    if (!moves.existsByStoreIdAndItemId(storeId, x.id)) { stock.adjust(storeId, x.id, "OPENING", qty, cost, "From a file", by); stocked++; }
                } else if (cost != null && cost.signum() > 0) items.setLastCost(x.id, cost.setScale(4, RoundingMode.HALF_UP));
            } catch (PosException e) { wrong++; if (errors.size() < 5) errors.add("Row " + (r + 1) + ": " + e.getMessage()); }
        }
        if (wrong > 0) throw new PosException("Nothing was saved. " + String.join(" ", errors) + (wrong > errors.size() ? " And " + (wrong - errors.size()) + " more." : ""));
        if (added + updated == 0) throw new PosException("No items found in the file.");
        return new Result(added, updated, stocked);
    }
    private static boolean yes(String v) { return v.toLowerCase(Locale.ROOT).matches("y|yes|true|1|x|oo"); }
    private static BigDecimal amount(java.util.function.Function<String, String> get, String k) {
        String v = get.apply(k); if (v == null) return null;
        BigDecimal n = PosFmt.num(v);
        if (n == null || n.signum() < 0) throw new PosException("\"" + v + "\" is not a valid " + (k.equals("contractorprice") ? "contractor price" : k) + ".");
        return n;
    }
}
