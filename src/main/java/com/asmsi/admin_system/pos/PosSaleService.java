package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.inventory.InventoryService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sales, voids, returns and customer payments. Prices always come from the database, never from the till's screen.
 * Locks are taken in one order (shift, sale, store, customer, stock), so tills can't block each other.
 */
@Service
public class PosSaleService {
    public record Line(Long itemId, BigDecimal qty, BigDecimal discount) {}
    public record Pay(String method, BigDecimal amount, String reference) {}
    public record Checkout(String key, Long customerId, List<Line> lines, BigDecimal discount, String discountReason, String discountRef, List<Pay> payments,
                           String note, String invoiceNo, Long holdId, Long approverId, String pin, BigDecimal expectedTotal) {}

    private static final BigDecimal HUNDRED = new BigDecimal("100"), VAT = new BigDecimal("12"), VAT_BASE = new BigDecimal("112");

    private final PosShiftRepository shifts;
    private final PosStoreRepository stores;
    private final PosItemRepository items;
    private final PosCustomerRepository customers;
    private final PosSaleRepository sales;
    private final PosSaleLineRepository lines;
    private final PosPaymentRepository payments;
    private final PosReturnRepository returns;
    private final PosReturnLineRepository returnLines;
    private final PosCollectionRepository collections;
    private final PosHoldRepository holds;
    private final PosStockService stock;
    private final PosShiftService shiftService;
    private final InventoryService numbers;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.sync.SyncSite site;

    public PosSaleService(PosShiftRepository shifts, PosStoreRepository stores, PosItemRepository items, PosCustomerRepository customers, PosSaleRepository sales,
                          PosSaleLineRepository lines, PosPaymentRepository payments, PosReturnRepository returns, PosReturnLineRepository returnLines,
                          PosCollectionRepository collections, PosHoldRepository holds, PosStockService stock,
                          PosShiftService shiftService, InventoryService numbers) {
        this.shifts = shifts; this.stores = stores; this.items = items; this.customers = customers; this.sales = sales; this.lines = lines;
        this.payments = payments; this.returns = returns; this.returnLines = returnLines; this.collections = collections; this.holds = holds;
        this.stock = stock; this.shiftService = shiftService; this.numbers = numbers;
    }

    /**
     * MAIN-0000123, or LMAIN-0000123 on the office server. The counter on the store is the website's: the office server
     * continues from its own last receipt, and the website never goes below its own last one, so a synced copy of the
     * store can't cause doubles or gaps.
     */
    private String nextReceipt(PosStore store) {
        String prefix = site.prefix(store.code) + "-", last = sales.lastNumber(store.id, prefix + "%");
        long n = 0;
        if (last != null) try { n = Long.parseLong(last.substring(prefix.length())); } catch (NumberFormatException ignore) { }
        if (site.isOffice()) n++;
        else { n = Math.max(n, store.lastReceipt) + 1; store.lastReceipt = n; stores.save(store); }
        return prefix + String.format("%07d", n);
    }

    private static BigDecimal r2(BigDecimal v) { return PosFmt.r2(v); }
    private static BigDecimal peso(BigDecimal v, String what) {
        if (v == null) return BigDecimal.ZERO;
        if (v.signum() < 0) throw new PosException(what + " can't be negative.");
        return r2(v);
    }
    private static String by(User u) { return PosApprovalService.nameOf(u); }

    /** VAT inside a VAT-inclusive amount. */
    static BigDecimal vatIn(BigDecimal amount) { return amount.multiply(VAT).divide(VAT_BASE, 2, RoundingMode.HALF_UP); }

    @Transactional
    public PosSale checkout(User user, Checkout c, String approvedBy) {
        if (c.key() == null || c.key().isBlank() || c.key().length() > 60) throw new PosException("Refresh the page and try again.");
        // The same Pay pressed twice, or sent again after a lost connection: give back the sale already made.
        PosShift shift = shiftService.openFor(user);
        Optional<PosSale> done = sales.findByClientKey(c.key());
        if (done.isPresent()) {
            if (!done.get().shiftId.equals(shift.id)) throw new PosException("This sale was already recorded as " + done.get().number + ".");
            return done.get();
        }
        shiftService.requireToday(shift);
        if (c.lines() == null || c.lines().isEmpty()) throw new PosException("The cart is empty.");
        if (c.lines().size() > 200) throw new PosException("Too many lines in one sale. Split it in two.");
        PosStore store = stores.lock(shift.storeId).orElseThrow(() -> new PosException("The store no longer exists."));
        PosCustomer customer = c.customerId() == null ? null : customers.lock(c.customerId()).filter(x -> x.active).orElseThrow(() -> new PosException("That customer is no longer active."));
        boolean contractor = customer != null && customer.contractor;

        Set<Long> ids = new TreeSet<>();
        for (Line l : c.lines()) if (l.itemId() != null) ids.add(l.itemId());
        Map<Long, PosItem> all = new HashMap<>(); items.findAllById(ids).forEach(i -> all.put(i.id, i));

        // ---- lines at the store's prices
        List<PosSaleLine> out = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO, lineTotal = BigDecimal.ZERO, lineDiscounts = BigDecimal.ZERO;
        for (Line l : c.lines()) {
            PosItem p = l.itemId() == null ? null : all.get(l.itemId());
            if (p == null || !p.active || p.price.signum() <= 0) throw new PosException((p == null ? "An item" : p.name) + " is not for sale. Remove it from the cart.");
            BigDecimal q = l.qty();
            if (q == null || q.signum() <= 0) throw new PosException("Enter the quantity of " + p.name + ".");
            if (q.stripTrailingZeros().scale() > (p.allowDecimal ? 3 : 0)) throw new PosException(p.name + (p.allowDecimal ? ": use at most 3 decimals." : " is sold in whole " + p.unit + " only."));
            if (q.compareTo(new BigDecimal("999999")) > 0) throw new PosException("Check the quantity of " + p.name + ".");
            PosSaleLine s = new PosSaleLine();
            s.itemId = p.id; s.code = p.code; s.name = p.name; s.unit = p.unit; s.qty = q.setScale(3, RoundingMode.HALF_UP); s.price = p.priceFor(contractor); s.vatExempt = p.vatExempt;
            BigDecimal gross = r2(s.qty.multiply(s.price));
            s.discount = peso(l.discount(), "A discount");
            if (s.discount.compareTo(gross) > 0) throw new PosException("The discount on " + p.name + " is more than its price.");
            s.amount = gross.subtract(s.discount);
            subtotal = subtotal.add(gross); lineDiscounts = lineDiscounts.add(s.discount); lineTotal = lineTotal.add(s.amount);
            out.add(s);
        }
        BigDecimal orderDiscount = peso(c.discount(), "The discount");
        if (orderDiscount.compareTo(lineTotal) >= 0 && orderDiscount.signum() > 0 || lineTotal.signum() <= 0) throw new PosException("The total must be more than zero.");
        BigDecimal total = lineTotal.subtract(orderDiscount), discount = lineDiscounts.add(orderDiscount);
        if (c.expectedTotal() == null || c.expectedTotal().compareTo(total) != 0)
            throw new PosException("Prices have changed: the total is now ₱" + new PosFmt().m(total) + ". Refresh the page, then check the cart.");
        if (discount.multiply(HUNDRED).compareTo(subtotal.multiply(store.maxDiscount)) > 0 && approvedBy == null)
            throw new PosException("A discount above " + PosStockService.plain(store.maxDiscount) + "% needs a supervisor.", true);
        share(out, orderDiscount, lineTotal);

        // ---- payments
        BigDecimal cash = BigDecimal.ZERO, other = BigDecimal.ZERO, account = BigDecimal.ZERO;
        List<PosPayment> pays = new ArrayList<>();
        for (Pay p : c.payments() == null ? List.<Pay>of() : c.payments()) {
            BigDecimal a = peso(p.amount(), "A payment");
            if (a.signum() == 0) continue;
            if (!PosMethod.known(p.method())) throw new PosException("Choose how the customer pays.");
            if (PosMethod.CASH.equals(p.method())) { cash = cash.add(a); continue; }
            if (PosMethod.ACCOUNT.equals(p.method())) { account = account.add(a); continue; }
            if (PosFmt.blank(p.reference())) throw new PosException("Enter the reference number of the " + PosMethod.label(p.method()) + " payment.");
            other = other.add(a); pays.add(payment(shift.id, p.method(), a, p.reference()));
        }
        BigDecimal notCash = other.add(account);
        if (notCash.compareTo(total) > 0) throw new PosException("Only cash can be more than the total.");
        BigDecimal due = total.subtract(notCash);
        if (cash.compareTo(due) < 0) throw new PosException("The payment is short by ₱" + new PosFmt().m(due.subtract(cash)) + ".");
        if (account.signum() > 0) {
            if (customer == null) throw new PosException("Choose the customer to charge this to.");
            if (customer.balance.add(account).compareTo(customer.creditLimit) > 0)
                throw new PosException(customer.name + " can only charge ₱" + new PosFmt().m(customer.getAvailable()) + " more. A supervisor can raise the limit in Customers.");
            customer.balance = customer.balance.add(account); customers.save(customer);
            pays.add(payment(shift.id, PosMethod.ACCOUNT, account, null));
        }
        if (due.signum() > 0) pays.add(payment(shift.id, PosMethod.CASH, due, null));

        // ---- the sale
        PosSale s = new PosSale();
        s.number = nextReceipt(store); s.clientKey = c.key(); s.storeId = store.id; s.shiftId = shift.id; s.cashierName = by(user);
        if (customer != null) { s.customerId = customer.id; s.customerName = customer.name; s.customerTin = customer.tin; s.customerAddress = customer.address; s.contractor = contractor; }
        s.subtotal = r2(subtotal); s.discount = r2(discount); s.total = r2(total);
        if (discount.signum() > 0) { s.discountReason = PosFmt.cut(c.discountReason(), 30); s.discountRef = PosFmt.cut(c.discountRef(), 80); s.approvedBy = approvedBy; }
        BigDecimal exempt = BigDecimal.ZERO;
        for (PosSaleLine l : out) if (l.vatExempt || !store.isVat()) exempt = exempt.add(l.amount);
        s.exempt = r2(exempt); s.vat = r2(vatIn(total.subtract(exempt))); s.vatable = r2(total.subtract(exempt).subtract(s.vat));
        s.tendered = r2(cash); s.changeDue = r2(cash.subtract(due)); s.onAccount = r2(account);
        s.note = PosFmt.cut(c.note(), 300); s.invoiceNo = PosFmt.cut(c.invoiceNo(), 40);
        sales.save(s);

        Map<Long, PosStock> st = stock.lock(store.id, ids, false);
        for (PosSaleLine l : out) {
            PosStock k = st.get(l.itemId);
            if (k == null) throw new PosException(l.name + ": none in the store.");
            l.unitCost = stock.move(k, l.name, l.qty.negate(), null, "SALE", s.number, null, by(user));
            l.saleId = s.id; lines.save(l);
            s.cost = s.cost.add(r2(l.unitCost.multiply(l.qty)));
        }
        sales.save(s);
        for (PosPayment p : pays) { p.saleId = s.id; payments.save(p); }
        if (c.holdId() != null) holds.findById(c.holdId()).filter(h -> h.storeId.equals(store.id)).ifPresent(holds::delete);
        return s;
    }

    /** Shares a discount on the whole sale over the lines, so returns and VAT use what was really paid. */
    static void share(List<PosSaleLine> out, BigDecimal discount, BigDecimal lineTotal) {
        if (discount.signum() == 0) return;
        BigDecimal left = discount;
        for (PosSaleLine l : out) {
            BigDecimal d = l.amount.multiply(discount).divide(lineTotal, 2, RoundingMode.DOWN);
            l.amount = l.amount.subtract(d); left = left.subtract(d);
        }
        BigDecimal cent = new BigDecimal("0.01");
        while (left.signum() > 0) for (PosSaleLine l : out) if (left.signum() > 0 && l.amount.compareTo(cent) >= 0) { l.amount = l.amount.subtract(cent); left = left.subtract(cent); }
    }

    private static PosPayment payment(Long shiftId, String method, BigDecimal amount, String ref) {
        PosPayment p = new PosPayment(); p.shiftId = shiftId; p.method = method; p.amount = r2(amount); p.reference = PosFmt.cut(ref, 80); return p;
    }

    /** Cancels a whole sale while its shift is still open: stock, payments and the customer's balance go back. */
    @Transactional
    public PosSale voidSale(User user, Long saleId, String reason, String approvedBy) {
        if (approvedBy == null) throw new PosException("Voiding a sale needs a supervisor.", true);
        if (PosFmt.blank(reason)) throw new PosException("Enter why the sale is voided.");
        Long shiftId = sales.shiftOf(saleId).orElseThrow(() -> new PosException("That sale no longer exists."));
        PosShift shift = shifts.lock(shiftId).orElseThrow();
        if (!shift.isOpen()) throw new PosException("The shift of this sale is already closed. Use a return instead.");
        PosSale s = sales.lock(saleId).orElseThrow();
        if (s.isVoided()) throw new PosException(s.number + " is already void.");
        if (s.returned.signum() > 0) throw new PosException(s.number + " already has a return, so it can't be voided. Return the rest instead.");
        stores.lock(s.storeId);
        if (s.onAccount.signum() > 0) {
            PosCustomer c = customers.lock(s.customerId).orElseThrow();
            if (c.balance.compareTo(s.onAccount) < 0) throw new PosException(c.name + " has already paid for this sale. Use a return instead.");
            c.balance = c.balance.subtract(s.onAccount); customers.save(c);
        }
        List<PosSaleLine> ls = lines.findBySaleIdOrderByIdAsc(s.id);
        Map<Long, PosStock> st = stock.lock(s.storeId, ls.stream().map(l -> l.itemId).toList(), true);
        for (PosSaleLine l : ls) stock.move(st.get(l.itemId), l.name, l.qty, l.unitCost, "VOID", s.number, reason, by(user));
        for (PosPayment p : payments.findBySaleIdOrderByIdAsc(s.id)) { PosPayment r = payment(shift.id, p.method, p.amount.negate(), p.reference); r.saleId = s.id; payments.save(r); }
        shiftService.requireDrawer(shift, BigDecimal.ZERO);
        s.status = "VOID"; s.voidReason = PosFmt.cut(reason, 200); s.voidedBy = approvedBy;
        return sales.save(s);
    }

    /** Takes back some or all items of a sale from any shift. What is still owed for it is cancelled first; the rest is refunded from the open shift. */
    @Transactional
    public PosReturn returnItems(User user, Long saleId, Map<Long, BigDecimal> qtyByLine, boolean restock, String method, String reference, String reason, String approvedBy) {
        if (approvedBy == null) throw new PosException("A return needs a supervisor.", true);
        if (PosFmt.blank(reason)) throw new PosException("Enter the reason for the return.");
        PosShift shift = shiftService.openFor(user);
        shiftService.requireToday(shift);
        PosSale s = sales.lock(saleId).orElseThrow(() -> new PosException("That sale no longer exists."));
        if (s.isVoided()) throw new PosException(s.number + " is void.");
        if (!s.storeId.equals(shift.storeId)) throw new PosException("Return it in the store where it was bought, so the stock stays right.");
        stores.lock(s.storeId);
        PosReturn r = new PosReturn();
        BigDecimal exempt = BigDecimal.ZERO;
        List<PosReturnLine> back = new ArrayList<>();
        for (PosSaleLine l : lines.findBySaleIdOrderByIdAsc(s.id)) {
            BigDecimal q = qtyByLine.get(l.id);
            if (q == null || q.signum() == 0) continue;
            if (q.signum() < 0 || q.stripTrailingZeros().scale() > 3) throw new PosException("Check the quantity of " + l.name + ".");
            if (q.compareTo(l.getLeft()) > 0) throw new PosException(l.name + ": only " + PosStockService.plain(l.getLeft()) + " can still be returned.");
            // the last piece takes what is left, so a full return gives back exactly what was paid
            BigDecimal amount = q.compareTo(l.getLeft()) == 0 ? l.amount.subtract(l.returnedAmount) : r2(l.amount.multiply(q).divide(l.qty, 6, RoundingMode.HALF_UP)).min(l.amount.subtract(l.returnedAmount));
            l.returnedQty = l.returnedQty.add(q); l.returnedAmount = l.returnedAmount.add(amount); lines.save(l);
            PosReturnLine x = new PosReturnLine(); x.saleLineId = l.id; x.itemId = l.itemId; x.name = l.name; x.qty = q; x.amount = amount; x.unitCost = l.unitCost;
            back.add(x);
            r.total = r.total.add(amount); r.cost = r.cost.add(r2(l.unitCost.multiply(q)));
            if (l.vatExempt || s.vat.signum() == 0) exempt = exempt.add(amount);
        }
        if (back.isEmpty()) throw new PosException("Enter the quantity returned.");
        r.vat = r2(vatIn(r.total.subtract(exempt)));
        r.number = numbers.nextNumber("pos_return", "RT"); r.saleId = s.id; r.storeId = s.storeId; r.shiftId = shift.id; r.restocked = restock;
        r.reason = PosFmt.cut(reason, 200); r.createdBy = by(user); r.approvedBy = approvedBy;
        BigDecimal owed = s.onAccount.subtract(s.accountReturned);
        if (owed.signum() > 0) {
            PosCustomer c = customers.lock(s.customerId).orElseThrow();
            r.credited = r.total.min(owed).min(c.balance.max(BigDecimal.ZERO));
            c.balance = c.balance.subtract(r.credited); customers.save(c);
            s.accountReturned = s.accountReturned.add(r.credited);
        }
        returns.save(r);
        BigDecimal refund = r.total.subtract(r.credited);
        if (r.credited.signum() > 0) { PosPayment p = payment(shift.id, PosMethod.ACCOUNT, r.credited.negate(), null); p.returnId = r.id; payments.save(p); }
        if (refund.signum() > 0) {
            if (!PosMethod.known(method) || PosMethod.ACCOUNT.equals(method)) throw new PosException("Choose how the refund is given.");
            if (PosMethod.CASH.equals(method)) shiftService.requireDrawer(shift, refund);
            else if (PosFmt.blank(reference)) throw new PosException("Enter the reference number of the refund.");
            PosPayment p = payment(shift.id, method, refund.negate(), reference); p.returnId = r.id; payments.save(p);
        }
        for (PosReturnLine x : back) { x.returnId = r.id; returnLines.save(x); }
        if (restock) {
            Map<Long, PosStock> st = stock.lock(s.storeId, back.stream().map(x -> x.itemId).toList(), true);
            for (PosReturnLine x : back) stock.move(st.get(x.itemId), x.name, x.qty, x.unitCost, "RETURN", r.number, "From " + s.number, by(user));
        }
        s.returned = s.returned.add(r.total); sales.save(s);
        return r;
    }

    /** Payment of what a customer owes; goes into the open shift. */
    @Transactional
    public PosCollection collect(User user, Long customerId, BigDecimal amount, String method, String reference) {
        PosShift shift = shiftService.openFor(user);
        shiftService.requireToday(shift);
        BigDecimal a = peso(amount, "The payment");
        if (a.signum() == 0) throw new PosException("Enter the amount received.");
        if (!PosMethod.known(method) || PosMethod.ACCOUNT.equals(method)) throw new PosException("Choose how the customer pays.");
        if (!PosMethod.CASH.equals(method) && PosFmt.blank(reference)) throw new PosException("Enter the reference number of the payment.");
        PosCustomer c = customers.lock(customerId).orElseThrow(() -> new PosException("That customer no longer exists."));
        if (a.compareTo(c.balance) > 0) throw new PosException(c.name + " owes only ₱" + new PosFmt().m(c.balance) + ".");
        c.balance = c.balance.subtract(a); customers.save(c);
        PosCollection x = new PosCollection();
        x.number = numbers.nextNumber("pos_collection", "SCR"); x.customerId = c.id; x.shiftId = shift.id; x.method = method; x.amount = a;
        x.reference = PosFmt.cut(reference, 80); x.receivedBy = by(user); x.balanceAfter = c.balance;
        collections.save(x);
        PosPayment p = payment(shift.id, method, a, reference); p.collectionId = x.id; payments.save(p);
        return x;
    }
}
