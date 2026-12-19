package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.accounting.Acct;
import com.asmsi.admin_system.accounting.BankAccountRepository;
import com.asmsi.admin_system.accounting.JournalEntry;
import com.asmsi.admin_system.accounting.JournalLine;
import com.asmsi.admin_system.accounting.Ledger;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.inventory.InventoryService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opening and closing the drawer. Closing posts one journal entry for the whole shift:
 * <pre>
 *  Dr Cash, Dr E-wallet and card collections, Dr Receivable from store customers    Cr Store sales, Cr Output VAT
 *  Dr Cost of store sales (and Inventory losses for damaged returns)                Cr Inventory
 *  Dr Expenses paid from the drawer                                                 Cr Cash
 *  Dr/Cr Store cash over and short                                                  Cr/Dr Cash
 * </pre>
 */
@Service
public class PosShiftService {
    private final PosShiftRepository shifts;
    private final PosStoreRepository stores;
    private final PosSaleRepository sales;
    private final PosPaymentRepository payments;
    private final PosReturnRepository returns;
    private final PosCashMoveRepository cashMoves;
    private final BankAccountRepository banks;
    private final Ledger ledger;
    private final InventoryService numbers;

    public PosShiftService(PosShiftRepository shifts, PosStoreRepository stores, PosSaleRepository sales, PosPaymentRepository payments, PosReturnRepository returns,
                           PosCashMoveRepository cashMoves, BankAccountRepository banks, Ledger ledger, InventoryService numbers) {
        this.shifts = shifts; this.stores = stores; this.sales = sales; this.payments = payments; this.returns = returns;
        this.cashMoves = cashMoves; this.banks = banks; this.ledger = ledger; this.numbers = numbers;
    }

    public static final int[] BILLS = {1000, 500, 200, 100, 50, 20, 10, 5, 1};

    public Optional<PosShift> current(User u) { return shifts.findFirstByCashierIdAndStatus(u.getId(), "OPEN"); }

    /** The person's open shift, locked so it can't be closed in the middle of a sale. */
    PosShift openFor(User u) {
        List<Long> ids = shifts.openIds(u.getId());
        if (ids.isEmpty()) throw new PosException("Open your shift first.");
        PosShift s = shifts.lock(ids.get(0)).orElseThrow();
        if (!s.isOpen()) throw new PosException("Your shift was just closed. Open a new one.");
        return s;
    }
    /** One shift covers one day, so sales and VAT stay on the right date. */
    void requireToday(PosShift s) { if (s.openedAt.toLocalDate().isBefore(LocalDate.now())) throw new PosException("This shift is from " + s.openedAt.toLocalDate() + ". Close it, then open a new one for today."); }
    void requireDrawer(PosShift s, BigDecimal out) { if (summary(s).expected().subtract(out).signum() < 0) throw new PosException("There is not enough cash in the drawer for this."); }

    @Transactional
    public PosShift open(User u, Long storeId, BigDecimal cash) {
        if (cash == null || cash.signum() < 0) throw new PosException("Enter the cash in the drawer (0 if none).");
        PosStore store = stores.lock(storeId == null ? -1L : storeId).filter(s -> s.active).orElseThrow(() -> new PosException("Choose the store."));
        if (!shifts.openIds(u.getId()).isEmpty()) throw new PosException("You already have an open shift.");
        PosShift s = new PosShift();
        s.number = numbers.nextNumber("pos_shift", "SH"); s.storeId = store.id; s.cashierId = u.getId(); s.cashierName = PosApprovalService.nameOf(u); s.openingCash = PosFmt.r2(cash);
        return shifts.save(s);
    }

    @Transactional
    public PosCashMove cashMove(User u, String kind, BigDecimal amount, String reason, Long accountId, String approvedBy) {
        if (kind == null || !List.of("IN", "OUT", "EXPENSE").contains(kind)) throw new PosException("Choose what the cash is for.");
        if (!"IN".equals(kind) && approvedBy == null) throw new PosException("Taking cash out needs a supervisor.", true);
        PosShift s = openFor(u);
        requireToday(s);
        BigDecimal a = amount == null ? BigDecimal.ZERO : PosFmt.r2(amount);
        if (a.signum() <= 0) throw new PosException("Enter the amount.");
        if (PosFmt.blank(reason)) throw new PosException("Enter what it is for.");
        if ("EXPENSE".equals(kind) && accountId == null) throw new PosException("Choose the kind of expense.");
        if (!"IN".equals(kind)) requireDrawer(s, a);
        PosCashMove m = new PosCashMove();
        m.shiftId = s.id; m.kind = kind; m.amount = a; m.reason = PosFmt.cut(reason, 200); m.accountId = "EXPENSE".equals(kind) ? accountId : null; m.approvedBy = approvedBy; m.createdBy = PosApprovalService.nameOf(u);
        return cashMoves.save(m);
    }

    /** X reading (open shift) or Z reading (closed shift). */
    public record Summary(int count, int voids, BigDecimal voided, BigDecimal gross, BigDecimal discounts, BigDecimal sales, BigDecimal returned, BigDecimal vat, BigDecimal exempt,
                          BigDecimal cost, BigDecimal restocked, BigDecimal damaged, Map<String, BigDecimal> byMethod, Map<String, BigDecimal> collected,
                          BigDecimal cashIn, BigDecimal cashOut, BigDecimal expenses, BigDecimal expected, String firstNo, String lastNo) {
        public BigDecimal net() { return sales.subtract(returned); }
        public BigDecimal method(String m) { return byMethod.getOrDefault(m, BigDecimal.ZERO); }
        public BigDecimal collections() { return collected.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add); }
    }

    public Summary summary(PosShift s) {
        int n = 0, voids = 0;
        BigDecimal z = BigDecimal.ZERO, gross = z, disc = z, total = z, vat = z, exempt = z, cost = z, voided = z;
        String first = null, last = null;
        for (PosSale x : sales.findByShiftIdOrderByIdDesc(s.id)) {
            if (last == null) last = x.number;
            first = x.number;
            if (x.isVoided()) { voids++; voided = voided.add(x.total); continue; }
            n++; gross = gross.add(x.subtotal); disc = disc.add(x.discount); total = total.add(x.total); vat = vat.add(x.vat); exempt = exempt.add(x.exempt); cost = cost.add(x.cost);
        }
        BigDecimal ret = z, restocked = z, damaged = z;
        for (PosReturn r : returns.findByShiftIdOrderByIdAsc(s.id)) { ret = ret.add(r.total); vat = vat.subtract(r.vat); if (r.restocked) restocked = restocked.add(r.cost); else damaged = damaged.add(r.cost); }
        Map<String, BigDecimal> by = map(payments.byMethod(s.id)), col = map(payments.collectedByMethod(s.id));
        BigDecimal in = z, out = z, exp = z;
        for (PosCashMove m : cashMoves.findByShiftIdOrderByIdAsc(s.id)) switch (m.kind) { case "IN" -> in = in.add(m.amount); case "OUT" -> out = out.add(m.amount); default -> exp = exp.add(m.amount); }
        BigDecimal expected = s.openingCash.add(by.getOrDefault(PosMethod.CASH, z)).add(in).subtract(out).subtract(exp);
        return new Summary(n, voids, voided, gross, disc, total, ret, vat, exempt, cost, restocked, damaged, by, col, in, out, exp, expected, first, last);
    }
    private static Map<String, BigDecimal> map(List<Object[]> rows) {
        Map<String, BigDecimal> m = new HashMap<>(), out = new LinkedHashMap<>();
        for (Object[] r : rows) m.put((String) r[0], (BigDecimal) r[1]);
        for (String k : PosMethod.all().keySet()) if (m.containsKey(k) && m.get(k).signum() != 0) out.put(k, m.get(k));
        return out;
    }

    @Transactional
    public PosShift close(User u, boolean supervisor, Long shiftId, BigDecimal counted, String denominations, String note) {
        PosShift s = shifts.lock(shiftId).orElseThrow(() -> new PosException("That shift no longer exists."));
        if (!s.isOpen()) throw new PosException(s.number + " is already closed.");
        if (!supervisor && !s.cashierId.equals(u.getId())) throw new PosException("Only a supervisor can close someone else's shift.");
        if (counted == null || counted.signum() < 0) throw new PosException("Count the cash in the drawer first.");
        PosStore store = stores.findById(s.storeId).orElseThrow();
        Summary x = summary(s);
        s.countedCash = PosFmt.r2(counted); s.expectedCash = PosFmt.r2(x.expected()); s.denominations = PosFmt.cut(denominations, 300); s.note = PosFmt.cut(note, 300);
        s.status = "CLOSED"; s.closedAt = LocalDateTime.now(); s.closedBy = PosApprovalService.nameOf(u);

        String memo = store.name + " · shift " + s.number + " · " + s.cashierName;
        Long cash = bank(store.cashBankId), other = bank(store.otherBankId), ar = ledger.id(Acct.AR_STORE), inv = ledger.id(Acct.INVENTORY);
        List<JournalLine> l = new ArrayList<>();
        BigDecimal zero = BigDecimal.ZERO, nonCash = zero;
        for (var e : x.byMethod().entrySet()) if (!PosMethod.CASH.equals(e.getKey()) && !PosMethod.ACCOUNT.equals(e.getKey())) nonCash = nonCash.add(e.getValue());
        add(l, cash, x.method(PosMethod.CASH), "Cash received · " + memo, null);
        add(l, other, nonCash, "E-wallet, card, bank and cheque payments · " + memo, null);
        add(l, ar, x.method(PosMethod.ACCOUNT).subtract(x.collections()), "Store customers' accounts · " + memo, null);
        add(l, ledger.id(Acct.STORE_SALES), x.net().subtract(x.vat()).negate(), "Store sales · " + memo, store.officeId);
        add(l, ledger.id(Acct.OUTPUT_VAT), x.vat().negate(), "Output VAT · " + memo, null);
        add(l, ledger.id(Acct.STORE_COST), x.cost().subtract(x.restocked()).subtract(x.damaged()), "Cost of items sold · " + memo, store.officeId);
        add(l, ledger.id(Acct.INVENTORY_LOSSES), x.damaged(), "Damaged returns · " + memo, store.officeId);
        add(l, inv, x.restocked().subtract(x.cost()), "Items sold less returns · " + memo, null);
        for (PosCashMove m : cashMoves.findByShiftIdOrderByIdAsc(s.id)) if ("EXPENSE".equals(m.kind)) {
            add(l, m.accountId, m.amount, m.reason + " · " + memo, store.officeId);
            add(l, cash, m.amount.negate(), m.reason + " · " + memo, null);
        }
        BigDecimal diff = s.getDifference();
        add(l, cash, diff, (diff.signum() < 0 ? "Cash short · " : "Cash over · ") + memo, null);
        add(l, ledger.id(Acct.STORE_OVER_SHORT), diff.negate(), (diff.signum() < 0 ? "Cash short · " : "Cash over · ") + memo, store.officeId);
        if (!l.isEmpty()) {
            JournalEntry e;
            try { e = ledger.post(s.openedAt.toLocalDate(), "Store sales · " + memo, "POS_SHIFT", s.id, s.number, l, s.closedBy); }
            catch (IllegalStateException | IllegalArgumentException ex) { throw new PosException(ex.getMessage()); }
            s.journalNo = e.number;
        }
        return shifts.save(s);
    }

    private Long bank(Long id) { return banks.findById(id).orElseThrow(() -> new PosException("Set the store's money accounts in Store POS › Settings.")).accountId; }
    /** Positive = debit, negative = credit. */
    private static void add(List<JournalLine> l, Long account, BigDecimal v, String memo, Long office) {
        if (v == null || v.signum() == 0) return;
        String m = memo.length() > 300 ? memo.substring(0, 300) : memo;
        l.add((v.signum() > 0 ? JournalLine.dr(account, v, m) : JournalLine.cr(account, v.negate(), m)).office(office));
    }
}
