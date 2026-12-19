package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.inventory.InventoryService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Deliveries from the stores' own suppliers: they go straight into the store's stock, and what is owed is paid from here. */
@Service
public class PosPurchaseService {
    public record Line(Long itemId, BigDecimal qty, BigDecimal price) {}

    private final PosDeliveryRepository deliveries;
    private final PosDeliveryLineRepository lines;
    private final PosSupplierPaymentRepository payments;
    private final PosSupplierRepository suppliers;
    private final PosStoreRepository stores;
    private final PosItemRepository items;
    private final PosStockService stock;
    private final InventoryService numbers;

    public PosPurchaseService(PosDeliveryRepository deliveries, PosDeliveryLineRepository lines, PosSupplierPaymentRepository payments, PosSupplierRepository suppliers,
                              PosStoreRepository stores, PosItemRepository items, PosStockService stock, InventoryService numbers) {
        this.deliveries = deliveries; this.lines = lines; this.payments = payments; this.suppliers = suppliers; this.stores = stores; this.items = items; this.stock = stock; this.numbers = numbers;
    }

    /** supplierVat: the prices include 12% VAT. A VAT-registered store keeps that VAT apart, so it isn't part of the cost. */
    @Transactional
    public PosDelivery receive(Long storeId, Long supplierId, String refNo, LocalDate on, boolean supplierVat, List<Line> in, BigDecimal paid, String method, String reference, String note, String by) {
        PosSupplier sup = suppliers.findById(supplierId == null ? -1L : supplierId).filter(x -> x.active).orElseThrow(() -> new PosException("Choose the supplier."));
        PosStore store = stores.lock(storeId == null ? -1L : storeId).filter(s -> s.active).orElseThrow(() -> new PosException("Choose the store."));
        if (on == null) on = LocalDate.now();
        if (on.isAfter(LocalDate.now())) throw new PosException("The delivery date can't be in the future.");
        Set<Long> ids = new TreeSet<>(); for (Line l : in) if (l.itemId() != null) ids.add(l.itemId());
        if (ids.isEmpty()) throw new PosException("Enter at least one item.");
        Map<Long, PosItem> all = new HashMap<>(); items.findAllById(ids).forEach(i -> all.put(i.id, i));
        PosDelivery d = new PosDelivery();
        d.number = numbers.nextNumber("pos_delivery", "SRR"); d.storeId = store.id; d.supplierId = sup.id; d.refNo = PosFmt.cut(refNo, 60); d.receivedOn = on; d.dueOn = on.plusDays(sup.termsDays);
        d.note = PosFmt.cut(note, 300); d.createdBy = by;
        deliveries.save(d);
        Map<Long, PosStock> st = stock.lock(store.id, ids, true);
        for (Line l : in) {
            if (l.itemId() == null) continue;
            PosItem i = all.get(l.itemId());
            if (i == null) throw new PosException("An item no longer exists. Refresh the page.");
            PosDeliveryLine x = new PosDeliveryLine();
            x.deliveryId = d.id; x.itemId = i.id; x.name = i.name; x.unit = i.unit;
            x.qty = l.qty() == null ? BigDecimal.ZERO : l.qty().setScale(3, RoundingMode.HALF_UP);
            if (x.qty.signum() <= 0) throw new PosException("Enter the quantity of " + i.name + ".");
            if (l.price() == null || l.price().signum() < 0) throw new PosException("Enter the unit price of " + i.name + " (0 if free).");
            x.price = l.price().setScale(4, RoundingMode.HALF_UP);
            boolean claim = supplierVat && store.isVat() && !i.vatExempt;
            x.unitCost = claim ? x.price.divide(PosCatalogService.VAT_FACTOR, 4, RoundingMode.HALF_UP) : x.price;
            lines.save(x);
            d.total = d.total.add(x.getAmount()); if (claim) d.vat = d.vat.add(PosSaleService.vatIn(x.getAmount()));
            stock.move(st.get(i.id), i.name, x.qty, x.unitCost, "DELIVERY", d.number, "From " + sup.name, by);
            if (x.unitCost.signum() > 0) items.setLastCost(i.id, x.unitCost);
        }
        deliveries.save(d);
        if (paid != null && paid.signum() != 0) pay(d, paid, method, reference, on, by);
        return d;
    }

    @Transactional
    public PosDelivery pay(Long deliveryId, BigDecimal amount, String method, String reference, LocalDate on, String by) {
        PosDelivery d = deliveries.lock(deliveryId).orElseThrow(() -> new PosException("That delivery no longer exists."));
        pay(d, amount, method, reference, on, by);
        return d;
    }
    private void pay(PosDelivery d, BigDecimal amount, String method, String reference, LocalDate on, String by) {
        if (d.cancelled) throw new PosException(d.number + " is cancelled.");
        BigDecimal a = PosFmt.r2(amount);
        if (a.signum() <= 0) throw new PosException("Enter the amount paid.");
        if (a.compareTo(d.getBalance()) > 0) throw new PosException("Only ₱" + new PosFmt().m(d.getBalance()) + " is owed for this delivery.");
        if (!PosMethod.known(method) || PosMethod.ACCOUNT.equals(method)) throw new PosException("Choose how it was paid.");
        if (!PosMethod.CASH.equals(method) && PosFmt.blank(reference)) throw new PosException("Enter the reference or cheque number.");
        if (on != null && on.isAfter(LocalDate.now())) throw new PosException("The payment date can't be in the future.");
        PosSupplierPayment p = new PosSupplierPayment();
        p.deliveryId = d.id; p.storeId = d.storeId; p.amount = a; p.method = method; p.reference = PosFmt.cut(reference, 80); p.createdBy = by; if (on != null) p.paidOn = on;
        payments.save(p);
        d.paid = d.paid.add(a); deliveries.save(d);
    }

    /** For a delivery entered by mistake: the items leave the stock at the cost they came in, and its payments are cancelled. */
    @Transactional
    public PosDelivery cancel(Long id, String reason, String by) {
        if (PosFmt.blank(reason)) throw new PosException("Enter why the delivery is cancelled.");
        Long storeId = deliveries.storeOf(id).orElseThrow(() -> new PosException("That delivery no longer exists."));
        stores.lock(storeId);
        PosDelivery d = deliveries.lock(id).orElseThrow();
        if (d.cancelled) throw new PosException(d.number + " is already cancelled.");
        List<PosDeliveryLine> ls = lines.findByDeliveryIdOrderByIdAsc(id);
        Map<Long, PosStock> st = stock.lock(storeId, ls.stream().map(l -> l.itemId).toList(), true);
        for (PosDeliveryLine l : ls) stock.move(st.get(l.itemId), l.name, l.qty.negate(), l.unitCost, "CANCEL", d.number, reason, by);
        for (PosSupplierPayment p : payments.findByDeliveryIdOrderByIdAsc(id)) { p.cancelled = true; payments.save(p); }
        d.cancelled = true; d.note = PosFmt.cut((d.note == null ? "" : d.note + " · ") + "Cancelled: " + reason.trim(), 300);
        return deliveries.save(d);
    }
}
