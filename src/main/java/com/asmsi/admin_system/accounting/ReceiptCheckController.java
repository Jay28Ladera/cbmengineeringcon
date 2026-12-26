package com.asmsi.admin_system.accounting;

import com.asmsi.admin_system.inventory.Lookups;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Accounting › Missing Receipts: money paid or received in a month that has no receipt or proof attached yet. */
@Controller
@RequestMapping("/Accounting/Receipts")
public class ReceiptCheckController {

    /** One document without a receipt. */
    public record Doc(String number, LocalDate date, String party, String what, BigDecimal amount, String href) {}

    /** A kind of document: how many there are in the month, and the ones still missing a receipt. */
    public record Group(String key, String label, String hint, int total, List<Doc> missing) {
        public int getHave() { return total - missing.size(); }
        public int getPct() { return total == 0 ? 100 : (int) Math.floor(100.0 * getHave() / total); }
    }

    private final EntityManager em;
    private final Lookups lookups;

    public ReceiptCheckController(EntityManager em, Lookups lookups) { this.em = em; this.lookups = lookups; }

    @GetMapping
    @Transactional(readOnly = true)
    public String page(@RequestParam(required = false) String month, @RequestParam(required = false) String kind, Model model) {
        YearMonth ym;
        try { ym = month == null || month.isBlank() ? YearMonth.now() : YearMonth.parse(month.trim()); }
        catch (DateTimeParseException e) { ym = YearMonth.now(); }
        LocalDate a = ym.atDay(1), b = ym.atEndOfMonth();
        Map<Long, String> suppliers = new HashMap<>();
        lookups.supplierMap().forEach((id, s) -> suppliers.put(id, s.name));
        var jobs = lookups.jobMap();

        List<Group> groups = new ArrayList<>();

        List<Doc> m = new ArrayList<>(); int total = 0;
        for (Object[] r : rows("select x, (select count(f) from Attachment f where f.ownerType = 'PETTY' and f.ownerId = x.id) from PettyCashVoucher x"
                + " where x.status = 'POSTED' and x.voucherDate between :a and :b order by x.voucherDate desc, x.id desc", a, b)) {
            PettyCashVoucher v = (PettyCashVoucher) r[0]; total++;
            if (none(r[1])) m.add(new Doc(v.number, v.voucherDate, v.payee, v.description + (v.receiptNo != null ? " · OR " + v.receiptNo : ""), v.amount, "/Files/PETTY/" + v.id));
        }
        groups.add(new Group("PETTY", "Petty cash vouchers", "Official receipt or signed acknowledgment of each cash payment.", total, m));

        m = new ArrayList<>(); total = 0;
        for (Object[] r : rows("select x, (select count(f) from Attachment f where f.ownerType = 'VOUCHER' and f.ownerId = x.id) from PaymentVoucher x"
                + " where x.status = 'RELEASED' and x.voucherDate between :a and :b order by x.voucherDate desc, x.id desc", a, b)) {
            PaymentVoucher v = (PaymentVoucher) r[0]; total++;
            if (none(r[1])) m.add(new Doc(v.number, v.voucherDate, suppliers.getOrDefault(v.supplierId, ""), v.particulars, v.net, "/Accounting/Payments/" + v.id + "#files"));
        }
        groups.add(new Group("VOUCHER", "Supplier payments (released)", "The supplier's official receipt and the signed 2307 for tax withheld.", total, m));

        m = new ArrayList<>(); total = 0;
        for (Object[] r : rows("select x, (select count(f) from Attachment f where f.ownerType = 'BILL' and f.ownerId = x.id) from Bill x"
                + " where x.status <> 'VOID' and x.billDate between :a and :b order by x.billDate desc, x.id desc", a, b)) {
            Bill x = (Bill) r[0]; total++;
            if (none(r[1])) m.add(new Doc(x.number, x.billDate, suppliers.getOrDefault(x.supplierId, ""), x.invoiceNo != null ? "Invoice " + x.invoiceNo : x.memo, x.gross, "/Accounting/Payables/" + x.id + "#files"));
        }
        groups.add(new Group("BILL", "Supplier bills", "The supplier's invoice or delivery receipt.", total, m));

        m = new ArrayList<>(); total = 0;
        for (Object[] r : rows("select x, (select count(f) from Attachment f where f.ownerType = 'ADVANCE' and f.ownerId = x.id) from CashAdvance x"
                + " where x.status = 'LIQUIDATED' and x.advanceDate between :a and :b order by x.advanceDate desc, x.id desc", a, b)) {
            CashAdvance x = (CashAdvance) r[0]; total++;
            if (none(r[1])) m.add(new Doc(x.number, x.advanceDate, x.employeeName, x.purpose, x.spent, "/Accounting/PettyCash/advance/" + x.id + "#files"));
        }
        groups.add(new Group("ADVANCE", "Liquidated cash advances", "The receipts the employee turned in when liquidating.", total, m));

        m = new ArrayList<>(); total = 0;
        for (Object[] r : rows("select x, (select count(f) from Attachment f where f.ownerType = 'COLLECTION' and f.ownerId = x.id) from ClientCollection x"
                + " where x.status = 'POSTED' and x.receivedDate between :a and :b order by x.receivedDate desc, x.id desc", a, b)) {
            ClientCollection x = (ClientCollection) r[0]; total++;
            var j = jobs.get(x.jobOrderId);
            if (none(r[1])) m.add(new Doc(x.number, x.receivedDate, j == null ? "" : j.label(), x.method + (x.chequeNo != null ? " " + x.chequeNo : ""), x.cash, "/Accounting/Collections/" + x.id + "#files"));
        }
        groups.add(new Group("COLLECTION", "Client collections", "Our official receipt issued, the deposit slip or cheque copy, and the client's 2307.", total, m));

        int all = groups.stream().mapToInt(Group::total).sum();
        int missing = groups.stream().mapToInt(g -> g.missing().size()).sum();
        String k = kind == null ? "" : kind.trim().toUpperCase(Locale.ROOT);
        model.addAttribute("groups", k.isEmpty() ? groups : groups.stream().filter(g -> g.key().equals(k)).toList());
        model.addAttribute("allGroups", groups);
        model.addAttribute("kind", k);
        model.addAttribute("month", ym.toString());
        model.addAttribute("monthLabel", ym.getMonth().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + " " + ym.getYear());
        model.addAttribute("allCount", all);
        model.addAttribute("missingCount", missing);
        model.addAttribute("pct", all == 0 ? 100 : (int) Math.floor(100.0 * (all - missing) / all));
        model.addAttribute("activePage", "acc-receipts");
        return "acc-receipts";
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> rows(String jpql, LocalDate a, LocalDate b) {
        return em.createQuery(jpql).setParameter("a", a).setParameter("b", b).setMaxResults(500).getResultList();
    }

    private static boolean none(Object count) { return count == null || ((Number) count).longValue() == 0; }
}
