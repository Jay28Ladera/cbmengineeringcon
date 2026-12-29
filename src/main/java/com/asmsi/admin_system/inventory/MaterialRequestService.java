package com.asmsi.admin_system.inventory;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.UserRepository;
import com.asmsi.admin_system.service.*;
import com.asmsi.admin_system.service.FlowService.Step;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static com.asmsi.admin_system.service.MailLayout.esc;

/** Material requests: anyone files → Operations Manager approves → CEO approves → QS starts the canvass. */
@Service
public class MaterialRequestService {

    private final MaterialRequestRepository requests;
    private final MaterialRequestItemRepository items;
    private final PurchasingService purchasing;
    private final CanvassApprovalService canvassApprovals;
    private final InventoryService numbers;
    private final FlowService flows;
    private final UserRepository users;
    private final EmailService email;
    private final Lookups lookups;

    public MaterialRequestService(MaterialRequestRepository requests, MaterialRequestItemRepository items, PurchasingService purchasing,
                                  CanvassApprovalService canvassApprovals, InventoryService numbers, FlowService flows, UserRepository users,
                                  EmailService email, Lookups lookups) {
        this.requests = requests; this.items = items; this.purchasing = purchasing; this.canvassApprovals = canvassApprovals;
        this.numbers = numbers; this.flows = flows; this.users = users; this.email = email; this.lookups = lookups;
    }

    public boolean canApprove(User u) { return flows.canOrAdmin(u, Step.MRF_APPROVE) || flows.can(u, Step.MRF_FINAL); }
    /** Whether this person can decide it at the step it is on now. */
    public boolean canDecide(MaterialRequest r, User u) {
        return r.isChecked() && flows.assigned(Step.MRF_FINAL) ? flows.can(u, Step.MRF_FINAL) : (r.isPending() || r.isChecked()) && flows.canOrAdmin(u, Step.MRF_APPROVE);
    }
    /** True when someone is ticked in Users for the final approval (the CEO). */
    public boolean hasFinalStep() { return flows.assigned(Step.MRF_FINAL); }
    public String waitingFor(MaterialRequest r) { return flows.names(r.isChecked() && flows.assigned(Step.MRF_FINAL) ? Step.MRF_FINAL : Step.MRF_APPROVE); }

    /** Files a new request, or the revised version of a returned one, and tells the PM with the QS in copy. */
    @Transactional
    public MaterialRequest file(MaterialRequest r, Long jobOrderId, LocalDate neededBy, String notes, List<PurchasingService.LineInput> in, List<String> remarks, User by) {
        if (r.id != null && !r.isEditable()) throw new IllegalStateException(r.number + " is already " + r.getStatusLabel().toLowerCase() + " and can't be changed.");
        if (r.id != null && !by.getId().equals(r.requestedById) && !canApprove(by)) throw new IllegalStateException("Only " + r.requestedBy + " or an approver can change this request.");
        List<MaterialRequestItem> keep = new ArrayList<>();
        for (int i = 0; i < in.size(); i++) {
            var l = in.get(i);
            boolean named = l.description() != null && !l.description().isBlank(), counted = l.qty() != null && l.qty().signum() > 0;
            if (named && !counted) throw new IllegalArgumentException("Enter the quantity of \"" + l.description().trim() + "\".");
            if (!named && counted) throw new IllegalArgumentException("Line " + (i + 1) + " has a quantity but no item. Choose it from the list, or type it under Description.");
            if (l.description() == null || l.description().isBlank() || l.qty() == null || l.qty().signum() <= 0) continue;
            MaterialRequestItem it = new MaterialRequestItem();
            it.materialId = l.materialId(); it.description = cut(l.description(), 200); it.qty = l.qty();
            it.unit = l.unit() == null || l.unit().isBlank() ? "pc" : cut(l.unit(), 20);
            it.remarks = i < remarks.size() ? cut(remarks.get(i), 200) : null; it.sortOrder = keep.size();
            keep.add(it);
        }
        if (keep.isEmpty()) throw new IllegalArgumentException("Add at least one item. If it is not in the list, type it under Description.");
        r.jobOrderId = jobOrderId; r.neededBy = neededBy; r.notes = cut(notes, 1000);
        if (r.id == null) {
            r.number = numbers.nextNumber("pur_material_request", "MRF");
            r.requestedBy = by.getName(); r.requestedById = by.getId(); r.requestedAt = LocalDateTime.now();
        }
        r.status = "PENDING"; r.returnNote = null; r.decidedBy = null; r.decidedAt = null; r.checkedBy = null; r.checkedAt = null; r.notedBy = null; r.notedAt = null;
        requests.save(r);
        items.deleteAll(items.findByRequestIdOrderBySortOrderAscIdAsc(r.id));
        for (MaterialRequestItem it : keep) { it.requestId = r.id; items.save(it); }

        mail(flows.people(Step.MRF_APPROVE), canvassApprovals.signersOf(CanvassApprovalService.APPROVE), by, r, "Material request for approval",
                esc(by.getName()) + " filed a material request. It needs your approval. The QS notes it, then Purchasing canvasses the items.");
        return r;
    }

    @Transactional
    public void decide(MaterialRequest r, boolean approve, String note, User by) {
        if (!r.isPending()) throw new IllegalStateException(r.number + " is not waiting for approval.");
        if (!canDecide(r, by)) throw new IllegalStateException(r.number + " is waiting for " + waitingFor(r) + ".");
        if (approve && !r.isChecked()) {
            r.checkedBy = by.getName(); r.checkedAt = LocalDateTime.now(); r.returnNote = null;
            // no final approver ticked in Users: this approval is enough. Someone ticked for both steps approves once.
            if (flows.assigned(Step.MRF_FINAL) && !flows.can(by, Step.MRF_FINAL)) {
                r.status = "CHECKED";
                requests.save(r);
                mail(flows.people(Step.MRF_FINAL), List.of(), by, r, "Material request for final approval", esc(by.getName()) + " approved this material request. It needs your final approval before the canvass.");
                return;
            }
        }
        r.status = approve ? "APPROVED" : "RETURNED";
        r.returnNote = approve ? null : cut(note, 600);
        r.decidedBy = by.getName(); r.decidedAt = LocalDateTime.now();
        requests.save(r);
        List<User> requester = r.requestedById == null ? List.of() : users.findById(r.requestedById).map(List::of).orElse(List.of());
        if (approve) mail(canvassApprovals.signersOf(CanvassApprovalService.APPROVE), requester, by, r, "Material request approved",
                esc(by.getName()) + " approved this material request. Please note it. Purchasing can start the canvass.");
        else mail(requester, List.of(), by, r, "Material request returned (revision)",
                esc(by.getName()) + " returned this material request." + (r.returnNote == null ? "" : "<br><i>" + esc(r.returnNote) + "</i>"));
    }

    /** The QS notes an approved request; the canvass does not wait for it. */
    public boolean canNote(User u) { return canvassApprovals.signersOf(CanvassApprovalService.APPROVE).stream().anyMatch(s -> s.getId().equals(u.getId())); }
    @Transactional
    public void note(MaterialRequest r, User by) {
        if (!r.isApproved() && r.canvassId == null) throw new IllegalStateException(r.number + " is not approved yet.");
        if (!canNote(by)) throw new IllegalStateException("The QS notes material requests.");
        if (r.notedBy != null) return;
        r.notedBy = by.getName(); r.notedAt = LocalDateTime.now();
        requests.save(r);
    }

    @Transactional
    public void cancel(MaterialRequest r, User by) {
        if (!r.isEditable()) throw new IllegalStateException(r.number + " can't be cancelled any more.");
        if (!by.getId().equals(r.requestedById) && !canApprove(by)) throw new IllegalStateException("Only " + r.requestedBy + " or an approver can cancel this request.");
        r.status = "CANCELLED"; r.decidedBy = by.getName(); r.decidedAt = LocalDateTime.now();
        requests.save(r);
    }

    /** Starts the canvass with the requested items; the canvass shows the MRF number. */
    @Transactional
    public Canvass toCanvass(MaterialRequest r, User by) {
        if (!r.isApproved()) throw new IllegalStateException(r.number + " has to be approved first.");
        var job = r.jobOrderId == null ? null : lookups.jobMap().get(r.jobOrderId);
        Canvass c = purchasing.createCanvass(cut("Materials for " + (job == null ? "warehouse stock" : job.label()), 200), r.jobOrderId, r.neededBy,
                "From material request " + r.number + " by " + r.requestedBy + ".", r.number, by.getName());
        List<Long> ids = new ArrayList<>(); List<PurchasingService.LineInput> in = new ArrayList<>(); List<String> remarks = new ArrayList<>();
        for (MaterialRequestItem it : items.findByRequestIdOrderBySortOrderAscIdAsc(r.id)) {
            ids.add(null); in.add(new PurchasingService.LineInput(it.materialId, it.description, it.qty, it.unit, null)); remarks.add(it.remarks);
        }
        purchasing.saveItems(c, ids, in, remarks);
        if (r.notedBy == null && canNote(by)) { r.notedBy = by.getName(); r.notedAt = LocalDateTime.now(); }
        r.status = "CANVASSED"; r.canvassId = c.id;
        requests.save(r);
        return c;
    }

    private void mail(List<User> to, List<User> cc, User by, MaterialRequest r, String what, String html) {
        var job = r.jobOrderId == null ? null : lookups.jobMap().get(r.jobOrderId);
        String link = email.link("/MaterialRequests/" + r.id), subject = what + ": " + r.number + (job == null ? "" : " · " + job.label());
        List<String> copy = new ArrayList<>();
        for (User u : cc) if (usable(u, by)) copy.add(u.getEmail());
        for (User u : to) {
            if (!usable(u, by)) continue;
            copy.remove(u.getEmail());
            email.sendHtml(u.getEmail(), copy, by.getEmail(), subject, MailLayout.page("<p>" + html + "</p><p><b>" + esc(r.number) + "</b> · "
                    + esc(job == null ? "Warehouse stock" : job.label()) + (r.neededBy == null ? "" : "<br>Needed by " + r.neededBy) + "</p>", link, "Open the request"), subject + "\n\n" + link);
            copy = new ArrayList<>(); // the copy goes out once
        }
        if (!copy.isEmpty()) // nobody to address (e.g. the PM filed it): the QS still gets it
            for (String c : copy) email.sendHtml(c, null, by.getEmail(), subject, MailLayout.page("<p>" + html + "</p>", link, "Open the request"), subject + "\n\n" + link);
    }
    private static boolean usable(User u, User by) { return u.getEmail() != null && !u.getEmail().isBlank() && !u.getId().equals(by.getId()); }

    private static String cut(String s, int n) { return s == null || s.isBlank() ? null : (s.trim().length() <= n ? s.trim() : s.trim().substring(0, n)); }
}
