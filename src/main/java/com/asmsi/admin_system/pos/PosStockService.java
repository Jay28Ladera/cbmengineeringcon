package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.inventory.InventoryService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every change to a store's stock goes through here. Costing is moving average per store.
 * The stores are separate from the warehouse (Inventory module) and from the accounting module: nothing here touches them.
 */
@Service
public class PosStockService {
    public record Item(Long itemId, BigDecimal qty) {}

    private final PosStockRepository stocks;
    private final PosStockMoveRepository moves;
    private final PosStoreRepository stores;
    private final PosTransferRepository transfers;
    private final PosTransferLineRepository transferLines;
    private final PosItemRepository items;
    private final InventoryService numbers;

    public PosStockService(PosStockRepository stocks, PosStockMoveRepository moves, PosStoreRepository stores, PosTransferRepository transfers,
                           PosTransferLineRepository transferLines, PosItemRepository items, InventoryService numbers) {
        this.stocks = stocks; this.moves = moves; this.stores = stores; this.transfers = transfers; this.transferLines = transferLines;
        this.items = items; this.numbers = numbers;
    }

    /** Locks the store's rows for these items; call with the store already locked, so a missing row is added only once. */
    Map<Long, PosStock> lock(Long storeId, Collection<Long> itemIds, boolean create) {
        Map<Long, PosStock> out = new HashMap<>();
        if (itemIds.isEmpty()) return out;
        for (PosStock s : stocks.lock(storeId, new TreeSet<>(itemIds))) out.put(s.itemId, s);
        if (create) for (Long m : new TreeSet<>(itemIds)) if (!out.containsKey(m)) {
            PosStock s = new PosStock(); s.storeId = storeId; s.itemId = m;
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
            BigDecimal left = s.onHand.subtract(out);
            if (cost == null) cost = s.avgCost;
            else if (left.signum() > 0) s.avgCost = s.onHand.multiply(s.avgCost).subtract(out.multiply(cost)).max(BigDecimal.ZERO).divide(left, 4, RoundingMode.HALF_UP);
            s.onHand = left;
        }
        stocks.save(s);
        PosStockMove m = new PosStockMove();
        m.storeId = s.storeId; m.itemId = s.itemId; m.kind = kind; m.qty = qty; m.unitCost = cost; m.balanceAfter = s.onHand;
        m.refNo = ref; m.note = PosFmt.cut(note, 300); m.createdBy = by;
        moves.save(m);
        return cost;
    }

    /** Moves stock from one store to another, at its cost. */
    @Transactional
    public PosTransfer transfer(Long from, Long to, List<Item> list, LocalDate on, String note, String by) {
        if (from == null || to == null) throw new PosException("Choose both stores.");
        if (from.equals(to)) throw new PosException("Choose two different stores.");
        TreeMap<Long, BigDecimal> want = new TreeMap<>();
        for (Item i : list) if (i.itemId() != null && i.qty() != null && i.qty().signum() > 0) want.merge(i.itemId(), i.qty().setScale(3, RoundingMode.HALF_UP), BigDecimal::add);
        if (want.isEmpty()) throw new PosException("Enter at least one item and quantity.");
        Map<Long, PosStore> st = new HashMap<>();
        for (Long id : new TreeSet<>(List.of(from, to))) st.put(id, stores.lock(id).filter(s -> s.active).orElseThrow(() -> new PosException("That store is not active.")));
        Map<Long, String> names = new HashMap<>(); items.findAllById(want.keySet()).forEach(i -> names.put(i.id, i.name));
        PosTransfer t = new PosTransfer();
        t.number = numbers.nextNumber("pos_transfer", "ST"); t.fromStoreId = from; t.toStoreId = to; t.note = PosFmt.cut(note, 300); t.createdBy = by;
        if (on != null) t.movedOn = on;
        transfers.save(t);
        String fromName = st.get(from).name, toName = st.get(to).name;
        Map<Long, PosStock> src = new HashMap<>(), dst = new HashMap<>();
        for (Long id : st.keySet().stream().sorted().toList()) (id.equals(from) ? src : dst).putAll(lock(id, want.keySet(), !id.equals(from)));
        for (var e : want.entrySet()) {
            Long m = e.getKey(); String name = names.get(m);
            if (name == null) throw new PosException("An item no longer exists. Refresh the page.");
            PosStock s = src.get(m);
            if (s == null) throw new PosException(name + " has no stock in " + fromName + ".");
            BigDecimal cost = move(s, name, e.getValue().negate(), null, "TRANSFER", t.number, "To " + toName, by);
            move(dst.get(m), name, e.getValue(), cost, "TRANSFER", t.number, "From " + fromName, by);
            PosTransferLine l = new PosTransferLine(); l.transferId = t.id; l.itemId = m; l.qty = e.getValue(); l.unitCost = cost;
            transferLines.save(l);
        }
        return t;
    }

    /**
     * Corrects a store's stock. COUNT: qty is what was counted. OPENING: qty is added at the given cost.
     * DAMAGED and LOST: qty is taken out. Count differences, damage and losses show in the store's income report.
     */
    @Transactional
    public BigDecimal adjust(Long storeId, Long itemId, String reason, BigDecimal qty, BigDecimal cost, String note, String by) {
        stores.lock(storeId).orElseThrow(() -> new PosException("That store no longer exists."));
        PosItem m = items.findById(itemId).orElseThrow(() -> new PosException("That item no longer exists."));
        if (qty == null || qty.signum() < 0 || (qty.signum() == 0 && !"COUNT".equals(reason))) throw new PosException("Enter the quantity.");
        qty = qty.setScale(3, RoundingMode.HALF_UP);
        PosStock s = lock(storeId, List.of(itemId), true).get(itemId);
        BigDecimal diff = switch (reason == null ? "" : reason) {
            case "COUNT" -> qty.subtract(s.onHand);
            case "OPENING" -> qty;
            case "DAMAGED", "LOST" -> qty.negate();
            default -> throw new PosException("Choose a reason.");
        };
        if (diff.signum() == 0) return diff;
        if ("OPENING".equals(reason)) {
            if (cost == null || cost.signum() <= 0) throw new PosException("Enter the unit cost (without VAT) of the opening stock.");
            items.setLastCost(itemId, cost.setScale(4, RoundingMode.HALF_UP));
        } else cost = "COUNT".equals(reason) && diff.signum() > 0 && s.avgCost.signum() == 0 ? m.lastCost : null;
        move(s, m.name, diff, cost, reason, null, label(reason) + (PosFmt.blank(note) ? "" : ": " + note.trim()), by);
        return diff;
    }

    @Transactional
    public void setReorder(Long storeId, Long itemId, BigDecimal level) {
        stores.lock(storeId).orElseThrow(() -> new PosException("That store no longer exists."));
        PosStock s = lock(storeId, List.of(itemId), true).get(itemId);
        s.reorderLevel = level == null || level.signum() <= 0 ? null : level;
        stocks.save(s);
    }

    static String label(String reason) {
        return switch (reason) { case "COUNT" -> "Count difference"; case "OPENING" -> "Opening balance"; case "DAMAGED" -> "Damaged"; case "LOST" -> "Lost"; default -> reason; };
    }
    static String plain(BigDecimal v) { return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString(); }

}
