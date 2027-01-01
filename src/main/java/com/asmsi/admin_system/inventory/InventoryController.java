package com.asmsi.admin_system.inventory;

import com.asmsi.admin_system.entity.Employee;
import com.asmsi.admin_system.repository.EmployeeRepository;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static com.asmsi.admin_system.inventory.Forms.*;

/** Inventory › Categories, Materials, Stock Receiving, Stock Issuance, Stock Adjustment, Tools & Equipment. */
@Controller
@RequestMapping("/Inventory")
public class InventoryController {

    private final MaterialCategoryRepository categories;
    private final MaterialRepository materials;
    private final StockMovementRepository movements;
    private final StockReceiptRepository receipts;
    private final StockReceiptLineRepository receiptLines;
    private final StockIssueRepository issues;
    private final StockIssueLineRepository issueLines;
    private final StockAdjustmentRepository adjustments;
    private final PurchaseOrderRepository orders;
    private final PurchaseOrderLineRepository orderLines;
    private final MarketPriceRepository prices;
    private final ToolRepository tools;
    private final ToolIssueRepository toolIssues;
    private final EmployeeRepository employees;
    private final InventoryService inventory;
    private final Lookups lookups;

    public InventoryController(MaterialCategoryRepository categories, MaterialRepository materials, StockMovementRepository movements,
                               StockReceiptRepository receipts, StockReceiptLineRepository receiptLines, StockIssueRepository issues,
                               StockIssueLineRepository issueLines, StockAdjustmentRepository adjustments, PurchaseOrderRepository orders,
                               PurchaseOrderLineRepository orderLines, MarketPriceRepository prices, ToolRepository tools,
                               ToolIssueRepository toolIssues, EmployeeRepository employees, InventoryService inventory, Lookups lookups) {
        this.categories = categories; this.materials = materials; this.movements = movements; this.receipts = receipts;
        this.receiptLines = receiptLines; this.issues = issues; this.issueLines = issueLines; this.adjustments = adjustments;
        this.orders = orders; this.orderLines = orderLines; this.prices = prices; this.tools = tools; this.toolIssues = toolIssues;
        this.employees = employees; this.inventory = inventory; this.lookups = lookups;
    }

    // ================================================================ Categories

    public record CategoryRow(MaterialCategory category, long materials) {}

    @GetMapping("/Categories")
    @Transactional(readOnly = true)
    public String categories(Model model) {
        Map<Long, Long> count = new HashMap<>();
        for (Material m : materials.findAll()) if (m.categoryId != null) count.merge(m.categoryId, 1L, Long::sum);
        List<CategoryRow> rows = new ArrayList<>();
        for (MaterialCategory c : categories.findAllByOrderByNameAsc()) rows.add(new CategoryRow(c, count.getOrDefault(c.id, 0L)));
        model.addAttribute("rows", rows);
        model.addAttribute("activePage", "inventory-categories");
        return "inv-categories";
    }

    @PostMapping("/Categories")
    @Transactional
    public String saveCategory(@RequestParam(required = false) Long id, @RequestParam String name, @RequestParam(required = false) String description, RedirectAttributes ra) {
        if (blank(name)) { ra.addFlashAttribute("error", "Enter the category name."); return "redirect:/Inventory/Categories"; }
        MaterialCategory c = id == null ? new MaterialCategory() : categories.findById(id).orElse(new MaterialCategory());
        boolean renamed = c.name == null || !c.name.equalsIgnoreCase(name.trim());
        if (renamed && categories.existsByNameIgnoreCase(name.trim())) { ra.addFlashAttribute("error", "There is already a category named " + name.trim() + "."); return "redirect:/Inventory/Categories"; }
        c.name = cut(name, 80); c.description = cut(description, 300);
        categories.save(c);
        ra.addFlashAttribute("success", "Saved " + c.name + ".");
        return "redirect:/Inventory/Categories";
    }

    @PostMapping("/Categories/{id}/delete")
    @Transactional
    public String deleteCategory(@PathVariable Long id, RedirectAttributes ra) {
        if (materials.countByCategoryId(id) > 0) ra.addFlashAttribute("error", "Move its materials to another category first.");
        else { categories.deleteById(id); ra.addFlashAttribute("success", "Category deleted."); }
        return "redirect:/Inventory/Categories";
    }

    // ================================================================ Materials

    @org.springframework.beans.factory.annotation.Autowired private StockBatchRepository batches;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.ExpenseOfficeRepository offices;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.AttachmentService files;

    /** One open batch for the pickers, oldest first. */
    public record BatchOption(StockBatch batch, String place) {}

    private void places(Model model) {
        var all = offices.byId();
        model.addAttribute("places", offices.findByActiveTrueOrderBySortOrderAscIdAsc());
        model.addAttribute("placeMap", all);
        model.addAttribute("batchOptions", batches.allOpen().stream().map(b -> new BatchOption(b, all.containsKey(b.officeId) ? all.get(b.officeId).name : "")).toList());
    }

    @GetMapping("/Materials")
    @Transactional(readOnly = true)
    public String materials(@RequestParam(required = false) String q, @RequestParam(required = false) String low, @RequestParam(required = false) Long place,
                            @RequestParam(required = false) String page, jakarta.servlet.http.HttpServletRequest request, Model model) {
        List<Material> all = materials.findAllByOrderByNameAsc();
        BigDecimal value = BigDecimal.ZERO;
        for (Material m : all) if (m.active) value = value.add(m.getStockValue());
        // what each location has, from the open batches
        Map<Long, Map<Long, BigDecimal>> at = new HashMap<>();
        Map<Long, BigDecimal> placeValue = new HashMap<>();
        for (Object[] r : batches.onHandByPlace()) {
            at.computeIfAbsent((Long) r[0], k -> new HashMap<>()).put((Long) r[1], (BigDecimal) r[2]);
            placeValue.merge((Long) r[1], (BigDecimal) r[3], BigDecimal::add);
        }
        var placeMap = offices.byId();
        Map<Long, String> where = new HashMap<>();
        at.forEach((mid, byPlace) -> where.put(mid, byPlace.entrySet().stream().sorted(Comparator.comparing(e -> placeMap.containsKey(e.getKey()) ? placeMap.get(e.getKey()).sortOrder : 999))
                .map(e -> (placeMap.containsKey(e.getKey()) ? placeMap.get(e.getKey()).name : "No location") + " " + InventoryService.plain(e.getValue())).collect(java.util.stream.Collectors.joining(" · "))));
        for (Material m : all) if (m.officeId != null && !where.containsKey(m.id) && placeMap.containsKey(m.officeId)) where.put(m.id, placeMap.get(m.officeId).name);
        model.addAttribute("where", where);
        model.addAttribute("at", at);
        model.addAttribute("place", place);
        model.addAttribute("placeValue", placeValue);
        model.addAttribute("places", offices.findByActiveTrueOrderBySortOrderAscIdAsc());
        // the totals cover every material; the table shows the matches a page at a time
        String text = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        boolean lowOnly = "1".equals(low);
        List<Material> shown = all.stream()
                .filter(m -> !lowOnly || (m.active && m.isLow()))
                .filter(m -> place == null || at.getOrDefault(m.id, Map.of()).containsKey(place) || (place.equals(m.officeId) && m.onHand.signum() == 0))
                .filter(m -> text.isEmpty() || (m.code != null && m.code.toLowerCase(Locale.ROOT).contains(text)) || (m.name != null && m.name.toLowerCase(Locale.ROOT).contains(text)))
                .toList();
        var pager = com.asmsi.admin_system.service.Pager.of(request, page, shown.size());
        model.addAttribute("materials", pager.slice(shown));
        model.addAttribute("pager", pager);
        model.addAttribute("q", q == null ? "" : q.trim());
        model.addAttribute("lowOnly", lowOnly);
        model.addAttribute("materialCount", all.size());
        model.addAttribute("categories", categories.findAllByOrderByNameAsc());
        model.addAttribute("categoryMap", lookups.categoryMap());
        model.addAttribute("stockValue", value);
        model.addAttribute("lowCount", all.stream().filter(m -> m.active && m.isLow()).count());
        model.addAttribute("activeCount", all.stream().filter(m -> m.active).count());
        model.addAttribute("nextCode", inventory.nextMaterialCode());
        model.addAttribute("activePage", "materials");
        return "inv-materials";
    }

    @PostMapping("/Materials")
    @Transactional
    public String saveMaterial(@RequestParam(required = false) Long id, @RequestParam(required = false) String code, @RequestParam String name,
                               @RequestParam(required = false) String categoryId, @RequestParam(required = false) String unit,
                               @RequestParam(required = false) String reorderLevel, @RequestParam(required = false) String location,
                               @RequestParam(required = false) String notes, @RequestParam(defaultValue = "false") boolean active,
                               @RequestParam(required = false) String openingQty, @RequestParam(required = false) String openingCost, @RequestParam(required = false) String officeId,
                               RedirectAttributes ra) {
        if (blank(name)) { ra.addFlashAttribute("error", "Enter the material name."); return "redirect:/Inventory/Materials"; }
        Material m = id == null ? new Material() : materials.findById(id).orElse(null);
        if (m == null) return "redirect:/Inventory/Materials";
        String c = blank(code) ? (m.code != null ? m.code : inventory.nextMaterialCode()) : cut(code, 40);
        if (!c.equals(m.code) && materials.existsByCode(c)) { ra.addFlashAttribute("error", "Code " + c + " is already used."); return "redirect:/Inventory/Materials"; }
        m.code = c; m.name = cut(name, 200); m.categoryId = Forms.id(categoryId); m.unit = blank(unit) ? "pc" : cut(unit, 20);
        BigDecimal r = num(reorderLevel); m.reorderLevel = r == null || r.signum() <= 0 ? null : r;
        m.officeId = Forms.id(officeId);
        m.location = cut(location, 120); m.notes = cut(notes, 600); m.active = id == null || active;
        materials.save(m);
        BigDecimal oq = num(openingQty);
        if (id == null && oq != null && oq.signum() > 0) {
            BigDecimal oc = num(openingCost);
            inventory.adjust(m.id, oq, oc == null ? BigDecimal.ZERO : oc, "OPENING", null, "Opening balance", LocalDate.now(), user(), m.officeId);
        }
        ra.addFlashAttribute("success", (id == null ? "Added " : "Saved ") + m.code + " " + m.name + ".");
        return "redirect:/Inventory/Materials";
    }

    @PostMapping("/Materials/{id}/delete")
    public String deleteMaterial(@PathVariable Long id, RedirectAttributes ra) {
        var a = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (a == null || a.getAuthorities().stream().noneMatch(g -> com.asmsi.admin_system.service.AccessService.isAdminRole(g.getAuthority())))
            throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
        if (!materials.existsById(id)) return "redirect:/Inventory/Materials";
        try { Material m = inventory.deleteMaterial(id); ra.addFlashAttribute("success", "Deleted " + m.code + " " + m.name + "."); return "redirect:/Inventory/Materials"; }
        catch (InventoryService.StockException ex) { ra.addFlashAttribute("error", "Can't delete: " + ex.getMessage()); return "redirect:/Inventory/Materials/" + id; }
    }

    public record CardRow(StockMovement move, Lookups.JobRef job) {}

    @GetMapping("/Materials/{id}")
    @Transactional(readOnly = true)
    public String material(@PathVariable Long id, Model model) {
        Material m = materials.findById(id).orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        Map<Long, Lookups.JobRef> jobs = lookups.jobMap();
        List<CardRow> card = new ArrayList<>();
        for (StockMovement s : movements.findByMaterialIdOrderByIdDesc(id)) card.add(new CardRow(s, jobs.get(s.jobOrderId)));
        model.addAttribute("m", m);
        model.addAttribute("category", m.categoryId == null ? null : lookups.categoryMap().get(m.categoryId));
        model.addAttribute("card", card);
        List<StockBatch> all = batches.findByMaterialIdOrderByReceivedOnDescIdDesc(id);
        List<StockBatch> open = new ArrayList<>(all.stream().filter(StockBatch::isOpen).toList());
        Collections.reverse(open); // oldest first: the order they are used in
        model.addAttribute("openBatches", open);
        model.addAttribute("usedBatches", all.stream().filter(b -> !b.isOpen() && b.qtyIn.signum() > 0).toList());
        model.addAttribute("placeMap", offices.byId());
        model.addAttribute("prices", prices.findByMaterialIdOrderByPriceDateDescIdDesc(id).stream().limit(10).toList());
        model.addAttribute("supplierMap", lookups.supplierMap());
        model.addAttribute("categories", categories.findAllByOrderByNameAsc());
        model.addAttribute("activePage", "materials");
        return "inv-material";
    }

    // ================================================================ Stock receiving

    public record ReceiptRow(StockReceipt receipt, Supplier supplier, PurchaseOrder po, BigDecimal total, int lines) {}

    @GetMapping("/StockReceiving")
    @Transactional(readOnly = true)
    public String receiving(@RequestParam(required = false) String page, jakarta.servlet.http.HttpServletRequest request, Model model) {
        // newest first, a page at a time; lines and orders only for that page
        var loaded = com.asmsi.admin_system.service.Pager.load(page, org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "id"), receipts::findAll);
        List<StockReceipt> all = loaded.getContent();
        model.addAttribute("pager", com.asmsi.admin_system.service.Pager.of(request, loaded));
        Map<Long, List<StockReceiptLine>> ls = new HashMap<>();
        if (!all.isEmpty()) for (StockReceiptLine l : receiptLines.findByReceiptIdIn(all.stream().map(r -> r.id).toList())) ls.computeIfAbsent(l.receiptId, k -> new ArrayList<>()).add(l);
        Map<Long, Supplier> sup = lookups.supplierMap();
        Map<Long, PurchaseOrder> pos = new HashMap<>();
        orders.findAllById(all.stream().map(r -> r.poId).filter(Objects::nonNull).distinct().toList()).forEach(p -> pos.put(p.id, p));
        List<ReceiptRow> rows = new ArrayList<>();
        for (StockReceipt r : all) {
            BigDecimal t = BigDecimal.ZERO;
            for (StockReceiptLine l : ls.getOrDefault(r.id, List.of())) t = t.add(l.getAmount());
            rows.add(new ReceiptRow(r, sup.get(r.supplierId), pos.get(r.poId), t, ls.getOrDefault(r.id, List.of()).size()));
        }
        List<PurchaseOrder> waiting = orders.findByStatusInOrderByIdDesc(List.of("ORDERED", "PARTIAL"));
        model.addAttribute("rows", rows);
        model.addAttribute("waiting", waiting);
        model.addAttribute("supplierMap", sup);
        model.addAttribute("activePage", "stock-receiving");
        return "inv-receipts";
    }

    @GetMapping("/StockReceiving/new")
    @Transactional(readOnly = true)
    public String newReceipt(@RequestParam(required = false) Long po, Model model) {
        PurchaseOrder p = po == null ? null : orders.findById(po).orElse(null);
        model.addAttribute("po", p);
        places(model);
        model.addAttribute("mainPlace", inventory.mainPlace());
        List<PurchaseOrderLine> poLines = p == null ? List.of() : orderLines.findByPoIdOrderBySortOrderAscIdAsc(p.id);
        List<Material> list = materials.findByActiveTrueOrderByNameAsc();
        Map<Long, Long> picked = new HashMap<>(); // typed items that are already in the list under the same name
        for (PurchaseOrderLine l : poLines) picked.put(l.id, l.materialId != null ? l.materialId : inventory.sameMaterial(list, l.description, l.unit).map(m -> m.id).orElse(null));
        model.addAttribute("poLines", poLines);
        model.addAttribute("picked", picked);
        model.addAttribute("nextCode", inventory.nextMaterialCode());
        List<Lookups.JobRef> jobs = new ArrayList<>(lookups.openJobOrders());
        if (p != null && p.jobOrderId != null) { // the job order of the PO first
            jobs.removeIf(j -> j.id().equals(p.jobOrderId));
            Lookups.JobRef own = lookups.jobMap().get(p.jobOrderId);
            if (own != null) jobs.add(0, own);
        }
        model.addAttribute("jobs", jobs);
        model.addAttribute("supplier", p == null ? null : lookups.supplierMap().get(p.supplierId));
        model.addAttribute("job", p == null || p.jobOrderId == null ? null : lookups.jobMap().get(p.jobOrderId));
        model.addAttribute("suppliers", lookups.supplierMap().values().stream().filter(s -> s.active).sorted(Comparator.comparing(s -> s.name)).toList());
        model.addAttribute("materials", list);
        model.addAttribute("today", LocalDate.now().toString());
        model.addAttribute("activePage", "stock-receiving");
        return "inv-receipt-form";
    }

    @PostMapping("/StockReceiving")
    public String saveReceipt(@RequestParam(required = false) String poId, @RequestParam(required = false) String supplierId,
                              @RequestParam(required = false) String receivedOn, @RequestParam(required = false) String drNumber,
                              @RequestParam(required = false) String invoiceNumber, @RequestParam(required = false) String receivedBy,
                              @RequestParam(required = false) String notes, @RequestParam(required = false) String deliveredTo,
                              @RequestParam(name = "line_poline", required = false) List<String> poLine,
                              @RequestParam(name = "line_material", required = false) List<String> mat,
                              @RequestParam(name = "line_qty", required = false) List<String> qty,
                              @RequestParam(name = "line_cost", required = false) List<String> cost,
                              @RequestParam(name = "line_brand", required = false) List<String> brand, @RequestParam(required = false) String officeId,
                              @RequestParam(name = "files", required = false) List<org.springframework.web.multipart.MultipartFile> uploads,
                              @org.springframework.security.core.annotation.AuthenticationPrincipal com.asmsi.admin_system.entity.User me, RedirectAttributes ra) {
        StockReceipt r = new StockReceipt();
        r.poId = Forms.id(poId); r.supplierId = Forms.id(supplierId);
        r.receivedOn = Optional.ofNullable(date(receivedOn)).orElse(LocalDate.now());
        r.drNumber = cut(drNumber, 60); r.invoiceNumber = cut(invoiceNumber, 60); r.receivedBy = cut(receivedBy, 120); r.notes = cut(notes, 600);
        // "JOB-12" in the location list: straight to the site of that job order
        Long jobId = officeId != null && officeId.startsWith("JOB-") ? Forms.id(officeId.substring(4)) : null;
        PurchaseOrder of = r.poId == null ? null : orders.findById(r.poId).orElse(null);
        if (jobId == null && "SITE".equals(deliveredTo) && of != null) jobId = of.jobOrderId;
        r.jobOrderId = jobId; r.deliveredTo = jobId != null ? "SITE" : "WAREHOUSE"; r.officeId = officeId != null && officeId.startsWith("JOB-") ? inventory.mainPlace() : Forms.id(officeId);
        boolean issueToJob = jobId != null;
        if (issueToJob && !lookups.jobMap().containsKey(jobId)) {
            ra.addFlashAttribute("error", "Choose where the delivery goes.");
            return "redirect:/Inventory/StockReceiving/new" + (r.poId == null ? "" : "?po=" + r.poId);
        }
        if (blank(r.receivedBy)) {
            ra.addFlashAttribute("error", "Enter the warehouseman who received and recorded the delivery.");
            return "redirect:/Inventory/StockReceiving/new" + (r.poId == null ? "" : "?po=" + r.poId);
        }
        List<InventoryService.ReceiptLineInput> in = new ArrayList<>();
        for (int i = 0; i < size(mat, qty); i++)
            in.add(new InventoryService.ReceiptLineInput(Forms.id(at(poLine, i)), Forms.id(at(mat, i)), num(at(qty, i)), num(at(cost, i)), at(brand, i), "NEW".equals(at(mat, i))));
        try {
            files.check(uploads, files.isRequired(), "Attach the delivery receipt (DR).");
            inventory.receive(r, in, user());
            files.addOwn(com.asmsi.admin_system.service.AttachmentService.Owner.RECEIPT, r.id, uploads, "Delivery receipt", me);
            String msg = "Received " + r.number + ". Stock is updated.";
            if (issueToJob) {
                StockIssue is = new StockIssue();
                is.issuedOn = r.receivedOn; is.jobOrderId = jobId; is.issuedTo = r.receivedBy; is.purpose = "Delivered to the site" + (of == null ? "" : " for PO " + of.number);
                List<InventoryService.IssueLineInput> out = new ArrayList<>();
                is.officeId = r.officeId;
                for (StockBatch b : batches.findByRefNo(r.number)) out.add(new InventoryService.IssueLineInput(b.materialId, b.qtyLeft, b.id));
                inventory.issue(is, out, user());
                msg += " Issued straight to the job order as " + is.number + ".";
            }
            ra.addFlashAttribute("success", msg);
            return "redirect:/Inventory/StockReceiving/" + r.id;
        } catch (InventoryService.StockException | IllegalArgumentException | java.io.IOException ex) {
            ra.addFlashAttribute("error", ex instanceof java.io.IOException ? "The delivery is recorded, but the file couldn't be saved. Attach it on the receiving report." : ex.getMessage());
            if (r.id != null && ex instanceof java.io.IOException) return "redirect:/Inventory/StockReceiving/" + r.id;
            return "redirect:/Inventory/StockReceiving/new" + (r.poId == null ? "" : "?po=" + r.poId);
        }
    }

    @GetMapping("/StockReceiving/{id}")
    @Transactional(readOnly = true)
    public String receipt(@PathVariable Long id, Model model) {
        StockReceipt r = receipts.findById(id).orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        List<StockReceiptLine> ls = receiptLines.findByReceiptId(id);
        BigDecimal t = BigDecimal.ZERO; for (StockReceiptLine l : ls) t = t.add(l.getAmount());
        model.addAttribute("r", r);
        model.addAttribute("lines", ls);
        model.addAttribute("total", t);
        model.addAttribute("materialMap", lookups.materialMap());
        Lookups.JobRef site = r.jobOrderId == null ? null : lookups.jobMap().get(r.jobOrderId);
        model.addAttribute("place", site != null ? site.getLabel() : r.officeId == null ? null : inventory.placeName(r.officeId));
        model.addAttribute("supplier", r.supplierId == null ? null : lookups.supplierMap().get(r.supplierId));
        model.addAttribute("po", r.poId == null ? null : orders.findById(r.poId).orElse(null));
        model.addAttribute("activePage", "stock-receiving");
        return "inv-receipt";
    }

    @PostMapping("/StockReceiving/{id}/void")
    public String voidReceipt(@PathVariable Long id, @RequestParam(required = false) String reason, RedirectAttributes ra) {
        StockReceipt r = receipts.findById(id).orElse(null);
        if (r == null) return "redirect:/Inventory/StockReceiving";
        if (blank(reason)) { ra.addFlashAttribute("error", "Enter why it's being voided."); return "redirect:/Inventory/StockReceiving/" + id; }
        try { inventory.voidReceipt(r, cut(reason, 300), user()); ra.addFlashAttribute("success", r.number + " voided; the stock was taken back out."); }
        catch (InventoryService.StockException ex) { ra.addFlashAttribute("error", "Can't void: " + ex.getMessage() + " Some of it was already issued or adjusted."); }
        return "redirect:/Inventory/StockReceiving/" + id;
    }

    // ================================================================ Stock issuance

    public record IssueRow(StockIssue issue, Lookups.JobRef job, BigDecimal total, int lines) {}

    @GetMapping("/StockIssuance")
    @Transactional(readOnly = true)
    public String issuance(@RequestParam(required = false) String page, jakarta.servlet.http.HttpServletRequest request, Model model) {
        var loaded = com.asmsi.admin_system.service.Pager.load(page, org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "id"), issues::findAll);
        List<StockIssue> all = loaded.getContent();
        model.addAttribute("pager", com.asmsi.admin_system.service.Pager.of(request, loaded));
        Map<Long, List<StockIssueLine>> ls = new HashMap<>();
        if (!all.isEmpty()) for (StockIssueLine l : issueLines.findByIssueIdIn(all.stream().map(i -> i.id).toList())) ls.computeIfAbsent(l.issueId, k -> new ArrayList<>()).add(l);
        Map<Long, Lookups.JobRef> jobs = lookups.jobMap();
        List<IssueRow> rows = new ArrayList<>();
        for (StockIssue i : all) {
            BigDecimal t = BigDecimal.ZERO;
            for (StockIssueLine l : ls.getOrDefault(i.id, List.of())) t = t.add(l.getAmount());
            t = t.add(i.getMarkup());
            rows.add(new IssueRow(i, jobs.get(i.jobOrderId), t, ls.getOrDefault(i.id, List.of()).size()));
        }
        model.addAttribute("rows", rows);
        model.addAttribute("placeMap", offices.byId());
        model.addAttribute("costByJob", inventory.materialCostByJobOrder());
        model.addAttribute("activePage", "stock-issuance");
        return "inv-issues";
    }

    @GetMapping("/StockIssuance/new")
    @Transactional(readOnly = true)
    public String newIssue(@RequestParam(required = false) Long jobOrder, Model model) {
        model.addAttribute("jobOrders", lookups.openJobOrders());
        places(model);
        model.addAttribute("jobOrderId", jobOrder);
        model.addAttribute("materials", materials.findByActiveTrueOrderByNameAsc().stream().filter(m -> m.onHand.signum() > 0).toList());
        model.addAttribute("employees", employees.findByActiveTrue().stream().sorted(Comparator.comparing(Employee::getFullName)).toList());
        model.addAttribute("today", LocalDate.now().toString());
        model.addAttribute("activePage", "stock-issuance");
        return "inv-issue-form";
    }

    @PostMapping("/StockIssuance")
    public String saveIssue(@RequestParam(required = false) String jobOrderId, @RequestParam(required = false) String issuedOn,
                            @RequestParam(required = false) String issuedTo, @RequestParam(required = false) String purpose,
                            @RequestParam(name = "line_material", required = false) List<String> mat,
                            @RequestParam(name = "line_qty", required = false) List<String> qty,
                            @RequestParam(name = "line_batch", required = false) List<String> batch, @RequestParam(required = false) String officeId,
                            @RequestParam(required = false) String markupPct, RedirectAttributes ra) {
        StockIssue i = new StockIssue();
        i.officeId = Forms.id(officeId); i.markupPct = num(markupPct);
        if (i.markupPct != null && (i.markupPct.signum() < 0 || i.markupPct.compareTo(BigDecimal.valueOf(500)) > 0)) { ra.addFlashAttribute("error", "The markup must be from 0 to 500%."); return "redirect:/Inventory/StockIssuance/new"; }
        i.jobOrderId = Forms.id(jobOrderId);
        i.issuedOn = Optional.ofNullable(date(issuedOn)).orElse(LocalDate.now());
        i.issuedTo = cut(issuedTo, 120); i.purpose = cut(purpose, 300);
        if (i.jobOrderId == null && blank(purpose)) { ra.addFlashAttribute("error", "Choose the job order, or say what the materials are for."); return "redirect:/Inventory/StockIssuance/new"; }
        List<InventoryService.IssueLineInput> in = new ArrayList<>();
        for (int k = 0; k < size(mat, qty); k++) in.add(new InventoryService.IssueLineInput(Forms.id(at(mat, k)), num(at(qty, k)), Forms.id(at(batch, k))));
        try {
            inventory.issue(i, in, user());
            ra.addFlashAttribute("success", "Issued " + i.number + ".");
            return "redirect:/Inventory/StockIssuance/" + i.id;
        } catch (InventoryService.StockException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            return "redirect:/Inventory/StockIssuance/new" + (i.jobOrderId == null ? "" : "?jobOrder=" + i.jobOrderId);
        }
    }

    @GetMapping("/StockIssuance/{id}")
    @Transactional(readOnly = true)
    public String issue(@PathVariable Long id, Model model) {
        StockIssue i = issues.findById(id).orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        List<StockIssueLine> ls = issueLines.findByIssueId(id);
        BigDecimal t = BigDecimal.ZERO; for (StockIssueLine l : ls) t = t.add(l.getAmount());
        model.addAttribute("i", i);
        model.addAttribute("place", i.officeId == null ? null : inventory.placeName(i.officeId));
        model.addAttribute("lines", ls);
        model.addAttribute("total", t);
        model.addAttribute("materialMap", lookups.materialMap());
        model.addAttribute("job", i.jobOrderId == null ? null : lookups.jobMap().get(i.jobOrderId));
        model.addAttribute("activePage", "stock-issuance");
        return "inv-issue";
    }

    @PostMapping("/StockIssuance/{id}/void")
    public String voidIssue(@PathVariable Long id, @RequestParam(required = false) String reason, RedirectAttributes ra) {
        StockIssue i = issues.findById(id).orElse(null);
        if (i == null) return "redirect:/Inventory/StockIssuance";
        if (blank(reason)) { ra.addFlashAttribute("error", "Enter why it's being voided."); return "redirect:/Inventory/StockIssuance/" + id; }
        inventory.voidIssue(i, cut(reason, 300), user());
        ra.addFlashAttribute("success", i.number + " voided; the materials are back in stock and off the job order's cost.");
        return "redirect:/Inventory/StockIssuance/" + id;
    }

    // ================================================================ Stock adjustment

    public record AdjRow(StockAdjustment adj, Material material, Lookups.JobRef job) {}

    @GetMapping("/StockAdjustment")
    @Transactional(readOnly = true)
    public String adjustments(Model model) {
        Map<Long, Material> mats = lookups.materialMap();
        Map<Long, Lookups.JobRef> jobs = lookups.jobMap();
        List<AdjRow> rows = new ArrayList<>();
        for (StockAdjustment a : adjustments.findAllByOrderByIdDesc()) rows.add(new AdjRow(a, mats.get(a.materialId), jobs.get(a.jobOrderId)));
        model.addAttribute("rows", rows);
        model.addAttribute("materials", materials.findByActiveTrueOrderByNameAsc());
        model.addAttribute("jobOrders", lookups.jobOrders());
        model.addAttribute("places", offices.findByActiveTrueOrderBySortOrderAscIdAsc());
        model.addAttribute("today", LocalDate.now().toString());
        model.addAttribute("activePage", "stock-adjustment");
        return "inv-adjustments";
    }

    @PostMapping("/StockAdjustment")
    public String adjust(@RequestParam String materialId, @RequestParam String direction, @RequestParam String qty,
                         @RequestParam String reason, @RequestParam(required = false) String unitCost,
                         @RequestParam(required = false) String jobOrderId, @RequestParam(required = false) String note,
                         @RequestParam(required = false) String adjustedOn, @RequestParam(required = false) String officeId, RedirectAttributes ra) {
        Long mid = Forms.id(materialId);
        BigDecimal q = num(qty);
        if (mid == null || q == null || q.signum() <= 0) { ra.addFlashAttribute("error", "Choose the material and enter a quantity above zero."); return "redirect:/Inventory/StockAdjustment"; }
        String r = List.of("OPENING", "RECOUNT", "DAMAGED", "LOST", "RETURNED", "OTHER").contains(reason) ? reason : "OTHER";
        if (blank(note) && !"OPENING".equals(r)) { ra.addFlashAttribute("error", "Enter a short note on what happened."); return "redirect:/Inventory/StockAdjustment"; }
        BigDecimal signed = "out".equals(direction) ? q.negate() : q;
        try {
            StockAdjustment a = inventory.adjust(mid, signed, num(unitCost), r, Forms.id(jobOrderId), cut(note, 300), date(adjustedOn), user(), Forms.id(officeId));
            ra.addFlashAttribute("success", a.number + " saved; stock is updated.");
        } catch (InventoryService.StockException ex) { ra.addFlashAttribute("error", ex.getMessage()); }
        return "redirect:/Inventory/StockAdjustment";
    }

    // ================================================================ Transfers between locations

    @org.springframework.beans.factory.annotation.Autowired private StockTransferRepository transfers;

    public record TransferRow(StockTransfer transfer, String from, String to, List<StockMovement> lines) {}

    @GetMapping("/Transfers")
    @Transactional(readOnly = true)
    public String transfers(Model model) {
        List<StockTransfer> all = transfers.findTop200ByOrderByIdDesc();
        Map<String, List<StockMovement>> by = new HashMap<>();
        if (!all.isEmpty()) for (StockMovement s : movements.findByRefNoInOrderByIdAsc(all.stream().map(t -> t.number).toList())) if (s.qty.signum() > 0) by.computeIfAbsent(s.refNo, k -> new ArrayList<>()).add(s);
        List<TransferRow> rows = new ArrayList<>();
        for (StockTransfer t : all) rows.add(new TransferRow(t, inventory.placeName(t.fromOffice), inventory.placeName(t.toOffice), by.getOrDefault(t.number, List.of())));
        model.addAttribute("rows", rows);
        model.addAttribute("materialMap", lookups.materialMap());
        model.addAttribute("materials", materials.findByActiveTrueOrderByNameAsc().stream().filter(m -> m.onHand.signum() > 0).toList());
        places(model);
        model.addAttribute("today", LocalDate.now().toString());
        model.addAttribute("activePage", "stock-transfer");
        return "inv-transfers";
    }

    @PostMapping("/Transfers")
    public String saveTransfer(@RequestParam(required = false) String officeId, @RequestParam(required = false) String toOffice, @RequestParam(required = false) String movedOn,
                               @RequestParam(required = false) String receivedBy, @RequestParam(required = false) String note,
                               @RequestParam(name = "line_material", required = false) List<String> mat, @RequestParam(name = "line_qty", required = false) List<String> qty,
                               @RequestParam(name = "line_batch", required = false) List<String> batch, RedirectAttributes ra) {
        StockTransfer t = new StockTransfer();
        t.fromOffice = Forms.id(officeId); t.toOffice = Forms.id(toOffice); t.movedOn = Optional.ofNullable(date(movedOn)).orElse(LocalDate.now());
        t.receivedBy = cut(receivedBy, 120); t.note = cut(note, 300);
        List<InventoryService.IssueLineInput> in = new ArrayList<>();
        for (int k = 0; k < size(mat, qty); k++) in.add(new InventoryService.IssueLineInput(Forms.id(at(mat, k)), num(at(qty, k)), Forms.id(at(batch, k))));
        try { inventory.transfer(t, in, user()); ra.addFlashAttribute("success", t.number + " saved: moved from " + inventory.placeName(t.fromOffice) + " to " + inventory.placeName(t.toOffice) + "."); }
        catch (InventoryService.StockException ex) { ra.addFlashAttribute("error", ex.getMessage()); }
        return "redirect:/Inventory/Transfers";
    }

    // ================================================================ Warehouse report: what was issued, to whom, at what price

    public record WarehouseRow(StockIssue issue, Lookups.JobRef job, String place, int items, BigDecimal cost, BigDecimal markup, BigDecimal charged) {}
    public record WarehouseSum(String label, BigDecimal cost, BigDecimal markup, BigDecimal charged) {}

    @GetMapping("/WarehouseReport")
    @Transactional(readOnly = true)
    public String warehouseReport(@RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        LocalDate t = Optional.ofNullable(date(to)).orElse(LocalDate.now()), f = Optional.ofNullable(date(from)).orElse(t.withDayOfMonth(1));
        List<StockIssue> list = issues.findByIssuedOnBetweenAndVoidedFalseOrderByIssuedOnAscIdAsc(f, t);
        Map<Long, BigDecimal> cost = new HashMap<>(); Map<Long, Integer> n = new HashMap<>();
        if (!list.isEmpty()) for (StockIssueLine l : issueLines.findByIssueIdIn(list.stream().map(i -> i.id).toList())) { cost.merge(l.issueId, l.getAmount(), BigDecimal::add); n.merge(l.issueId, 1, Integer::sum); }
        Map<Long, Lookups.JobRef> jobs = lookups.jobMap();
        List<WarehouseRow> rows = new ArrayList<>();
        Map<String, BigDecimal[]> sums = new LinkedHashMap<>();
        BigDecimal toJobs = BigDecimal.ZERO, admin = BigDecimal.ZERO, markup = BigDecimal.ZERO;
        for (StockIssue i : list) {
            BigDecimal c = cost.getOrDefault(i.id, BigDecimal.ZERO), all = c.add(i.getMarkup());
            Lookups.JobRef j = i.jobOrderId == null ? null : jobs.get(i.jobOrderId);
            rows.add(new WarehouseRow(i, j, inventory.placeName(i.officeId), n.getOrDefault(i.id, 0), c, i.getMarkup(), all));
            BigDecimal[] s = sums.computeIfAbsent(i.jobOrderId == null ? "Admin expense (no job order)" : j == null ? "Job order" : j.label(), k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            s[0] = s[0].add(c); s[1] = s[1].add(i.getMarkup()); s[2] = s[2].add(all);
            if (i.jobOrderId == null) admin = admin.add(c); else toJobs = toJobs.add(all);
            markup = markup.add(i.getMarkup());
        }
        model.addAttribute("rows", rows);
        model.addAttribute("sums", sums.entrySet().stream().map(e -> new WarehouseSum(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2])).sorted(Comparator.comparing(WarehouseSum::charged).reversed()).toList());
        model.addAttribute("toJobs", toJobs); model.addAttribute("admin", admin); model.addAttribute("markup", markup);
        model.addAttribute("from", f); model.addAttribute("to", t);
        model.addAttribute("activePage", "warehouse-report");
        return "inv-warehouse-report";
    }

    // ================================================================ Tools & equipment

    public record ToolOut(ToolIssue issue, Lookups.JobRef job) {}
    public record ToolRow(Tool tool, List<ToolOut> outs, int available) {
        public String status() { return "AVAILABLE".equals(tool.status) && available < 1 ? "MAINTENANCE" : tool.status; }
        public boolean canIssue() { return "AVAILABLE".equals(tool.status) && available > 0; }
    }

    private int piecesOut(Long toolId) { return toolIssues.findByToolIdOrderByIdDesc(toolId).stream().filter(ToolIssue::isOut).mapToInt(ToolIssue::pieces).sum(); }
    /** A set is "issued" only when nothing of it is left to issue. */
    private static void refreshSet(Tool t, int out) {
        boolean none = out > 0 && t.pieces() - out - t.inRepair() <= 0;
        if (none && "AVAILABLE".equals(t.status)) t.status = "ISSUED";
        else if (!none && "ISSUED".equals(t.status)) t.status = "AVAILABLE";
    }
    /** A whole number of pieces, or null when it is not one. */
    private static Integer pieces(String s) {
        BigDecimal n = num(s);
        try { return n == null || n.signum() < 0 || n.compareTo(BigDecimal.valueOf(1_000_000)) > 0 ? null : n.intValueExact(); } catch (ArithmeticException e) { return null; }
    }

    @GetMapping("/ToolsAndEquipments")
    @Transactional(readOnly = true)
    public String tools(@RequestParam(required = false) Long history, Model model) {
        Map<Long, Lookups.JobRef> jobs = lookups.jobMap();
        Map<Long, List<ToolOut>> out = new HashMap<>();
        for (ToolIssue t : toolIssues.findByReturnedOnIsNull().stream().sorted(Comparator.comparing(x -> x.id)).toList()) out.computeIfAbsent(t.toolId, k -> new ArrayList<>()).add(new ToolOut(t, jobs.get(t.jobOrderId)));
        List<ToolRow> rows = new ArrayList<>();
        int issued = 0, overdue = 0, due = 0, pieces = 0;
        for (Tool t : tools.findAllByOrderByTagAsc()) {
            List<ToolOut> o = out.getOrDefault(t.id, List.of());
            int n = o.stream().mapToInt(x -> x.issue().pieces()).sum();
            rows.add(new ToolRow(t, o, Math.max(0, t.pieces() - n - t.inRepair())));
            issued += n; if (!"RETIRED".equals(t.status)) pieces += t.pieces();
            for (ToolOut x : o) if (x.issue().isOverdue()) overdue++;
            if (t.isMaintenanceDue()) due++;
        }
        model.addAttribute("rows", rows);
        model.addAttribute("places", offices.findByActiveTrueOrderBySortOrderAscIdAsc());
        model.addAttribute("placeMap", offices.byId());
        model.addAttribute("pieceCount", pieces);
        model.addAttribute("issuedCount", issued);
        model.addAttribute("overdueCount", overdue);
        model.addAttribute("maintenanceCount", due);
        model.addAttribute("jobOrders", lookups.openJobOrders());
        model.addAttribute("employees", employees.findByActiveTrue().stream().sorted(Comparator.comparing(Employee::getFullName)).toList());
        model.addAttribute("today", LocalDate.now().toString());
        if (history != null) {
            model.addAttribute("historyTool", tools.findById(history).orElse(null));
            model.addAttribute("historyRows", toolIssues.findByToolIdOrderByIdDesc(history));
            model.addAttribute("jobMap", jobs);
        }
        model.addAttribute("activePage", "tools-equipment");
        return "inv-tools";
    }

    @PostMapping("/ToolsAndEquipments")
    @Transactional
    public String saveTool(@RequestParam(required = false) Long id, @RequestParam String tag, @RequestParam String name,
                           @RequestParam(required = false) String category, @RequestParam(required = false) String brandModel,
                           @RequestParam(required = false) String serialNumber, @RequestParam(required = false) String purchaseDate,
                           @RequestParam(required = false) String cost, @RequestParam(required = false) String condition,
                           @RequestParam(required = false) String location, @RequestParam(required = false) String nextMaintenance,
                           @RequestParam(required = false) String status, @RequestParam(required = false) String notes, @RequestParam(required = false) String officeId,
                           @RequestParam(required = false) String quantity, @RequestParam(required = false) String repairQty, RedirectAttributes ra) {
        if (blank(tag) || blank(name)) { ra.addFlashAttribute("error", "Enter the asset tag and the name."); return "redirect:/Inventory/ToolsAndEquipments"; }
        Tool t = id == null ? new Tool() : tools.lockById(id).orElse(null);
        if (t == null) return "redirect:/Inventory/ToolsAndEquipments";
        String tg = cut(tag, 40).toUpperCase();
        if (!tg.equals(t.tag) && tools.existsByTag(tg)) { ra.addFlashAttribute("error", "Asset tag " + tg + " is already used."); return "redirect:/Inventory/ToolsAndEquipments"; }
        if (status == null) status = ""; // not sent while everything is out
        if (condition == null) condition = "";
        int out = id == null ? 0 : piecesOut(id);
        Integer qty = blank(quantity) ? Integer.valueOf(t.pieces()) : pieces(quantity), rep = blank(repairQty) ? Integer.valueOf(0) : pieces(repairQty);
        String bad = qty == null || qty < 1 ? "Enter the quantity as a whole number, 1 or more."
                : rep == null ? "Enter the pieces in repair as a whole number."
                : qty > 1 && out + rep > qty ? "The quantity can't be less than what is out (" + out + ") and in repair (" + rep + ")."
                : qty < out ? "The quantity can't be less than what is out (" + out + ")."
                : t.isSet() && out > 0 && List.of("MAINTENANCE", "RETIRED").contains(status) && !status.equals(t.status) ? out + " of " + tg + " are still out. Return them first, or enter the pieces in repair." : null;
        if (bad != null) { ra.addFlashAttribute("error", bad); return "redirect:/Inventory/ToolsAndEquipments"; }
        t.quantity = qty; t.repairQty = qty > 1 && rep > 0 ? rep : null;
        t.tag = tg; t.name = cut(name, 160); t.category = cut(category, 80); t.brandModel = cut(brandModel, 120); t.serialNumber = cut(serialNumber, 80);
        t.purchaseDate = date(purchaseDate); t.cost = num(cost); t.officeId = Forms.id(officeId); t.location = cut(location, 120); t.nextMaintenance = date(nextMaintenance); t.notes = cut(notes, 600);
        if (List.of("GOOD", "FAIR", "NEEDS_REPAIR").contains(condition)) t.condition = condition;
        if (!"ISSUED".equals(t.status) && List.of("AVAILABLE", "MAINTENANCE", "RETIRED").contains(status)) t.status = status;
        refreshSet(t, out);
        tools.save(t);
        ra.addFlashAttribute("success", (id == null ? "Added " : "Saved ") + t.tag + " " + t.name + ".");
        return "redirect:/Inventory/ToolsAndEquipments";
    }

    @PostMapping("/ToolsAndEquipments/{id}/issue")
    @Transactional
    public String issueTool(@PathVariable Long id, @RequestParam(required = false) String employeeId, @RequestParam(required = false) String issuedTo,
                            @RequestParam(required = false) String jobOrderId, @RequestParam(required = false) String issuedOn,
                            @RequestParam(required = false) String expectedReturn, @RequestParam(required = false) String notes,
                            @RequestParam(required = false) String qty, RedirectAttributes ra) {
        Tool t = tools.lockById(id).orElse(null);
        if (t == null) return "redirect:/Inventory/ToolsAndEquipments";
        if (!"AVAILABLE".equals(t.status)) { ra.addFlashAttribute("error", t.tag + " is " + t.status.toLowerCase().replace('_', ' ') + " and can't be issued."); return "redirect:/Inventory/ToolsAndEquipments"; }
        int out = piecesOut(id), left = t.pieces() - out - t.inRepair();
        Integer q = blank(qty) ? Integer.valueOf(1) : pieces(qty);
        if (q == null || q < 1) { ra.addFlashAttribute("error", "Enter how many pieces, as a whole number."); return "redirect:/Inventory/ToolsAndEquipments"; }
        if (q > left) { ra.addFlashAttribute("error", "Only " + Math.max(0, left) + " of " + t.tag + " " + t.name + " can be issued."); return "redirect:/Inventory/ToolsAndEquipments"; }
        Long eid = Forms.id(employeeId);
        String who = eid != null ? employees.findById(eid).map(Employee::getFullName).orElse(null) : cut(issuedTo, 160);
        if (blank(who)) { ra.addFlashAttribute("error", "Choose who receives it."); return "redirect:/Inventory/ToolsAndEquipments"; }
        ToolIssue ti = new ToolIssue();
        ti.toolId = id; ti.employeeId = eid; ti.issuedTo = who; ti.jobOrderId = Forms.id(jobOrderId);
        ti.issuedOn = Optional.ofNullable(date(issuedOn)).orElse(LocalDate.now()); ti.expectedReturn = date(expectedReturn);
        ti.notes = cut(notes, 300); ti.issuedBy = user(); ti.qty = q;
        toolIssues.save(ti);
        refreshSet(t, out + q); tools.save(t);
        ra.addFlashAttribute("success", (t.isSet() ? q + " of " : "") + t.tag + " issued to " + who + "." + (t.isSet() ? " " + (left - q) + " left." : ""));
        return "redirect:/Inventory/ToolsAndEquipments";
    }

    @PostMapping("/ToolsAndEquipments/{id}/return")
    @Transactional
    public String returnTool(@PathVariable Long id, @RequestParam(required = false) String returnedOn, @RequestParam(defaultValue = "GOOD") String condition,
                             @RequestParam(required = false) String notes, @RequestParam(required = false) String issueId,
                             @RequestParam(required = false) String qty, RedirectAttributes ra) {
        Tool t = tools.lockById(id).orElse(null);
        if (t == null) return "redirect:/Inventory/ToolsAndEquipments";
        ToolIssue ti = toolIssues.findByToolIdOrderByIdDesc(id).stream().filter(x -> x.isOut() && (blank(issueId) || x.id.equals(Forms.id(issueId)))).findFirst().orElse(null);
        if (ti == null) { ra.addFlashAttribute("error", t.tag + " isn't checked out."); return "redirect:/Inventory/ToolsAndEquipments"; }
        Integer q = blank(qty) ? Integer.valueOf(ti.pieces()) : pieces(qty);
        if (q == null || q < 1 || q > ti.pieces()) { ra.addFlashAttribute("error", "Enter how many came back, from 1 to " + ti.pieces() + "."); return "redirect:/Inventory/ToolsAndEquipments"; }
        int still = ti.pieces() - q;
        if (still > 0) { // only some came back: they get their own returned record, the rest stays out
            ti.qty = still; toolIssues.save(ti);
            ToolIssue b = new ToolIssue();
            b.toolId = ti.toolId; b.employeeId = ti.employeeId; b.issuedTo = ti.issuedTo; b.jobOrderId = ti.jobOrderId; b.issuedOn = ti.issuedOn;
            b.expectedReturn = ti.expectedReturn; b.notes = ti.notes; b.issuedBy = ti.issuedBy; b.createdAt = ti.createdAt; b.qty = q;
            ti = b;
        }
        ti.returnedOn = Optional.ofNullable(date(returnedOn)).orElse(LocalDate.now());
        ti.returnCondition = List.of("GOOD", "FAIR", "NEEDS_REPAIR").contains(condition) ? condition : "GOOD";
        if (!blank(notes)) ti.notes = cut((ti.notes == null ? "" : ti.notes + " · ") + "Return: " + notes.trim(), 300);
        ti.receivedBy = user();
        toolIssues.saveAndFlush(ti);
        if (t.isSet()) {
            boolean broken = "NEEDS_REPAIR".equals(ti.returnCondition);
            if (broken) t.repairQty = t.inRepair() + q;
            refreshSet(t, piecesOut(id));
            tools.save(t);
            ra.addFlashAttribute("success", q + " of " + t.tag + " returned" + (broken ? " and set to repair" : "") + "." + (still > 0 ? " " + still + " still with " + ti.issuedTo + "." : ""));
            return "redirect:/Inventory/ToolsAndEquipments";
        }
        t.condition = ti.returnCondition;
        t.status = "NEEDS_REPAIR".equals(ti.returnCondition) ? "MAINTENANCE" : "AVAILABLE";
        tools.save(t);
        ra.addFlashAttribute("success", t.tag + " returned" + ("MAINTENANCE".equals(t.status) ? " and set to maintenance." : "."));
        return "redirect:/Inventory/ToolsAndEquipments";
    }
}
