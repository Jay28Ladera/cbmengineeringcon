package com.asmsi.admin_system.inventory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * Every change to stock goes through here, so on-hand quantities, average costs, stock cards,
 * purchase-order deliveries and job-order material costs always agree.
 *
 * <p>Costing is by batch: each delivery is a batch with its own cost at one location. Issues and write-offs take the
 * oldest batch first (or the chosen one) at that batch's cost. A material's average cost is what is left, averaged.
 * Stock can't go below zero.
 */
@Service
public class InventoryService {

    public static class StockException extends RuntimeException {
        public StockException(String message) { super(message); }
    }

    /** @param isNew the PO item is not in the material list yet: it is added with the next MAT number */
    public record ReceiptLineInput(Long poLineId, Long materialId, BigDecimal qty, BigDecimal unitCost, String brand, boolean isNew) {
        public ReceiptLineInput(Long poLineId, Long materialId, BigDecimal qty, BigDecimal unitCost, String brand) { this(poLineId, materialId, qty, unitCost, brand, false); }
        public ReceiptLineInput(Long poLineId, Long materialId, BigDecimal qty, BigDecimal unitCost) { this(poLineId, materialId, qty, unitCost, null); }
    }
    public record IssueLineInput(Long materialId, BigDecimal qty, Long batchId) {
        public IssueLineInput(Long materialId, BigDecimal qty) { this(materialId, qty, null); }
    }
    /** Where stock goes or comes from: the location, a chosen batch, the brand of a new batch, or the movement being undone. */
    public record Place(Long officeId, Long batchId, String brand, Long supplierId, Long undoMovementId) {
        public static final Place ANY = new Place(null, null, null, null, null);
        public static Place at(Long officeId) { return new Place(officeId, null, null, null, null); }
        public static Place undo(Long movementId) { return new Place(null, null, null, null, movementId); }
    }

    @org.springframework.beans.factory.annotation.Autowired private StockBatchRepository batches;
    @org.springframework.beans.factory.annotation.Autowired private StockBatchTakeRepository takes;
    @org.springframework.beans.factory.annotation.Autowired private StockTransferRepository transfers;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.ExpenseOfficeRepository offices;

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.sync.SyncSite site;

    private final MaterialRepository materials;
    private final StockMovementRepository movements;
    private final StockReceiptRepository receipts;
    private final StockReceiptLineRepository receiptLines;
    private final StockIssueRepository issues;
    private final StockIssueLineRepository issueLines;
    private final StockAdjustmentRepository adjustments;
    private final PurchaseOrderRepository orders;
    private final PurchaseOrderLineRepository orderLines;
    private final MarketPriceRepository prices;
    private final JdbcTemplate jdbc;

    public InventoryService(MaterialRepository materials, StockMovementRepository movements, StockReceiptRepository receipts,
                            StockReceiptLineRepository receiptLines, StockIssueRepository issues, StockIssueLineRepository issueLines,
                            StockAdjustmentRepository adjustments, PurchaseOrderRepository orders, PurchaseOrderLineRepository orderLines,
                            MarketPriceRepository prices, JdbcTemplate jdbc) {
        this.materials = materials; this.movements = movements; this.receipts = receipts; this.receiptLines = receiptLines;
        this.issues = issues; this.issueLines = issueLines; this.adjustments = adjustments; this.orders = orders;
        this.orderLines = orderLines; this.prices = prices; this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- numbering

    /** Next document number for the year, e.g. PO-2026-0007 (LPO-2026-0007 on the office server). */
    public String nextNumber(String table, String series) {
        String prefix = site.prefix(series);
        int yr = LocalDate.now().getYear();
        String like = prefix + "-" + yr + "-";
        // Last number issued and the starting number set in Admin › Settings, in one round trip.
        Object[] row = jdbc.query("select (select number from " + table + " where number like ? order by number desc limit 1),"
                + " (select next_no from sys_number_seed where prefix = ? and yr = ?)",
                rs -> rs.next() ? new Object[]{rs.getString(1), rs.getObject(2)} : new Object[2], like + "%", prefix, yr);
        long n = 1;
        if (row[0] != null) {
            try { n = Long.parseLong(((String) row[0]).substring(like.length())) + 1; } catch (NumberFormatException ignore) { }
        }
        if (row[1] != null) n = Math.max(n, ((Number) row[1]).longValue());
        return like + String.format("%04d", n);
    }

    public String nextMaterialCode() {
        String prefix = site.prefix("MAT-");
        List<String> last = jdbc.queryForList("select code from inv_material where code ~ ? order by length(code) desc, code desc limit 1", String.class, "^" + prefix + "[0-9]+$");
        int n = last.isEmpty() ? 1 : Integer.parseInt(last.get(0).substring(prefix.length())) + 1;
        return prefix + String.format("%04d", n);
    }

    // ---------------------------------------------------------------- core movement

    /**
     * Moves stock in (qty &gt; 0, a new batch at {@code unitCost}) or out (qty &lt; 0, at the cost of the batches it leaves).
     * Locks the material row so two people issuing at once can't take the same stock.
     */
    @Transactional
    public StockMovement move(Long materialId, BigDecimal qty, BigDecimal unitCost, String kind, LocalDate on,
                              String refNo, Long jobOrderId, String note, String by) {
        return move(materialId, qty, unitCost, kind, on, refNo, jobOrderId, note, by, Place.ANY);
    }

    private record Part(StockBatch batch, BigDecimal qty) {}

    @Transactional
    public StockMovement move(Long materialId, BigDecimal qty, BigDecimal unitCost, String kind, LocalDate on,
                              String refNo, Long jobOrderId, String note, String by, Place at) {
        Material m = materials.lockById(materialId).orElseThrow(() -> new StockException("That material no longer exists."));
        if (qty == null || qty.signum() == 0) throw new StockException("Quantity can't be zero.");
        openMissing(m);
        LocalDate day = on == null ? LocalDate.now() : on;
        List<Part> parts;
        if (at.undoMovementId() != null) {
            parts = undo(m, at.undoMovementId());
            BigDecimal sum = BigDecimal.ZERO;
            for (Part p : parts) sum = sum.add(p.qty());
            if (sum.compareTo(qty) != 0) throw new StockException(m.name + ": the batches of this entry don't add up. Use a stock adjustment instead.");
        } else if (qty.signum() > 0) {
            StockBatch b;
            if (at.batchId() != null) {
                b = batches.findById(at.batchId()).filter(x -> x.materialId.equals(m.id)).orElseThrow(() -> new StockException("That batch no longer exists."));
                b.qtyIn = b.qtyIn.add(qty); b.qtyLeft = b.qtyLeft.add(qty);
                batches.save(b);
            } else b = newBatch(m, qty, unitCost == null || unitCost.signum() < 0 ? m.avgCost : unitCost, day, refNo, at);
            parts = List.of(new Part(b, qty));
        } else parts = take(m, qty.negate(), at.officeId(), at.batchId());

        BigDecimal amount = BigDecimal.ZERO;
        for (Part p : parts) amount = amount.add(p.qty().abs().multiply(p.batch().unitCost));
        BigDecimal cost = amount.divide(qty.abs(), 4, RoundingMode.HALF_UP);
        if ("RECEIPT".equals(kind)) m.lastCost = cost.setScale(2, RoundingMode.HALF_UP);
        m.onHand = m.onHand.add(qty);
        average(m);
        return record(m, qty, cost, kind, day, refNo, jobOrderId, note, by, parts);
    }

    private StockMovement record(Material m, BigDecimal qty, BigDecimal cost, String kind, LocalDate day, String refNo, Long jobOrderId, String note, String by, List<Part> parts) {
        StockMovement s = new StockMovement();
        s.materialId = m.id; s.movedOn = day; s.kind = kind; s.qty = qty; s.unitCost = cost;
        s.balanceAfter = m.onHand; s.refNo = refNo; s.jobOrderId = jobOrderId; s.note = note; s.createdBy = by;
        s.officeId = parts.stream().map(p -> p.batch().officeId).distinct().count() == 1 ? parts.get(0).batch().officeId : null;
        s.batches = label(parts);
        movements.save(s);
        for (Part p : parts) takes.save(new StockBatchTake(s.id, p.batch().id, p.qty()));
        return s;
    }

    private static String label(List<Part> parts) {
        StringBuilder b = new StringBuilder();
        for (Part p : parts) b.append(b.isEmpty() ? "" : ", ").append(p.batch().getLabel()).append(parts.size() == 1 ? "" : " × " + plain(p.qty().abs()));
        return b.length() <= 300 ? b.toString() : b.substring(0, 299) + "…";
    }

    /** Takes stock out of the chosen batch, or the oldest first at that location (or anywhere). */
    private List<Part> take(Material m, BigDecimal out, Long officeId, Long batchId) {
        List<StockBatch> from = batches.open(m.id).stream().filter(b -> batchId != null ? b.id.equals(batchId) : officeId == null || officeId.equals(b.officeId)).toList();
        BigDecimal have = BigDecimal.ZERO;
        for (StockBatch b : from) have = have.add(b.qtyLeft);
        if (have.compareTo(out) < 0) {
            String where = batchId != null ? (from.isEmpty() ? " in that batch" : " in batch " + from.get(0).number) : officeId != null ? " at " + placeName(officeId) : " on hand";
            throw new StockException(m.name + ": only " + plain(have) + " " + m.unit + where + ", can't take out " + plain(out) + ".");
        }
        List<Part> parts = new ArrayList<>();
        BigDecimal need = out;
        for (StockBatch b : from) {
            if (need.signum() <= 0) break;
            BigDecimal q = need.min(b.qtyLeft);
            b.qtyLeft = b.qtyLeft.subtract(q);
            batches.save(b);
            parts.add(new Part(b, q.negate()));
            need = need.subtract(q);
        }
        return parts;
    }

    /** The opposite of an earlier movement, on the same batches. */
    private List<Part> undo(Material m, Long movementId) {
        List<Part> parts = new ArrayList<>();
        for (StockBatchTake t : takes.findByMovementId(movementId)) {
            StockBatch b = batches.findById(t.batchId).orElseThrow(() -> new StockException("The batch of this entry no longer exists."));
            BigDecimal back = t.qty.negate();
            if (b.qtyLeft.add(back).signum() < 0) throw new StockException(m.name + ": batch " + b.number + " has only " + plain(b.qtyLeft) + " " + m.unit + " left.");
            b.qtyLeft = b.qtyLeft.add(back);
            if (t.qty.signum() > 0) b.qtyIn = b.qtyIn.subtract(t.qty); // a voided delivery never came in
            batches.save(b);
            parts.add(new Part(b, back));
        }
        return parts;
    }

    private StockBatch newBatch(Material m, BigDecimal qty, BigDecimal cost, LocalDate on, String refNo, Place at) {
        StockBatch b = new StockBatch();
        b.materialId = m.id; b.number = "B" + (batches.numbers(m.id) + 1); b.brand = at.brand() == null || at.brand().isBlank() ? null : Forms.cut(at.brand(), 80);
        b.officeId = at.officeId() == null ? mainPlace() : at.officeId(); b.supplierId = at.supplierId(); b.receivedOn = on; b.refNo = refNo;
        b.unitCost = cost == null ? BigDecimal.ZERO : cost; b.qtyIn = qty; b.qtyLeft = qty;
        return batches.save(b);
    }

    private void average(Material m) {
        BigDecimal q = BigDecimal.ZERO, v = BigDecimal.ZERO;
        for (StockBatch b : batches.open(m.id)) { q = q.add(b.qtyLeft); v = v.add(b.qtyLeft.multiply(b.unitCost)); }
        if (q.signum() > 0) m.avgCost = v.divide(q, 4, RoundingMode.HALF_UP); // at zero, the last average stays as the reference cost
        materials.save(m);
    }

    /**
     * Makes the batches add up to the stock on hand. Stock counted before batches were kept (or received by an older version
     * of the portal) becomes an opening batch at its average cost; stock an older version issued comes off the oldest batches.
     */
    private boolean openMissing(Material m) {
        BigDecimal in = BigDecimal.ZERO;
        for (StockBatch b : batches.open(m.id)) in = in.add(b.qtyLeft);
        BigDecimal missing = m.onHand.subtract(in);
        if (missing.signum() == 0) return false;
        if (missing.signum() < 0) {
            BigDecimal extra = missing.negate();
            for (StockBatch b : batches.open(m.id)) {
                BigDecimal q = extra.min(b.qtyLeft);
                b.qtyLeft = b.qtyLeft.subtract(q); batches.save(b);
                extra = extra.subtract(q);
                if (extra.signum() == 0) break;
            }
            return true;
        }
        newBatch(m, missing, m.avgCost, m.createdAt == null ? LocalDate.now() : m.createdAt.toLocalDate(), "OPENING", Place.ANY);
        return true;
    }

    /** At every start: the batches of every material are made to match its stock on hand, so the location lists are complete. */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @Transactional
    public void openMissingBatches() {
        if (site.isOffice()) return; // the website does it; doing it on both would double the batches
        Map<Long, BigDecimal> in = new HashMap<>();
        for (Object[] r : batches.onHandByPlace()) in.merge((Long) r[0], (BigDecimal) r[2], BigDecimal::add);
        for (Material m : materials.findAll())
            if (m.onHand.signum() >= 0 && m.onHand.compareTo(in.getOrDefault(m.id, BigDecimal.ZERO)) != 0) materials.lockById(m.id).ifPresent(this::openMissing);
    }

    // ---------------------------------------------------------------- locations

    /** The first location on the list (Head Office): used when none is chosen. */
    public Long mainPlace() { return offices.findByActiveTrueOrderBySortOrderAscIdAsc().stream().findFirst().map(o -> o.id).orElse(null); }

    public String placeName(Long officeId) { return officeId == null ? "—" : offices.findById(officeId).map(o -> o.name).orElse("—"); }

    @Transactional
    public StockTransfer transfer(StockTransfer t, List<IssueLineInput> lines, String by) {
        List<IssueLineInput> use = lines.stream().filter(l -> l.materialId() != null && l.qty() != null && l.qty().signum() > 0).toList();
        if (t.fromOffice == null || t.toOffice == null || t.fromOffice.equals(t.toOffice)) throw new StockException("Choose two different locations.");
        if (use.isEmpty()) throw new StockException("Enter at least one material and quantity.");
        t.number = nextNumber("inv_stock_transfer", "TR");
        t.createdBy = by;
        transfers.save(t);
        String note = placeName(t.fromOffice) + " to " + placeName(t.toOffice);
        for (IssueLineInput l : use) {
            Material m = materials.lockById(l.materialId()).orElseThrow(() -> new StockException("That material no longer exists."));
            openMissing(m);
            if (l.batchId() != null && batches.findById(l.batchId()).filter(b -> t.fromOffice.equals(b.officeId)).isEmpty())
                throw new StockException(m.name + ": that batch is not at " + placeName(t.fromOffice) + ".");
            List<Part> out = take(m, l.qty(), t.fromOffice, l.batchId()), in = new ArrayList<>();
            BigDecimal amount = BigDecimal.ZERO;
            for (Part p : out) {
                StockBatch s = p.batch(), d = null;
                BigDecimal q = p.qty().negate();
                for (StockBatch x : batches.open(m.id))
                    if (x.number.equals(s.number) && t.toOffice.equals(x.officeId) && x.unitCost.compareTo(s.unitCost) == 0) d = x;
                if (d == null) {
                    d = new StockBatch();
                    d.materialId = m.id; d.number = s.number; d.brand = s.brand; d.officeId = t.toOffice; d.supplierId = s.supplierId;
                    d.receivedOn = s.receivedOn; d.refNo = t.number; d.unitCost = s.unitCost;
                }
                d.qtyIn = d.qtyIn.add(q); d.qtyLeft = d.qtyLeft.add(q);
                batches.saveAndFlush(d);
                in.add(new Part(d, q));
                amount = amount.add(q.multiply(s.unitCost));
            }
            BigDecimal cost = amount.divide(l.qty(), 4, RoundingMode.HALF_UP);
            m.onHand = m.onHand.subtract(l.qty());
            record(m, l.qty().negate(), cost, "MOVE", t.movedOn, t.number, null, note, by, out);
            m.onHand = m.onHand.add(l.qty());
            record(m, l.qty(), cost, "MOVE", t.movedOn, t.number, null, note, by, in);
        }
        return t;
    }

    // ---------------------------------------------------------------- receiving

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher events;
    /** VAT-registered company: stock bought at VAT-inclusive prices is valued without the 12% VAT (it is claimed as input VAT). */
    @org.springframework.beans.factory.annotation.Value("${app.accounting.vat-registered:true}")
    private boolean vatRegistered;
    @org.springframework.beans.factory.annotation.Autowired private SupplierRepository supplierRepo;
    private static final BigDecimal VAT_DIVISOR = new BigDecimal("1.12");

    private void publish(StockEvent e) { if (events != null && e.amount() != null && e.amount().signum() != 0) events.publishEvent(e); }

    @Transactional
    public StockReceipt receive(StockReceipt r, List<ReceiptLineInput> lines, String by) {
        List<ReceiptLineInput> use = lines.stream().filter(l -> l.qty() != null && l.qty().signum() > 0).toList();
        if (use.isEmpty()) throw new StockException("Enter at least one item with a quantity received.");
        PurchaseOrder po = r.poId == null ? null : orders.findById(r.poId).orElse(null);
        if (po != null && !po.isReceivable()) throw new StockException("PO " + po.number + " is " + po.status.toLowerCase() + " and can't be received against.");
        Map<Long, PurchaseOrderLine> poLines = new HashMap<>();
        if (po != null) for (PurchaseOrderLine l : orderLines.findByPoIdOrderBySortOrderAscIdAsc(po.id)) poLines.put(l.id, l);
        for (ReceiptLineInput l : use) if (l.materialId() == null) {
            PurchaseOrderLine pl = l.poLineId() == null ? null : poLines.get(l.poLineId());
            if (!l.isNew() || pl == null) throw new StockException(pl == null ? "Choose the material of every item with a quantity." : "Choose the material for \"" + pl.description + "\", or \"New item\" to add it to the list.");
        }
        r.number = nextNumber("inv_stock_receipt", "RR");
        r.createdBy = by;
        if (po != null) r.supplierId = po.supplierId;
        receipts.save(r);
        BigDecimal total = BigDecimal.ZERO;
        boolean pricesInclVat = po != null && po.pricesIncludeVat(po.supplierId == null ? null : supplierRepo.findById(po.supplierId).orElse(null));
        for (ReceiptLineInput in : use) {
            PurchaseOrderLine pl = in.poLineId() == null ? null : poLines.get(in.poLineId());
            Long materialId = in.materialId();
            if (materialId == null) {
                materialId = materialFor(pl, r.officeId).id;
                pl.materialId = materialId; // the next delivery of this PO goes to the same material
            }
            BigDecimal cost = in.unitCost() != null ? in.unitCost() : (pl != null ? pl.unitPrice : BigDecimal.ZERO);
            if (vatRegistered && po != null && pricesInclVat) cost = cost.divide(VAT_DIVISOR, 4, RoundingMode.HALF_UP);
            total = total.add(cost.multiply(in.qty()));
            StockReceiptLine l = new StockReceiptLine();
            l.receiptId = r.id; l.poLineId = pl == null ? null : pl.id; l.materialId = materialId; l.qty = in.qty(); l.unitCost = cost;
            // Deliveries go into stock; a job order is charged when materials are issued to it.
            StockMovement mv = move(materialId, in.qty(), cost, "RECEIPT", r.receivedOn, r.number, null, po == null ? null : "PO " + po.number, by,
                    new Place(r.officeId, null, in.brand(), r.supplierId, null));
            l.brand = in.brand() == null || in.brand().isBlank() ? null : Forms.cut(in.brand(), 80); l.movementId = mv.id; l.batches = mv.batches;
            receiptLines.save(l);
            if (pl != null) { pl.receivedQty = pl.receivedQty.add(in.qty()); orderLines.save(pl); }
            recordPrice(materialId, null, r.supplierId, cost, null, r.receivedOn, "RECEIPT", r.number, by);
        }
        if (po != null) refreshPoStatus(po);
        publish(new StockEvent("RECEIPT", r.id, r.number, r.receivedOn, null, r.supplierId, total.setScale(2, RoundingMode.HALF_UP), 1, null, by));
        return r;
    }

    /** The active material with the same name and unit as a typed PO item, if there is one. */
    public Optional<Material> sameMaterial(List<Material> list, String name, String unit) {
        String n = plainName(name), u = plainName(unit);
        return list.stream().filter(m -> plainName(m.name).equals(n) && plainName(m.unit).equals(u)).findFirst();
    }
    private static String plainName(String s) { return s == null ? "" : s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT); }

    /** Adds a special-order item to the material list with the next MAT number, unless it is already there. */
    private Material materialFor(PurchaseOrderLine pl, Long officeId) {
        return sameMaterial(materials.findByActiveTrueOrderByNameAsc(), pl.description, pl.unit).orElseGet(() -> {
            Material m = new Material();
            m.code = nextMaterialCode(); m.name = pl.description.trim().replaceAll("\\s+", " "); m.unit = pl.unit; m.officeId = officeId == null ? mainPlace() : officeId;
            return materials.saveAndFlush(m);
        });
    }

    /**
     * Removes a material added by mistake or as a test. Only when nothing real happened to it: none on hand, every delivery and
     * issuance of it voided, never adjusted or moved. Voided papers keep their number; requests, canvasses, POs and quotations keep the typed description.
     */
    @Transactional
    public Material deleteMaterial(Long id) {
        Material m = materials.lockById(id).orElseThrow(() -> new StockException("That material no longer exists."));
        List<String> live = new ArrayList<>(jdbc.queryForList("select distinct r.number from inv_stock_receipt r join inv_stock_receipt_line l on l.receipt_id = r.id where l.material_id = ? and r.voided = false order by r.number", String.class, id));
        live.addAll(jdbc.queryForList("select distinct i.number from inv_stock_issue i join inv_stock_issue_line l on l.issue_id = i.id where l.material_id = ? and i.voided = false order by i.number", String.class, id));
        if (!live.isEmpty()) throw new StockException("Void " + String.join(", ", live.subList(0, Math.min(5, live.size()))) + (live.size() > 5 ? " and " + (live.size() - 5) + " more" : "") + " first, then delete " + m.code + ".");
        Long other = jdbc.queryForObject("select count(*) from inv_stock_movement where material_id = ? and kind not in ('RECEIPT', 'ISSUE', 'VOID')", Long.class, id);
        if (m.onHand.signum() != 0 || (other != null && other > 0)) throw new StockException(m.code + " has an opening stock, adjustment or transfer, so its history must stay. Edit it and turn off Active to hide it instead.");
        for (String t : new String[]{"pur_purchase_order_line", "pur_canvass_item", "pur_material_request_item"}) jdbc.update("update " + t + " set material_id = null where material_id = ?", id);
        jdbc.update("update quotation_line_items set material_id = null, batch_id = null where material_id = ?", id);
        jdbc.update("delete from pur_market_price where material_id = ?", id);
        jdbc.update("delete from inv_batch_take where movement_id in (select id from inv_stock_movement where material_id = ?)", id);
        jdbc.update("delete from inv_stock_movement where material_id = ?", id);
        jdbc.update("delete from inv_batch where material_id = ?", id);
        materials.delete(m);
        return m;
    }

    /** Takes a delivery back out of stock (wrong entry). Fails if the stock has already been used. */
    @Transactional
    public void voidReceipt(StockReceipt r, String reason, String by) {
        if (r.voided) return;
        for (StockReceiptLine l : receiptLines.findByReceiptId(r.id)) {
            move(l.materialId, l.qty.negate(), null, "VOID", LocalDate.now(), r.number, null, "Void: " + reason, by, l.movementId == null ? Place.ANY : Place.undo(l.movementId));
            if (l.poLineId != null) orderLines.findById(l.poLineId).ifPresent(pl -> { pl.receivedQty = pl.receivedQty.subtract(l.qty).max(BigDecimal.ZERO); orderLines.save(pl); });
        }
        r.voided = true; r.voidReason = reason;
        receipts.save(r);
        publish(new StockEvent("RECEIPT_VOID", r.id, r.number, LocalDate.now(), null, r.supplierId, BigDecimal.ONE, -1, reason, by));
        if (r.poId != null) orders.findById(r.poId).ifPresent(this::refreshPoStatus);
    }

    @Transactional
    public void refreshPoStatus(PurchaseOrder po) {
        if ("DRAFT".equals(po.status) || "CANCELLED".equals(po.status)) return;
        List<PurchaseOrderLine> lines = orderLines.findByPoIdOrderBySortOrderAscIdAsc(po.id);
        boolean any = lines.stream().anyMatch(l -> l.receivedQty.signum() > 0);
        boolean all = !lines.isEmpty() && lines.stream().allMatch(l -> l.receivedQty.compareTo(l.qty) >= 0);
        po.status = all ? "RECEIVED" : (any ? "PARTIAL" : "ORDERED");
        orders.save(po);
    }

    // ---------------------------------------------------------------- issuing

    @Transactional
    public StockIssue issue(StockIssue i, List<IssueLineInput> lines, String by) {
        Map<List<Long>, BigDecimal> want = new LinkedHashMap<>();
        for (IssueLineInput l : lines) if (l.materialId() != null && l.qty() != null && l.qty().signum() > 0) want.merge(Arrays.asList(l.materialId(), l.batchId()), l.qty(), BigDecimal::add);
        // the lines with a chosen batch go first, so "oldest first" lines don't use it up
        List<Map.Entry<List<Long>, BigDecimal>> order = new ArrayList<>(want.entrySet());
        order.sort(Comparator.comparing(e -> e.getKey().get(1) == null));
        if (want.isEmpty()) throw new StockException("Enter at least one material and quantity.");
        i.number = nextNumber("inv_stock_issue", "IS");
        i.createdBy = by;
        issues.save(i);
        BigDecimal total = BigDecimal.ZERO;
        for (var e : order) {
            StockMovement mv = move(e.getKey().get(0), e.getValue().negate(), null, "ISSUE", i.issuedOn, i.number, i.jobOrderId, i.purpose, by,
                    new Place(i.officeId, e.getKey().get(1), null, null, null));
            StockIssueLine l = new StockIssueLine();
            l.issueId = i.id; l.materialId = e.getKey().get(0); l.qty = e.getValue(); l.unitCost = mv.unitCost; l.movementId = mv.id; l.batches = mv.batches;
            issueLines.save(l);
            total = total.add(mv.unitCost.multiply(e.getValue()));
        }
        publish(new StockEvent("ISSUE", i.id, i.number, i.issuedOn, i.jobOrderId, null, total.setScale(2, RoundingMode.HALF_UP), -1, i.purpose, by));
        if (i.jobOrderId == null || i.markupPct == null || i.markupPct.signum() <= 0) { i.markupPct = null; i.markupAmount = null; }
        else i.markupAmount = total.multiply(i.markupPct).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        issues.save(i);
        if (i.getMarkup().signum() > 0) publish(new StockEvent("ISSUE_MARKUP", i.id, i.number, i.issuedOn, i.jobOrderId, null, i.markupAmount, -1, i.purpose, by));
        return i;
    }

    /** Puts issued materials back into stock at the cost they left with, and takes the cost off the job order. */
    @Transactional
    public void voidIssue(StockIssue i, String reason, String by) {
        if (i.voided) return;
        for (StockIssueLine l : issueLines.findByIssueId(i.id))
            move(l.materialId, l.qty, l.unitCost, "VOID", LocalDate.now(), i.number, i.jobOrderId, "Void: " + reason, by, l.movementId == null ? Place.ANY : Place.undo(l.movementId));
        i.voided = true; i.voidReason = reason;
        issues.save(i);
        publish(new StockEvent("ISSUE_VOID", i.id, i.number, LocalDate.now(), i.jobOrderId, null, BigDecimal.ONE, 1, reason, by));
    }

    // ---------------------------------------------------------------- adjustments

    @Transactional
    public StockAdjustment adjust(Long materialId, BigDecimal qty, BigDecimal unitCost, String reason, Long jobOrderId,
                                  String note, LocalDate on, String by) {
        return adjust(materialId, qty, unitCost, reason, jobOrderId, note, on, by, null);
    }

    @Transactional
    public StockAdjustment adjust(Long materialId, BigDecimal qty, BigDecimal unitCost, String reason, Long jobOrderId,
                                  String note, LocalDate on, String by, Long officeId) {
        StockAdjustment a = new StockAdjustment();
        a.number = nextNumber("inv_stock_adjustment", "ADJ");
        a.adjustedOn = on == null ? LocalDate.now() : on;
        a.materialId = materialId; a.qty = qty; a.reason = reason; a.jobOrderId = jobOrderId; a.note = note; a.createdBy = by;
        // Returns from a site come back at average cost and reduce that job order's material cost.
        StockMovement mv = move(materialId, qty, qty.signum() > 0 ? unitCost : null, "ADJUSTMENT", a.adjustedOn, a.number,
                "RETURNED".equals(reason) ? jobOrderId : null, reason + (note == null ? "" : ": " + note), by, Place.at(officeId));
        a.unitCost = mv.unitCost;
        adjustments.save(a);
        publish(new StockEvent("ADJUSTMENT", a.id, a.number, a.adjustedOn, "RETURNED".equals(reason) ? jobOrderId : null, null,
                mv.unitCost.multiply(qty.abs()).setScale(2, RoundingMode.HALF_UP), qty.signum(), reason, by));
        return a;
    }

    // ---------------------------------------------------------------- prices

    @Transactional
    public void recordPrice(Long materialId, String description, Long supplierId, BigDecimal price, String unit, LocalDate on,
                            String source, String refNo, String by) {
        if (price == null || price.signum() <= 0) return;
        if (refNo != null) {
            // One price per document, material and supplier; a corrected quote updates it.
            Optional<MarketPrice> same = materialId != null
                    ? prices.findFirstBySourceAndRefNoAndMaterialIdAndSupplierId(source, refNo, materialId, supplierId)
                    : (description == null ? Optional.empty() : prices.findFirstBySourceAndRefNoAndMaterialIdIsNullAndDescriptionAndSupplierId(source, refNo, description, supplierId));
            if (same.isPresent()) {
                MarketPrice p = same.get();
                p.unitPrice = price.setScale(2, RoundingMode.HALF_UP);
                if (on != null) p.priceDate = on;
                prices.save(p);
                return;
            }
        }
        MarketPrice p = new MarketPrice();
        Material m = materialId == null ? null : materials.findById(materialId).orElse(null);
        p.materialId = materialId;
        p.description = description != null && !description.isBlank() ? description : (m != null ? m.name : "Item");
        p.unit = unit != null && !unit.isBlank() ? unit : (m != null ? m.unit : "pc");
        p.supplierId = supplierId; p.unitPrice = price.setScale(2, RoundingMode.HALF_UP);
        p.priceDate = on == null ? LocalDate.now() : on; p.source = source; p.refNo = refNo; p.createdBy = by;
        prices.save(p);
    }

    /** Material cost charged to each job order (issues less returns, with the warehouse markup). */
    public Map<Long, BigDecimal> materialCostByJobOrder() {
        Map<Long, BigDecimal> m = new HashMap<>();
        for (Object[] r : movements.costByJobOrder()) m.put((Long) r[0], ((BigDecimal) r[1]).negate().setScale(2, RoundingMode.HALF_UP));
        for (Object[] r : issues.markupByJob()) m.merge((Long) r[0], (BigDecimal) r[1], BigDecimal::add);
        return m;
    }

    static String plain(BigDecimal v) { return v == null ? "0" : v.stripTrailingZeros().toPlainString(); }
}
