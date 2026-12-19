package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.accounting.Acct;
import com.asmsi.admin_system.accounting.JournalLine;
import com.asmsi.admin_system.accounting.Ledger;
import com.asmsi.admin_system.inventory.InventoryService;
import com.asmsi.admin_system.inventory.Material;
import com.asmsi.admin_system.inventory.MaterialRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every change to a store's stock goes through here. Costing is moving average per store, like the warehouse.
 * Moving stock between the warehouse and a store does not touch the ledger: both are in account 1200 Inventory.
 */
@Service
public class PosStockService {
    public record Item(Long materialId, BigDecimal qty) {}

    private final PosStockRepository stocks;
    private final PosStockMoveRepository moves;
    private final PosStoreRepository stores;
    private final PosTransferRepository transfers;
    private final PosTransferLineRepository transferLines;
    private final PosSaleRepository sales;
    private final PosReturnRepository returns;
    private final MaterialRepository materials;
    private final InventoryService warehouse;
    private final Ledger ledger;

    public PosStockService(PosStockRepository stocks, PosStockMoveRepository moves, PosStoreRepository stores, PosTransferRepository transfers,
                           PosTransferLineRepository transferLines, PosSaleRepository sales, PosReturnRepository returns, MaterialRepository materials,
                           InventoryService warehouse, Ledger ledger) {
        this.stocks = stocks; this.moves = moves; this.stores = stores; this.transfers = transfers; this.transferLines = transferLines;
        this.sales = sales; this.returns = returns; this.materials = materials; this.warehouse = warehouse; this.ledger = ledger;
    }

    /** Locks the store's rows for these items; call with the store already locked, so a missing row is added only once. */
    Map<Long, PosStock> lock(Long storeId, Collection<Long> materialIds, boolean create) {
        Map<Long, PosStock> out = new HashMap<>();
        if (materialIds.isEmpty()) return out;
        for (PosStock s : stocks.lock(storeId, new TreeSet<>(materialIds))) out.put(s.materialId, s);
        if (create) for (Long m : new TreeSet<>(materialIds)) if (!out.containsKey(m)) {
            PosStock s = new PosStock(); s.storeId = storeId; s.materialId = m;
            out.put(m, stocks.save(s));
        }
        return out;
    }

    /** Moves stock in (qty above 0, at this cost) or out (below 0, at the average cost, or at this cost when given). Returns the unit cost used. */
    BigDecimal move(PosStock s, String name, BigDecimal qty, BigDecimal cost, String kind, String ref, String note, String by) {
        if (qty.signum() > 0) {
            BigDecimal c = cost == null ? s.avgCost : cost, now = s.onHand.add(qty);
            s.avgCost = s.onHand.signum() <= 0 ? c : s.onHand.multiply(s.avgCost).add(qty.multiply(c)).divide(now, 4, RoundingMode.HALF_UP);
            s.onHand = now; cost = c;
        } else {
            BigDecimal out = qty.negate();
            if (s.onHand.compareTo(out) < 0) throw new PosException(name + ": only " + plain(s.onHand) + " in the store, can't take out " + plain(out) + ".");
            s.onHand = s.onHand.subtract(out);
            cost = cost == null ? s.avgCost : cost;
        }
        stocks.save(s);
        PosStockMove m = new PosStockMove();
        m.storeId = s.storeId; m.materialId = s.materialId; m.kind = kind; m.qty = qty; m.unitCost = cost; m.balanceAfter = s.onHand;
        m.refNo = ref; m.note = PosFmt.cut(note, 300); m.createdBy = by;
        moves.save(m);
        return cost;
    }

    /** From or to = null is the warehouse. */
    @Transactional
    public PosTransfer transfer(Long from, Long to, List<Item> items, LocalDate on, String note, String by) {
        if (Objects.equals(from, to)) throw new PosException("Choose two different places.");
        TreeMap<Long, BigDecimal> want = new TreeMap<>();
        for (Item i : items) if (i.materialId() != null && i.qty() != null && i.qty().signum() > 0) want.merge(i.materialId(), i.qty().setScale(3, RoundingMode.HALF_UP), BigDecimal::add);
        if (want.isEmpty()) throw new PosException("Enter at least one item and quantity.");
        Map<Long, PosStore> st = new HashMap<>();
        for (Long id : new TreeSet<>(java.util.stream.Stream.of(from, to).filter(Objects::nonNull).toList()))
            st.put(id, stores.lock(id).filter(s -> s.active).orElseThrow(() -> new PosException("That store is not active.")));
        Map<Long, String> names = new HashMap<>();
        for (Object[] r : materials.names(want.keySet())) names.put((Long) r[0], (String) r[1]);
        PosTransfer t = new PosTransfer();
        t.number = warehouse.nextNumber("pos_transfer", "ST"); t.fromStoreId = from; t.toStoreId = to; t.note = PosFmt.cut(note, 300); t.createdBy = by;
        if (on != null) t.movedOn = on;
        transfers.save(t);
        String fromName = from == null ? "Warehouse" : st.get(from).name, toName = to == null ? "Warehouse" : st.get(to).name;
        Map<Long, PosStock> src = from == null ? Map.of() : lock(from, want.keySet(), false), dst = to == null ? Map.of() : lock(to, want.keySet(), true);
        for (var e : want.entrySet()) {
            Long m = e.getKey(); String name = names.get(m);
            if (name == null) throw new PosException("An item no longer exists. Refresh the page.");
            BigDecimal cost;
            if (from == null) cost = warehouse.move(m, e.getValue().negate(), null, "TRANSFER", t.movedOn, t.number, null, "To " + toName, by).unitCost;
            else {
                PosStock s = src.get(m);
                if (s == null) throw new PosException(name + " has no stock in " + fromName + ".");
                cost = move(s, name, e.getValue().negate(), null, "TRANSFER", t.number, "To " + toName, by);
            }
            if (to == null) warehouse.move(m, e.getValue(), cost, "TRANSFER", t.movedOn, t.number, null, "From " + fromName, by);
            else move(dst.get(m), name, e.getValue(), cost, "TRANSFER", t.number, "From " + fromName, by);
            PosTransferLine l = new PosTransferLine(); l.transferId = t.id; l.materialId = m; l.qty = e.getValue(); l.unitCost = cost;
            transferLines.save(l);
        }
        return t;
    }

    /**
     * Corrects a store's stock. COUNT: qty is what was counted. OPENING: qty is added at the given cost.
     * DAMAGED and LOST: qty is taken out. The value goes to the ledger at once (inventory losses, or opening balance).
     */
    @Transactional
    public BigDecimal adjust(Long storeId, Long materialId, String reason, BigDecimal qty, BigDecimal cost, String note, String by) {
        PosStore store = stores.lock(storeId).orElseThrow(() -> new PosException("That store no longer exists."));
        Material m = materials.findById(materialId).orElseThrow(() -> new PosException("That item no longer exists."));
        if (qty == null || qty.signum() < 0 || (qty.signum() == 0 && !"COUNT".equals(reason))) throw new PosException("Enter the quantity.");
        qty = qty.setScale(3, RoundingMode.HALF_UP);
        PosStock s = lock(storeId, List.of(materialId), true).get(materialId);
        BigDecimal diff = switch (reason == null ? "" : reason) {
            case "COUNT" -> qty.subtract(s.onHand);
            case "OPENING" -> qty;
            case "DAMAGED", "LOST" -> qty.negate();
            default -> throw new PosException("Choose a reason.");
        };
        if (diff.signum() == 0) return diff;
        if ("OPENING".equals(reason) && (cost == null || cost.signum() <= 0)) throw new PosException("Enter the unit cost (without VAT) of the opening stock.");
        if ("COUNT".equals(reason) && diff.signum() > 0 && s.avgCost.signum() == 0) cost = m.avgCost; else if (!"OPENING".equals(reason)) cost = null;
        BigDecimal unit = move(s, m.name, diff, cost, "ADJUST", null, label(reason) + (PosFmt.blank(note) ? "" : ": " + note.trim()), by);
        BigDecimal value = PosFmt.r2(unit.multiply(diff.abs()));
        if (value.signum() > 0) {
            String memo = "Store stock " + label(reason).toLowerCase() + " · " + store.name + " · " + m.code;
            Long inv = ledger.id(Acct.INVENTORY), other = ledger.id("OPENING".equals(reason) ? Acct.OPENING_BALANCE_EQUITY : Acct.INVENTORY_LOSSES);
            ledger.post(LocalDate.now(), memo, "POS_STOCK", s.id, m.code, diff.signum() > 0
                    ? List.of(JournalLine.dr(inv, value, memo), JournalLine.cr(other, value, memo).office(store.officeId))
                    : List.of(JournalLine.dr(other, value, memo).office(store.officeId), JournalLine.cr(inv, value, memo)), by);
        }
        return diff;
    }

    @Transactional
    public void setReorder(Long storeId, Long materialId, BigDecimal level) {
        stores.lock(storeId).orElseThrow(() -> new PosException("That store no longer exists."));
        PosStock s = lock(storeId, List.of(materialId), true).get(materialId);
        s.reorderLevel = level == null || level.signum() <= 0 ? null : level;
        stocks.save(s);
    }

    static String label(String reason) {
        return switch (reason) { case "COUNT" -> "Count difference"; case "OPENING" -> "Opening balance"; case "DAMAGED" -> "Damaged"; case "LOST" -> "Lost"; default -> reason; };
    }
    static String plain(BigDecimal v) { return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString(); }

    /**
     * Store stock as the ledger sees it: stock on the shelves plus what open shifts have sold, because the cost of a
     * sale reaches the ledger only when the shift is closed. Add it to the warehouse value to compare with account 1200.
     */
    @Transactional(readOnly = true)
    public BigDecimal ledgerValue() {
        BigDecimal v = BigDecimal.ZERO;
        for (PosStock s : stocks.findAll()) v = v.add(s.getValue());
        return v.add(sales.costInOpenShifts()).subtract(returns.restockedInOpenShifts()).setScale(2, RoundingMode.HALF_UP);
    }
}
