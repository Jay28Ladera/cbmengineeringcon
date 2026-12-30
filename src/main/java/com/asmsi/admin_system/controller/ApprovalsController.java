package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.Quotation;
import com.asmsi.admin_system.entity.QuotationSignoff;
import com.asmsi.admin_system.repository.QuotationRepository;
import com.asmsi.admin_system.repository.QuotationSignoffRepository;
import com.asmsi.admin_system.service.AuthUtil;
import com.asmsi.admin_system.service.QuoteWorkflowService;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.*;

/**
 * The approver's inbox (e.g. the CEO): every quotation waiting for approval, with its total, cost and margin,
 * approved or returned from here. Below it, what this approver decided recently.
 */
@Controller
public class ApprovalsController {

    private final QuotationRepository quotations;
    private final QuotationSignoffRepository signoffs;
    private final QuoteWorkflowService workflow;
    private final AuthUtil auth;
    private final com.asmsi.admin_system.inventory.CanvassApprovalService canvassApprovals;
    private final com.asmsi.admin_system.inventory.CanvassRepository canvasses;
    private final com.asmsi.admin_system.inventory.PurchasingService purchasing;
    private final com.asmsi.admin_system.inventory.Lookups lookups;
    private final com.asmsi.admin_system.inventory.CanvassSheet canvassSheet;
    private final com.asmsi.admin_system.repository.UserSignatureRepository userSignatures;
    private final com.asmsi.admin_system.accounting.VoucherService voucherService;
    private final com.asmsi.admin_system.accounting.PaymentVoucherRepository vouchers;
    private final com.asmsi.admin_system.accounting.VoucherLineRepository voucherLines;
    private final com.asmsi.admin_system.accounting.BillRepository bills;
    private final com.asmsi.admin_system.accounting.BankAccountRepository banks;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.VoucherSheet voucherSheet;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.ClientBillingService billingService;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.ClientBillingRepository clientBillings;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.BillingSheet billingSheet;

    public ApprovalsController(QuotationRepository quotations, QuotationSignoffRepository signoffs, QuoteWorkflowService workflow, AuthUtil auth,
                               com.asmsi.admin_system.inventory.CanvassApprovalService canvassApprovals,
                               com.asmsi.admin_system.inventory.CanvassRepository canvasses,
                               com.asmsi.admin_system.inventory.PurchasingService purchasing,
                               com.asmsi.admin_system.inventory.Lookups lookups,
                               com.asmsi.admin_system.inventory.CanvassSheet canvassSheet,
                               com.asmsi.admin_system.repository.UserSignatureRepository userSignatures,
                               com.asmsi.admin_system.accounting.VoucherService voucherService,
                               com.asmsi.admin_system.accounting.PaymentVoucherRepository vouchers,
                               com.asmsi.admin_system.accounting.VoucherLineRepository voucherLines,
                               com.asmsi.admin_system.accounting.BillRepository bills,
                               com.asmsi.admin_system.accounting.BankAccountRepository banks) {
        this.quotations = quotations; this.signoffs = signoffs; this.workflow = workflow; this.auth = auth;
        this.canvassApprovals = canvassApprovals; this.canvasses = canvasses; this.purchasing = purchasing; this.lookups = lookups;
        this.canvassSheet = canvassSheet; this.userSignatures = userSignatures;
        this.voucherService = voucherService; this.vouchers = vouchers; this.voucherLines = voucherLines; this.bills = bills; this.banks = banks;
    }

    /** A client billing waiting for approval, with where the job stands. */
    public record BillingPending(com.asmsi.admin_system.accounting.ClientBilling billing, String job,
                                 com.asmsi.admin_system.accounting.JobContract contract,
                                 com.asmsi.admin_system.accounting.ClientBillingService.Summary summary) {}

    /** A payment voucher waiting for approval, with the bills it pays. */
    public record VoucherPending(com.asmsi.admin_system.accounting.PaymentVoucher voucher, String supplier, String bank,
                                 List<String> bills) {}

    /** A canvass waiting for this user's signature, with its comparison grid. */
    public record CanvassPending(com.asmsi.admin_system.inventory.Canvass canvass, com.asmsi.admin_system.inventory.CanvassSignoff signoff,
                                 String step, String stepLabel, String stepRole, com.asmsi.admin_system.inventory.PurchasingService.Grid grid,
                                 String jobLabel) {}

    /** checkOnly: this person checks it (Operations Manager); the General Manager approves it after. */
    public record Pending(Quotation quotation, QuotationSignoff signoff, String submitterEmail, boolean checkOnly) {}
    public record Recent(Quotation quotation, QuotationSignoff signoff) {}

    /** Material requests, overtime and leave: counted here, decided on their own pages. */
    public record Elsewhere(String label, String icon, long count, String path) {}
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.FlowService flows;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.FlowAssignmentRepository flowCounts;

    @GetMapping("/Approvals")
    @Transactional(readOnly = true)
    public String approvals(Model model, RedirectAttributes redirect) {
        var me = auth.getCurrentUser();
        boolean quotes = workflow.canApprove(me);
        boolean checks = workflow.canCheck(me);
        var mySteps = flows.stepsOf(me);
        boolean clientBills = billingService.canApprove(me);
        List<Elsewhere> elsewhere = new ArrayList<>();
        Object[] wc = flowCounts.waitingCounts().get(0);
        if (mySteps.contains(com.asmsi.admin_system.service.FlowService.Step.MRF_APPROVE)) elsewhere.add(new Elsewhere("Material requests", "bi-clipboard-plus", ((Number) wc[1]).longValue(), "/MaterialRequests?show=pending"));
        if (mySteps.contains(com.asmsi.admin_system.service.FlowService.Step.OT_APPROVE)) elsewhere.add(new Elsewhere("Overtime", "bi-clock-history", ((Number) wc[2]).longValue(), "/HR/OtApprovals"));
        if (mySteps.contains(com.asmsi.admin_system.service.FlowService.Step.LEAVE_APPROVE)) elsewhere.add(new Elsewhere("Leave", "bi-calendar2-check", ((Number) wc[3]).longValue(), "/HR/Leave?show=pending"));
        if (mySteps.contains(com.asmsi.admin_system.service.FlowService.Step.MRF_FINAL)) elsewhere.add(new Elsewhere("Material requests (final)", "bi-clipboard-check", ((Number) wc[4]).longValue(), "/MaterialRequests?show=pending"));
        long loansWaiting = 0; boolean loanStep = false;
        var loanSteps = List.of(com.asmsi.admin_system.service.FlowService.Step.LOAN_PM, com.asmsi.admin_system.service.FlowService.Step.LOAN_OM, com.asmsi.admin_system.service.FlowService.Step.LOAN_CEO);
        for (int i = 0; i < 3; i++) if (mySteps.contains(loanSteps.get(i))) { loanStep = true; loansWaiting += ((Number) wc[5 + i]).longValue(); }
        if (loanStep) elsewhere.add(new Elsewhere("Loans and cash advances", "bi-wallet2", loansWaiting, "/HR/Loans"));
        boolean billRequests = mySteps.contains(com.asmsi.admin_system.service.FlowService.Step.BILLREQ_PM) || mySteps.contains(com.asmsi.admin_system.service.FlowService.Step.BILLREQ_OM);
        model.addAttribute("billRequests", requestFlow.waitingFor(mySteps, me));
        model.addAttribute("elsewhere", elsewhere);
        Set<String> steps = canvassApprovals.stepsFor(me);
        boolean pays = voucherService.canApprove(me);
        if (!quotes && !checks && steps.isEmpty() && !pays && !clientBills && !billRequests && elsewhere.isEmpty()) {
            redirect.addFlashAttribute("error", "Approvals is for the people who approve quotations, sign canvass sheets or approve payments. An administrator can set this for you in Users.");
            return "redirect:/home";
        }
        // Canvass sheets waiting for a signature this user can give
        List<CanvassPending> cv = new ArrayList<>();
        var supplierMap = lookups.supplierMap();
        if (!steps.isEmpty()) {
            var waiting = canvasses.findAwaitingSignature();
            if (!waiting.isEmpty()) {
                var jobs = lookups.jobMap();
                var cso = canvassApprovals.signoffs(waiting.stream().map(c -> c.id).toList());
                for (var c : waiting) {
                    var so = cso.get(c.id);
                    String step = canvassApprovals.pendingStep(c, so);
                    if (step == null || !steps.contains(step)) continue;
                    var j = c.jobOrderId == null ? null : jobs.get(c.jobOrderId);
                    cv.add(new CanvassPending(c, so, step, com.asmsi.admin_system.inventory.CanvassApprovalService.label(step),
                            com.asmsi.admin_system.inventory.CanvassApprovalService.roleHint(step), purchasing.grid(c), j == null ? "Warehouse stock" : j.label()));
                }
            }
        }
        model.addAttribute("canvassPending", cv);
        List<VoucherPending> vp = new ArrayList<>();
        if (pays) {
            var waiting = vouchers.findByStatusOrderByIdAsc("FOR_APPROVAL");
            if (!waiting.isEmpty()) {
                // The lines, bills and banks of all of them in three queries, not three per voucher
                Map<Long, List<com.asmsi.admin_system.accounting.VoucherLine>> lines = new HashMap<>();
                for (var l : voucherLines.findByVoucherIdIn(waiting.stream().map(v -> v.id).toList()))
                    lines.computeIfAbsent(l.voucherId, k -> new ArrayList<>()).add(l);
                lines.values().forEach(ls -> ls.sort(Comparator.comparing(l -> l.id)));
                Set<Long> billIds = new HashSet<>(), bankIds = new HashSet<>();
                lines.values().forEach(ls -> ls.forEach(l -> { if (l.billId != null) billIds.add(l.billId); }));
                waiting.forEach(v -> { if (v.bankId != null) bankIds.add(v.bankId); });
                Map<Long, com.asmsi.admin_system.accounting.Bill> billMap = new HashMap<>();
                if (!billIds.isEmpty()) bills.findAllById(billIds).forEach(b -> billMap.put(b.id, b));
                Map<Long, com.asmsi.admin_system.accounting.BankAccount> bankMap = new HashMap<>();
                if (!bankIds.isEmpty()) banks.findAllById(bankIds).forEach(b -> bankMap.put(b.id, b));
                for (var v : waiting) {
                    List<String> bl = new ArrayList<>();
                    for (var l : lines.getOrDefault(v.id, List.of())) {
                        var b = billMap.get(l.billId);
                        if (b != null) bl.add(b.number + (b.invoiceNo != null ? " (inv " + b.invoiceNo + ")" : "") + " · ₱" + String.format("%,.2f", l.gross));
                    }
                    var s0 = supplierMap.get(v.supplierId);
                    var bk = v.bankId == null ? null : bankMap.get(v.bankId);
                    vp.add(new VoucherPending(v, s0 == null ? "" : s0.name, bk == null ? "" : bk.getLabel(), bl));
                }
            }
        }
        model.addAttribute("voucherPending", vp);
        List<BillingPending> bp = new ArrayList<>();
        if (clientBills) {
            var waiting = clientBillings.findByStatusOrderByIdAsc("FOR_APPROVAL");
            if (!waiting.isEmpty()) {
                // summaries of all their jobs in three queries, not three per billing
                var sums = billingService.summaries(waiting.stream().map(b -> b.jobOrderId).collect(java.util.stream.Collectors.toSet()));
                var jobs = lookups.jobMap();
                for (var b : waiting) {
                    var j = jobs.get(b.jobOrderId);
                    bp.add(new BillingPending(b, j != null ? j.label() : billingService.jobLabel(b.jobOrderId), billingService.contract(b.jobOrderId), sums.get(b.jobOrderId)));
                }
            }
        }
        model.addAttribute("billingPending", bp);
        model.addAttribute("isPaymentApprover", pays);
        model.addAttribute("supplierMap", supplierMap);

        // Sign-offs of the quotations waiting and of those this person decided: names and dates only. Loading every
        // sign-off with its signatures and the client's signed copy made this page slower with every quotation.
        Map<Long, QuotationSignoff> so = new HashMap<>();
        if (quotes || checks) for (Object[] r : signoffs.forApprovals(me.getId(), me.getName())) {
            QuotationSignoff s = new QuotationSignoff((Long) r[0]);
            s.submittedBy = (String) r[1]; s.submittedById = (Long) r[2]; s.submittedAt = (java.time.LocalDateTime) r[3];
            s.checkerId = (Long) r[4]; s.checkerName = (String) r[5]; s.checkedAt = (java.time.LocalDateTime) r[6];
            s.approverId = (Long) r[7]; s.approvedAt = (java.time.LocalDateTime) r[8];
            s.returnNote = (String) r[9]; s.returnedBy = (String) r[10]; s.returnedAt = (java.time.LocalDateTime) r[11];
            so.put(s.quotationId, s);
        }

        List<Pending> pending = new ArrayList<>();
        boolean checkStep = !workflow.checkers().isEmpty();
        if (quotes || checks) for (Quotation q : quotations.findWithDetailsByStatus("FOR_APPROVAL"))
        {
            QuotationSignoff s = so.getOrDefault(q.getId(), new QuotationSignoff(q.getId()));
            boolean toCheck = checkStep && s.checkedAt == null;
            if (toCheck ? !checks : !quotes) continue; // not this person's turn yet
            String sub = workflow.submitterEmail(s);
            pending.add(new Pending(q, s, sub != null && me.getEmail() != null && sub.equalsIgnoreCase(me.getEmail()) ? null : sub, toCheck && !quotes));
        }
        pending.sort(Comparator.comparing(p -> p.signoff().submittedAt == null ? java.time.LocalDateTime.MIN : p.signoff().submittedAt));

        // What I approved recently (still on record; returned ones lose their approval, so they show as returned by me)
        List<Recent> recent = new ArrayList<>();
        Comparator<QuotationSignoff> latest = Comparator.comparing((QuotationSignoff s) ->
                s.approvedAt != null ? s.approvedAt : (s.checkedAt != null ? s.checkedAt : (s.returnedAt != null ? s.returnedAt : java.time.LocalDateTime.MIN))).reversed();
        List<QuotationSignoff> mineList = new ArrayList<>();
        for (QuotationSignoff s : so.values()) {
            boolean mine = (s.approverId != null && s.approverId.equals(me.getId())) || (s.returnedBy != null && s.returnedBy.equals(me.getName()) && s.approvedAt == null);
            if (s.checkerId != null && s.checkerId.equals(me.getId())) mine = true;
            if (mine && (quotes || checks)) mineList.add(s);
        }
        mineList.sort(latest);
        // Only the latest few are shown: load those quotations, not every one this person ever decided
        // (a few spare in case one was deleted).
        if (mineList.size() > 24) mineList = mineList.subList(0, 24);
        if (!mineList.isEmpty()) for (Quotation q : quotations.findAllById(mineList.stream().map(s -> s.quotationId).toList())) recent.add(new Recent(q, so.get(q.getId())));
        recent.sort(Comparator.comparing(Recent::signoff, latest));
        if (recent.size() > 12) recent = recent.subList(0, 12);

        model.addAttribute("userId", me.getId());
        model.addAttribute("pending", pending);
        model.addAttribute("recent", recent);
        model.addAttribute("hasSignature", userSignatures.existsById(me.getId()));
        model.addAttribute("activePage", "approvals");
        return "approvals";
    }

    // ------------------------------------------------------------------ canvass sheets (here so Finance can sign without Purchasing access)

    @org.springframework.web.bind.annotation.PostMapping("/Approvals/canvass/{id}/sign")
    public String signCanvass(@org.springframework.web.bind.annotation.PathVariable Long id,
                              @org.springframework.web.bind.annotation.RequestParam(required = false) String from, RedirectAttributes redirect) {
        var c = canvasses.findById(id).orElse(null);
        if (c == null) return "redirect:/Approvals";
        try {
            String step = canvassApprovals.sign(c, auth.getCurrentUser());
            redirect.addFlashAttribute("success", "Canvass " + c.number + ": signed \"" + com.asmsi.admin_system.inventory.CanvassApprovalService.label(step) + "\"."
                    + ("NOTE".equals(step) ? " Purchase orders can now be made." : ""));
        } catch (IllegalStateException e) { redirect.addFlashAttribute("error", e.getMessage()); }
        return "canvass".equals(from) ? "redirect:/Purchasing/Canvasses/" + id : "redirect:/Approvals";
    }

    @org.springframework.web.bind.annotation.PostMapping("/Approvals/canvass/{id}/return")
    public String returnCanvass(@org.springframework.web.bind.annotation.PathVariable Long id,
                                @org.springframework.web.bind.annotation.RequestParam(required = false) String note,
                                @org.springframework.web.bind.annotation.RequestParam(required = false) String from, RedirectAttributes redirect) {
        var c = canvasses.findById(id).orElse(null);
        if (c == null) return "redirect:/Approvals";
        try {
            canvassApprovals.returnToDraft(c, auth.getCurrentUser(), note);
            redirect.addFlashAttribute("success", "Canvass " + c.number + " returned to the preparer with your note.");
        } catch (IllegalStateException e) { redirect.addFlashAttribute("error", e.getMessage()); }
        return "canvass".equals(from) ? "redirect:/Purchasing/Canvasses/" + id : "redirect:/Approvals";
    }

    @GetMapping("/Approvals/canvass/{id}/print")
    @Transactional(readOnly = true)
    public String printCanvass(@org.springframework.web.bind.annotation.PathVariable Long id, Model model) {
        var c = canvasses.findById(id).orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        canvassSheet.fill(model, c);
        return "pur-canvass-print";
    }

    // ------------------------------------------------------------------ payment vouchers

    @org.springframework.web.bind.annotation.PostMapping("/Approvals/voucher/{id}/approve")
    public String approveVoucher(@org.springframework.web.bind.annotation.PathVariable Long id,
                                 @org.springframework.web.bind.annotation.RequestParam(required = false) String from, RedirectAttributes redirect) {
        var v = vouchers.findById(id).orElse(null);
        if (v == null) return "redirect:/Approvals";
        try {
            voucherService.approve(v, auth.getCurrentUser());
            redirect.addFlashAttribute("success", "Voucher " + v.number + " approved. Finance can release the payment.");
        } catch (IllegalStateException e) { redirect.addFlashAttribute("error", e.getMessage()); }
        return "voucher".equals(from) ? "redirect:/Accounting/Payments/" + id : "redirect:/Approvals";
    }

    @org.springframework.web.bind.annotation.PostMapping("/Approvals/voucher/{id}/return")
    public String returnVoucher(@org.springframework.web.bind.annotation.PathVariable Long id,
                                @org.springframework.web.bind.annotation.RequestParam(required = false) String note,
                                @org.springframework.web.bind.annotation.RequestParam(required = false) String from, RedirectAttributes redirect) {
        var v = vouchers.findById(id).orElse(null);
        if (v == null) return "redirect:/Approvals";
        try {
            voucherService.returnToDraft(v, auth.getCurrentUser(), note);
            redirect.addFlashAttribute("success", "Voucher " + v.number + " returned to Finance with your note.");
        } catch (IllegalStateException e) { redirect.addFlashAttribute("error", e.getMessage()); }
        return "voucher".equals(from) ? "redirect:/Accounting/Payments/" + id : "redirect:/Approvals";
    }

    @GetMapping("/Approvals/voucher/{id}/print")
    @Transactional(readOnly = true)
    public String printVoucher(@org.springframework.web.bind.annotation.PathVariable Long id, Model model) {
        voucherSheet.fill(id, model);
        return "acc-voucher-print";
    }

    // ------------------------------------------------------------------ billing requests from the site

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.BillingRequestService requestFlow;

    @org.springframework.web.bind.annotation.PostMapping("/Approvals/billing-request/{id}/{action:approve|return}")
    public String decideRequest(@org.springframework.web.bind.annotation.PathVariable Long id, @org.springframework.web.bind.annotation.PathVariable String action,
                                @org.springframework.web.bind.annotation.RequestParam(required = false) String note,
                                @org.springframework.web.bind.annotation.RequestParam(required = false) String from, RedirectAttributes redirect) {
        Long job = null;
        try {
            job = requestFlow.find(id).jobOrderId;
            var me = auth.getCurrentUser();
            redirect.addFlashAttribute("success", "approve".equals(action) ? requestFlow.approve(id, me) : requestFlow.giveBack(id, note, me));
        } catch (IllegalArgumentException | IllegalStateException e) { redirect.addFlashAttribute("error", e.getMessage()); }
        return "job".equals(from) && job != null ? "redirect:/JobOrders/" + job + "#billing-request" : "redirect:/Approvals";
    }

    // ------------------------------------------------------------------ client billings

    @org.springframework.web.bind.annotation.PostMapping("/Approvals/billing/{id}/approve")
    public String approveBilling(@org.springframework.web.bind.annotation.PathVariable Long id,
                                 @org.springframework.web.bind.annotation.RequestParam(required = false) String from, RedirectAttributes redirect) {
        var b = clientBillings.findById(id).orElse(null);
        if (b == null) return "redirect:/Approvals";
        try {
            billingService.approve(b, auth.getCurrentUser());
            redirect.addFlashAttribute("success", b.getTitle() + " (" + b.number + ") approved and issued. Finance can send it to the client.");
        } catch (IllegalStateException e) { redirect.addFlashAttribute("error", e.getMessage()); }
        return "billing".equals(from) ? "redirect:/Accounting/Billing/" + id : "redirect:/Approvals";
    }

    @org.springframework.web.bind.annotation.PostMapping("/Approvals/billing/{id}/return")
    public String returnBilling(@org.springframework.web.bind.annotation.PathVariable Long id,
                                @org.springframework.web.bind.annotation.RequestParam(required = false) String note,
                                @org.springframework.web.bind.annotation.RequestParam(required = false) String from, RedirectAttributes redirect) {
        var b = clientBillings.findById(id).orElse(null);
        if (b == null) return "redirect:/Approvals";
        try {
            billingService.returnToDraft(b, auth.getCurrentUser(), note);
            redirect.addFlashAttribute("success", b.number + " returned to Finance with your note.");
        } catch (IllegalStateException e) { redirect.addFlashAttribute("error", e.getMessage()); }
        return "billing".equals(from) ? "redirect:/Accounting/Billing/" + id : "redirect:/Approvals";
    }

    @GetMapping("/Approvals/billing/{id}/print")
    @Transactional(readOnly = true)
    public String printBilling(@org.springframework.web.bind.annotation.PathVariable Long id, Model model) {
        var b = clientBillings.findById(id).orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        billingSheet.fill(b, model);
        model.addAttribute("publicView", false);
        return "acc-billing-print";
    }
}
