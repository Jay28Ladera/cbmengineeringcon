package com.asmsi.admin_system.inventory;

import com.asmsi.admin_system.entity.AccessModule;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.service.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Material requests (MRF). Open to everyone signed in, so a site engineer without Purchasing access can file one;
 * people see their own requests, and the approvers, QS, Purchasing and administrators see all of them.
 */
@Controller
@RequestMapping("/MaterialRequests")
public class MaterialRequestController {

    private final MaterialRequestRepository requests;
    private final MaterialRequestItemRepository items;
    private final MaterialRequestService service;
    private final MaterialRepository materials;
    private final CanvassRepository canvasses;
    private final Lookups lookups;
    private final AccessService access;
    private final AuthUtil auth;

    public MaterialRequestController(MaterialRequestRepository requests, MaterialRequestItemRepository items, MaterialRequestService service,
                                     MaterialRepository materials, CanvassRepository canvasses, Lookups lookups, AccessService access, AuthUtil auth) {
        this.requests = requests; this.items = items; this.service = service; this.materials = materials; this.canvasses = canvasses;
        this.lookups = lookups; this.access = access; this.auth = auth;
    }

    private boolean seesAll(User u) { return service.canApprove(u) || service.canNote(u) || access.forUser(u).can(AccessModule.PURCHASING); }

    private MaterialRequest find(Long id) {
        MaterialRequest r = requests.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        User me = auth.getCurrentUser();
        if (!me.getId().equals(r.requestedById) && !seesAll(me)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return r;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public String list(@RequestParam(defaultValue = "open") String show, Model model) {
        User me = auth.getCurrentUser();
        boolean all = seesAll(me);
        List<MaterialRequest> rows = new ArrayList<>();
        for (MaterialRequest r : requests.findAllByOrderByIdDesc()) {
            if (!all && !me.getId().equals(r.requestedById)) continue;
            if ("pending".equals(show) && !r.isPending()) continue;
            if ("open".equals(show) && ("CANVASSED".equals(r.status) || "CANCELLED".equals(r.status))) continue;
            rows.add(r);
        }
        model.addAttribute("rows", rows);
        model.addAttribute("show", show);
        model.addAttribute("jobMap", lookups.jobMap());
        model.addAttribute("activePage", "material-requests");
        return "pur-requests";
    }

    @GetMapping("/new")
    @Transactional(readOnly = true)
    public String create(@RequestParam(required = false) Long jobOrder, @RequestParam(required = false) Long material, @RequestParam(required = false) String low, Model model) {
        MaterialRequest r = new MaterialRequest();
        r.jobOrderId = jobOrder;
        // Reorder: one material, or every material at or below its reorder level
        List<MaterialRequestItem> list = new ArrayList<>();
        List<Material> pick = material != null ? materials.findById(material).map(List::of).orElse(List.of())
                : "1".equals(low) ? materials.findByActiveTrueOrderByNameAsc().stream().filter(Material::isLow).toList() : List.of();
        for (Material m : pick) {
            MaterialRequestItem it = new MaterialRequestItem();
            it.materialId = m.id; it.description = m.name; it.unit = m.unit;
            BigDecimal level = m.reorderLevel == null ? BigDecimal.ONE : m.reorderLevel;
            it.qty = level.add(level).subtract(m.onHand).max(BigDecimal.ONE); // back up to twice the reorder level; can be changed
            list.add(it);
        }
        if (!list.isEmpty()) r.notes = "Reorder for stock";
        return form(r, list, model);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public String view(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean edit, Model model) {
        MaterialRequest r = find(id);
        var list = items.findByRequestIdOrderBySortOrderAscIdAsc(id);
        User me = auth.getCurrentUser();
        boolean canEdit = r.isEditable() && (me.getId().equals(r.requestedById) || service.canApprove(me));
        if (edit && canEdit) return form(r, list, model);
        model.addAttribute("r", r);
        model.addAttribute("items", list);
        model.addAttribute("job", r.jobOrderId == null ? null : lookups.jobMap().get(r.jobOrderId));
        model.addAttribute("canvass", r.canvassId == null ? null : canvasses.findById(r.canvassId).orElse(null));
        model.addAttribute("canEdit", canEdit);
        model.addAttribute("canNote", r.notedBy == null && (r.isApproved() || r.canvassId != null) && service.canNote(me));
        model.addAttribute("notQuoted", notQuoted(r, list));
        model.addAttribute("ceoStep", service.hasFinalStep());
        model.addAttribute("canApprove", service.canDecide(r, me));
        model.addAttribute("waitingFor", r.isPending() ? service.waitingFor(r) : null);
        model.addAttribute("activePage", "material-requests");
        return "pur-request";
    }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.JobOrderRepository jobOrders;

    /** Ids of the lines that are not in the job order's quotation, for the approver to see. Empty when there is no quotation to compare with. */
    private Set<Long> notQuoted(MaterialRequest r, List<MaterialRequestItem> list) {
        var job = r.jobOrderId == null ? null : jobOrders.findWithDetailsById(r.jobOrderId).orElse(null);
        if (job == null || job.getQuotation() == null) return Set.of();
        Set<Long> ids = new HashSet<>(); Set<String> names = new HashSet<>();
        for (var q : job.getQuotation().getLineItems()) { if (q.getMaterialId() != null) ids.add(q.getMaterialId()); if (q.getDescription() != null) names.add(q.getDescription().trim().toLowerCase(Locale.ROOT)); }
        Set<Long> out = new HashSet<>();
        for (MaterialRequestItem i : list) if (!(i.materialId != null && ids.contains(i.materialId)) && !names.contains(i.description.trim().toLowerCase(Locale.ROOT))) out.add(i.id);
        return out;
    }

    @SuppressWarnings("unchecked")
    private String form(MaterialRequest r, List<MaterialRequestItem> list, Model model) {
        if (model.getAttribute("typedRequest") instanceof MaterialRequest t) { r = t; list = (List<MaterialRequestItem>) model.getAttribute("typedLines"); }
        model.addAttribute("r", r);
        model.addAttribute("items", list);
        model.addAttribute("jobOrders", lookups.openJobOrders());
        model.addAttribute("materials", materials.findByActiveTrueOrderByNameAsc());
        model.addAttribute("activePage", "material-requests");
        return "pur-request-form";
    }

    @PostMapping
    public String save(@RequestParam(required = false) Long id, @RequestParam(required = false) String jobOrderId, @RequestParam(required = false) String neededBy,
                       @RequestParam(required = false) String notes, @RequestParam(name = "line_material", required = false) List<String> mat,
                       @RequestParam(name = "line_desc", required = false) List<String> desc, @RequestParam(name = "line_qty", required = false) List<String> qty,
                       @RequestParam(name = "line_unit", required = false) List<String> unit, @RequestParam(name = "line_remarks", required = false) List<String> remarks, RedirectAttributes ra) {
        MaterialRequest r = id == null ? new MaterialRequest() : find(id);
        Map<Long, Material> mats = lookups.materialMap();
        List<PurchasingService.LineInput> in = new ArrayList<>();
        List<String> rem = new ArrayList<>();
        for (int i = 0; qty != null && i < qty.size(); i++) {
            Long m = Forms.id(at(mat, i));
            String d = at(desc, i);
            if ((d == null || d.isBlank()) && m != null && mats.get(m) != null) d = mats.get(m).name;
            in.add(new PurchasingService.LineInput(m, d, Forms.num(at(qty, i)), at(unit, i), null));
            rem.add(at(remarks, i));
        }
        try {
            service.file(r, Forms.id(jobOrderId), Forms.date(neededBy), notes, in, rem, auth.getCurrentUser());
            ra.addFlashAttribute("success", r.number + " sent to " + service.waitingFor(r) + " for approval. The QS has a copy.");
            return "redirect:/MaterialRequests/" + r.id;
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("error", e.getMessage());
            MaterialRequest typed = new MaterialRequest(); // what was typed comes back, so nothing has to be entered again
            typed.id = id; typed.number = r.number; typed.jobOrderId = Forms.id(jobOrderId); typed.neededBy = Forms.date(neededBy); typed.notes = notes;
            List<MaterialRequestItem> lines = new ArrayList<>();
            for (int i = 0; i < in.size(); i++) {
                var l = in.get(i);
                if (l.materialId() == null && (l.description() == null || l.description().isBlank()) && l.qty() == null) continue;
                MaterialRequestItem it = new MaterialRequestItem();
                it.materialId = l.materialId(); it.description = l.description(); it.qty = l.qty(); it.unit = l.unit(); it.remarks = rem.get(i);
                lines.add(it);
            }
            ra.addFlashAttribute("typedRequest", typed); ra.addFlashAttribute("typedLines", lines);
            return id == null ? "redirect:/MaterialRequests/new" : "redirect:/MaterialRequests/" + id + "?edit=true";
        }
    }

    @PostMapping("/{id}/{action}")
    public String act(@PathVariable Long id, @PathVariable String action, @RequestParam(required = false) String note, RedirectAttributes ra) {
        MaterialRequest r = find(id);
        User me = auth.getCurrentUser();
        try {
            switch (action) {
                case "approve" -> { service.decide(r, true, null, me); ra.addFlashAttribute("success", r.number + (r.isApproved() ? " approved. The QS notes it, and Purchasing can start the canvass." : " approved. It now goes to " + service.waitingFor(r) + " for final approval.")); }
                case "return" -> { service.decide(r, false, note, me); ra.addFlashAttribute("success", r.number + " returned for revision."); }
                case "note" -> { service.note(r, me); ra.addFlashAttribute("success", r.number + " noted."); }
                case "cancel" -> { service.cancel(r, me); ra.addFlashAttribute("success", r.number + " cancelled."); }
                case "canvass" -> {
                    if (!access.forUser(me).can(AccessModule.PURCHASING)) throw new IllegalStateException("You need Purchasing access to start a canvass.");
                    Canvass c = service.toCanvass(r, me);
                    ra.addFlashAttribute("success", "Canvass " + c.number + " started from " + r.number + ". Add the suppliers to compare.");
                    return "redirect:/Purchasing/Canvasses/" + c.id;
                }
                default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
        } catch (IllegalArgumentException | IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/MaterialRequests/" + id;
    }

    private static String at(List<String> l, int i) { return l == null || i >= l.size() ? null : l.get(i); }
}
