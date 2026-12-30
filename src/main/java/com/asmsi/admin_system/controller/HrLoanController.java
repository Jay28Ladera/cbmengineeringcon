package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.payroll.*;
import com.asmsi.admin_system.repository.*;
import com.asmsi.admin_system.service.*;
import com.asmsi.admin_system.service.FlowService.Step;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static com.asmsi.admin_system.controller.HrEmployeeController.*;

/**
 * Loans, cash advances and other installments. A loan or cash advance is asked for by HR, approved by the PM, then the OM,
 * then the General Manager, and released by HR. The General Manager can approve at any step, and that is final. Only then does it come off the pay sheets, every cut-off until it is paid.
 */
@Controller
@RequestMapping("/HR/Loans")
public class HrLoanController {

    public record PlanRow(DeductionPlan plan, Employee employee, String kindLabel, BigDecimal paid, int installments, boolean canDecide, boolean canEdit, String why) {}

    private static final Map<String, Step> STEP = Map.of("WAIT_PM", Step.LOAN_PM, "WAIT_OM", Step.LOAN_OM, "WAIT_CEO", Step.LOAN_CEO);

    private final DeductionPlanRepository plans;
    private final PayAdjustmentRepository adjustments;
    private final EmployeeRepository employees;
    private final OrganizationNodeRepository nodes;
    private final PayrollService payroll;
    private final FlowService flows;
    private final AccessService access;
    private final HrNotices notices;
    private final AttachmentService files;

    public HrLoanController(DeductionPlanRepository plans, PayAdjustmentRepository adjustments, EmployeeRepository employees, OrganizationNodeRepository nodes,
                            PayrollService payroll, FlowService flows, AccessService access, HrNotices notices, AttachmentService files) {
        this.plans = plans; this.adjustments = adjustments; this.employees = employees; this.nodes = nodes; this.payroll = payroll;
        this.flows = flows; this.access = access; this.notices = notices; this.files = files;
    }

    private boolean hr(User u) { return access.forUser(u).can(AccessModule.HR); }

    /** The portal account of the person borrowing: nobody but the General Manager approves their own loan. */
    private Long borrower(DeductionPlan d) {
        return employees.findById(d.getEmployeeId()).map(Employee::getOrgNodeId).flatMap(nodes::findById).map(OrganizationNode::getAccountUserId).orElse(null);
    }

    /** Ticked in Users for the final approval: decides at any step, also on their own loan, without waiting for the PM and OM. */
    private boolean isCeo(User u) { return flows.assigned(Step.LOAN_CEO) && flows.can(u, Step.LOAN_CEO); }

    private boolean canDecide(DeductionPlan d, User u) {
        Step s = STEP.get(d.getState());
        return s != null && isCeo(u) || s != null && flows.can(u, s) && (!u.getId().equals(borrower(d)) || onlyBorrower(d));
    }

    /** Shown to the people who approve loans when the buttons are not there for them: who has to decide this one. */
    private String why(DeductionPlan d, User u) {
        Step s = STEP.get(d.getState());
        if (s == null || canDecide(d, u)) return null;
        Long b = borrower(d);
        String who = String.join(", ", flows.people(s).stream().filter(p -> !p.getId().equals(b)).map(User::getName).toList());
        return (u.getId().equals(b) ? "This is your own, so someone else has to approve it. " : "") + "Waiting for " + (who.isEmpty() ? flows.names(s) : who) + ".";
    }

    private boolean onlyBorrower(DeductionPlan d) {
        Long b = borrower(d);
        return b != null && flows.people(STEP.get(d.getState())).stream().allMatch(p -> p.getId().equals(b));
    }

    @Transactional
    @GetMapping
    public String loans(@AuthenticationPrincipal User me, Model model) {
        payroll.syncFromOrgChart();
        Map<Long, Employee> emp = new HashMap<>();
        for (Employee e : employees.findAll()) emp.put(e.getId(), e);
        Map<Long, List<PayAdjustment>> posted = new HashMap<>();
        for (PayAdjustment a : adjustments.findByPlanIdIsNotNull()) posted.computeIfAbsent(a.getPlanId(), k -> new ArrayList<>()).add(a);
        boolean pay = flows.payroll(me), hr = hr(me);
        List<PlanRow> requests = new ArrayList<>(), schedules = new ArrayList<>();
        BigDecimal owed = BigDecimal.ZERO;
        for (DeductionPlan d : plans.findAllByOrderByActiveDescStartDateDesc()) {
            BigDecimal paid = BigDecimal.ZERO; int n = 0;
            for (PayAdjustment a : posted.getOrDefault(d.getId(), List.of())) { paid = paid.add(a.getAmount()); n++; }
            PayItem k = PayItem.parse(d.getKind());
            PlanRow row = new PlanRow(d, emp.get(d.getEmployeeId()), k == null ? d.getKind() : k.getLabel(), paid, n, canDecide(d, me), d.isReleased() ? pay : hr, why(d, me));
            if (d.isReleased()) { schedules.add(row); if (d.getBalance() != null && d.isMoneyOut()) owed = owed.add(d.getBalance()); }
            else requests.add(row);
        }
        List<PayItem> kinds = new ArrayList<>();
        for (PayItem k : PayItem.values()) if (k.isPlanKind() && (pay || "LOAN".equals(k.name()) || "CASH_ADVANCE".equals(k.name()))) kinds.add(k);
        model.addAttribute("requests", requests);
        model.addAttribute("plans", schedules);
        model.addAttribute("owed", owed);
        model.addAttribute("employees", payroll.sorted(employees.findByActiveTrue()));
        model.addAttribute("kinds", kinds);
        model.addAttribute("payAccess", pay);
        model.addAttribute("hrAccess", hr);
        model.addAttribute("fileCounts", files.counts("LOAN", requests.stream().map(r -> r.plan().getId()).toList()));
        model.addAttribute("isCeo", isCeo(me));
        model.addAttribute("pmNames", flows.names(Step.LOAN_PM)); model.addAttribute("omNames", flows.names(Step.LOAN_OM)); model.addAttribute("ceoNames", flows.names(Step.LOAN_CEO));
        model.addAttribute("today", LocalDate.now().toString());
        model.addAttribute("activePage", "loans");
        return "hr-loans";
    }

    private interface Action { String run(); }

    private String act(RedirectAttributes ra, Action a) {
        try { ra.addFlashAttribute("success", a.run()); }
        catch (IllegalArgumentException | IllegalStateException ex) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/HR/Loans";
    }

    private DeductionPlan find(Long id) { return plans.findById(id).orElseThrow(() -> new IllegalArgumentException("That loan no longer exists.")); }

    @PostMapping
    @Transactional
    public String save(@RequestParam(required = false) Long id, @RequestParam(required = false) Long employeeId, @RequestParam(required = false) String kind,
                       @RequestParam(required = false) String description, @RequestParam(required = false) BigDecimal totalAmount,
                       @RequestParam(required = false) BigDecimal perCutoff, @RequestParam(required = false) Integer cutoffs,
                       @RequestParam(required = false) String startDate, @RequestParam(defaultValue = "false") boolean alreadyReleased,
                       @RequestParam(name = "files", required = false) List<MultipartFile> uploads,
                       @AuthenticationPrincipal User me, RedirectAttributes ra) {
        return act(ra, () -> {
            boolean pay = flows.payroll(me);
            if (!hr(me)) throw new IllegalStateException("HR files loans and cash advances.");
            PayItem k = PayItem.parse(kind);
            LocalDate start = parseDate(startDate);
            if (employeeId == null || !employees.existsById(employeeId)) throw new IllegalArgumentException("Choose the employee.");
            if (k == null || !k.isPlanKind()) throw new IllegalArgumentException("Choose the type.");
            if (start == null) throw new IllegalArgumentException("Enter the date of the first deduction.");
            DeductionPlan d = id == null ? new DeductionPlan() : find(id);
            boolean money = "LOAN".equals(k.name()) || "CASH_ADVANCE".equals(k.name());
            if ((!money || (id != null && d.isReleased())) && !pay) throw new IllegalStateException("Only the people who open the pay sheets can change what is being deducted.");
            BigDecimal total = totalAmount == null || totalAmount.signum() <= 0 ? null : PayrollCalculator.money(totalAmount);
            if (money && total == null) throw new IllegalArgumentException("Enter the total amount of the " + k.getLabel().toLowerCase() + ".");
            BigDecimal per = perCutoff != null && perCutoff.signum() > 0 ? PayrollCalculator.money(perCutoff) : null;
            if (per == null && total != null && cutoffs != null && cutoffs > 0) per = total.divide(BigDecimal.valueOf(cutoffs), 2, RoundingMode.CEILING);
            if (per == null && "CASH_ADVANCE".equals(k.name())) per = total; // taken in full on the next cut-off
            if (per == null) throw new IllegalArgumentException("Enter the amount per cut-off, or how many times it will be paid.");
            BigDecimal paid = BigDecimal.ZERO;
            if (d.getId() != null) for (PayAdjustment a : adjustments.findByPlanIdOrderByPeriodIdAsc(d.getId())) paid = paid.add(a.getAmount());
            if (total != null && total.compareTo(paid) < 0) throw new IllegalArgumentException("The total can't be less than the ₱" + paid.toPlainString() + " already deducted.");
            files.check(uploads, false, "");
            boolean released = id == null ? !money || (alreadyReleased && pay) : d.isReleased();
            d.setEmployeeId(employeeId); d.setKind(k.name()); d.setDescription(cut(description, 200));
            d.setTotalAmount(total); d.setPerCutoff(per); d.setStartDate(start);
            d.setBalance(total == null ? null : total.subtract(paid));
            if (id == null) { d.requestedBy = me.getName(); d.requestedById = me.getId(); }
            if (released) d.setActive(total == null || d.getBalance().signum() > 0);
            else {
                d.setActive(false);
                d.approvalStatus = "WAIT_PM";
                d.pmBy = d.omBy = d.ceoBy = d.returnNote = d.returnedBy = d.approvalRemarks = null; d.pmAt = d.omAt = d.ceoAt = null;
            }
            plans.save(d);
            try { files.addOwn(AttachmentService.Owner.LOAN, d.getId(), uploads, "Signed request", me); }
            catch (java.io.IOException e) { throw new IllegalStateException("The file couldn't be read. Try again."); }
            if (released) return (id == null ? "Added " : "Saved ") + k.getLabel().toLowerCase() + " schedule.";
            notices.loanStep(d, STEP.get(d.approvalStatus), me);
            return k.getLabel() + " sent to " + flows.names(Step.LOAN_PM) + " for approval. It goes on the pay sheet after HR releases it.";
        });
    }

    @PostMapping("/{id}/approve")
    @Transactional
    public String approve(@PathVariable Long id, @RequestParam(required = false) String note, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        return act(ra, () -> {
            DeductionPlan d = find(id);
            if (!d.isWaiting()) throw new IllegalStateException("This one is not waiting for approval.");
            if (!canDecide(d, me)) throw new IllegalStateException("This step is for " + flows.names(STEP.get(d.getState())) + (me.getId().equals(borrower(d)) ? ". You can't approve your own loan." : "."));
            if (isCeo(me)) { d.ceoBy = me.getName(); d.ceoAt = LocalDateTime.now(); d.approvalStatus = "APPROVED"; }
            boolean first = true;
            // someone ticked for the next step too signs both at once
            while (d.isWaiting() && (first || (flows.assigned(STEP.get(d.getState())) && canDecide(d, me)))) {
                first = false;
                LocalDateTime now = LocalDateTime.now();
                switch (d.getState()) {
                    case "WAIT_PM" -> { d.pmBy = me.getName(); d.pmAt = now; d.approvalStatus = "WAIT_OM"; }
                    case "WAIT_OM" -> { d.omBy = me.getName(); d.omAt = now; d.approvalStatus = "WAIT_CEO"; }
                    default -> { d.ceoBy = me.getName(); d.ceoAt = now; d.approvalStatus = "APPROVED"; }
                }
            }
            if (!blank(note)) d.approvalRemarks = cut((d.approvalRemarks == null ? "" : d.approvalRemarks + "\n") + me.getName() + ": " + note.trim(), 1500);
            plans.save(d);
            if (d.isWaiting()) { notices.loanStep(d, STEP.get(d.getState()), me); return "Approved. It now goes to " + flows.names(STEP.get(d.getState())) + "."; }
            return "Approved. HR can release it now." + notices.loanApproved(d, me);
        });
    }

    @PostMapping("/return")
    @Transactional
    public String giveBack(@RequestParam Long id, @RequestParam(required = false) String note, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        return act(ra, () -> {
            DeductionPlan d = find(id);
            if (!d.isWaiting() || !canDecide(d, me)) throw new IllegalStateException("This one is not waiting for you.");
            if (blank(note)) throw new IllegalArgumentException("Write the reason, so HR can explain it to the employee.");
            d.approvalStatus = "RETURNED"; d.returnNote = cut(note, 400); d.returnedBy = me.getName();
            plans.save(d);
            return "Marked as not approved. HR can change it and send it again." + notices.loanReturned(d, me);
        });
    }

    @PostMapping("/release")
    @Transactional
    public String release(@RequestParam Long id, @RequestParam(required = false) String date, @RequestParam(required = false) String startDate,
                          @RequestParam(required = false) String reference, @RequestParam(name = "files", required = false) List<MultipartFile> uploads,
                          @AuthenticationPrincipal User me, RedirectAttributes ra) {
        return act(ra, () -> {
            DeductionPlan d = find(id);
            if (!hr(me)) throw new IllegalStateException("HR releases loans and cash advances.");
            if (!d.isApproved()) throw new IllegalStateException("The PM, OM and GM have to approve this first.");
            LocalDate on = parseDate(date), start = parseDate(startDate);
            files.check(uploads, files.isRequired(), "Attach the signed acknowledgment or proof of release.");
            d.approvalStatus = "RELEASED"; d.releasedBy = me.getName(); d.releasedOn = on == null ? LocalDate.now() : on; d.releaseRef = cut(reference, 120);
            if (start != null) d.setStartDate(start);
            d.setActive(true);
            plans.save(d);
            try { files.addOwn(AttachmentService.Owner.LOAN, d.getId(), uploads, "Proof of release", me); }
            catch (java.io.IOException e) { throw new IllegalStateException("The file couldn't be read. Try again."); }
            return "Released. It is deducted on the pay sheets from " + d.getStartDate() + "." + notices.loanReleased(d, me);
        });
    }

    @PostMapping("/{id}/toggle")
    @Transactional
    public String toggle(@PathVariable Long id, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        return act(ra, () -> {
            DeductionPlan d = find(id);
            if (!flows.payroll(me)) throw new IllegalStateException("Only the people who open the pay sheets can stop or resume a deduction.");
            if (!d.isReleased()) throw new IllegalStateException("This one is not released yet.");
            if (!d.isActive() && !d.isOpenEnded() && (d.getBalance() == null || d.getBalance().signum() <= 0)) throw new IllegalStateException("That schedule is fully paid.");
            d.setActive(!d.isActive());
            plans.save(d);
            return d.isActive() ? "Deductions resumed." : "Deductions stopped. Nothing more will be taken until you resume it.";
        });
    }

    @PostMapping("/{id}/delete")
    @Transactional
    public String delete(@PathVariable Long id, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        return act(ra, () -> {
            DeductionPlan d = find(id);
            if (d.isReleased() ? !flows.payroll(me) : !hr(me)) throw new IllegalStateException("You can't delete this one.");
            if (adjustments.existsByPlanId(id)) throw new IllegalStateException("Installments were already deducted from this schedule. Stop it instead of deleting it.");
            plans.delete(d);
            return "Deleted.";
        });
    }
}
