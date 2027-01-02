package com.asmsi.admin_system.inventory;

import com.asmsi.admin_system.accounting.ExpenseOfficeRepository;
import com.asmsi.admin_system.entity.AccessModule;
import com.asmsi.admin_system.entity.Employee;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.EmployeeRepository;
import com.asmsi.admin_system.service.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

import static com.asmsi.admin_system.inventory.Forms.*;

/**
 * Service vehicles: the daily checklist of the guard or warehouse, and the repairs with their cost. The vehicles are the
 * tools and equipment of the category "Vehicles"; repairs can be kept for any other tool too. Follows the Inventory access,
 * and the repairs are a page of their own so that they can be switched off for the guards.
 */
@Controller
@RequestMapping("/Vehicles")
public class VehicleController {

    /** The items of form CBM-CD-024. */
    static final List<String> ITEMS = List.of("Check-up engine", "Cleanliness (inside and outside)", "4 tires / tire pressure", "All lights", "Fluid, oil etc.",
            "Spare tire", "Jack", "Emergency flares", "Dents / scratches (OK = no new ones)", "Owner's manual / documents");
    static final String CATEGORY = "Vehicles";
    private static final int SHOWN = 300;

    private final ToolRepository tools;
    private final ToolIssueRepository toolIssues;
    private final VehicleCheckRepository checks;
    private final VehicleRepairRepository repairs;
    private final ExpenseOfficeRepository offices;
    private final EmployeeRepository employees;
    private final InventoryService numbers;
    private final AttachmentService files;
    private final NoticeService notices;
    private final AuthUtil auth;

    public VehicleController(ToolRepository tools, ToolIssueRepository toolIssues, VehicleCheckRepository checks, VehicleRepairRepository repairs, ExpenseOfficeRepository offices,
                             EmployeeRepository employees, InventoryService numbers, AttachmentService files, NoticeService notices, AuthUtil auth) {
        this.tools = tools; this.toolIssues = toolIssues; this.checks = checks; this.repairs = repairs; this.offices = offices;
        this.employees = employees; this.numbers = numbers; this.files = files; this.notices = notices; this.auth = auth;
    }

    static boolean isVehicle(Tool t) { return t.category != null && t.category.toLowerCase(Locale.ROOT).contains("vehicle"); }
    private List<Tool> vehicles() { return tools.findAllByOrderByTagAsc().stream().filter(t -> isVehicle(t) && !"RETIRED".equals(t.status)).toList(); }
    private Tool tool(Long id) { return tools.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)); }
    private static ResponseStatusException gone() { return new ResponseStatusException(HttpStatus.NOT_FOUND); }

    // ---------------------------------------------------------------- daily checklist

    public record VehicleRow(Tool tool, VehicleCheck last, boolean today, boolean repairing) {}

    @GetMapping
    @Transactional(readOnly = true)
    public String overview(Model model) {
        LocalDate today = LocalDate.now();
        Map<Long, VehicleCheck> last = new HashMap<>();
        for (VehicleCheck c : checks.lastOfEach()) last.put(c.toolId, c);
        Set<Long> open = new HashSet<>();
        repairs.findByFinishedOnIsNull().forEach(r -> open.add(r.toolId));
        List<VehicleRow> rows = vehicles().stream().map(t -> { VehicleCheck c = last.get(t.id); return new VehicleRow(t, c, c != null && c.checkedOn.equals(today), open.contains(t.id) || "MAINTENANCE".equals(t.status)); }).toList();
        model.addAttribute("rows", rows);
        model.addAttribute("todayCount", rows.stream().filter(VehicleRow::today).count());
        model.addAttribute("outCount", rows.stream().filter(r -> r.last() != null && r.last().isOut()).count());
        model.addAttribute("badCount", rows.stream().filter(r -> r.last() != null && r.last().badCount > 0).count());
        model.addAttribute("repairCount", rows.stream().filter(VehicleRow::repairing).count());
        model.addAttribute("placeMap", offices.byId());
        model.addAttribute("places", offices.findByActiveTrueOrderBySortOrderAscIdAsc());
        model.addAttribute("activePage", "vehicles");
        return "vehicles";
    }

    @PostMapping("/add")
    @Transactional
    public String add(@RequestParam(required = false) String tag, @RequestParam(required = false) String name, @RequestParam(required = false) String brandModel,
                      @RequestParam(required = false) String officeId, RedirectAttributes ra) {
        if (blank(tag) || blank(name)) { ra.addFlashAttribute("error", "Enter the plate number and the name."); return "redirect:/Vehicles"; }
        String tg = cut(tag, 40).toUpperCase(Locale.ROOT);
        if (tools.existsByTag(tg)) { ra.addFlashAttribute("error", tg + " is already in Tools & Equipment. Set its category to Vehicles there."); return "redirect:/Vehicles"; }
        Tool t = new Tool();
        t.tag = tg; t.name = cut(name, 160); t.brandModel = cut(brandModel, 120); t.category = CATEGORY; t.officeId = id(officeId); t.quantity = 1;
        tools.save(t);
        ra.addFlashAttribute("success", "Added " + t.tag + " " + t.name + ".");
        return "redirect:/Vehicles";
    }

    /** Corrects what was typed when the vehicle was added. */
    @PostMapping("/{id}/edit")
    @Transactional
    public String edit(@PathVariable Long id, @RequestParam(required = false) String tag, @RequestParam(required = false) String name, @RequestParam(required = false) String brandModel,
                       @RequestParam(required = false) String officeId, RedirectAttributes ra) {
        adminOnly("edit a vehicle here");
        Tool t = tools.lockById(id).orElseThrow(VehicleController::gone);
        if (blank(tag) || blank(name)) { ra.addFlashAttribute("error", "Enter the plate number and the name."); return "redirect:/Vehicles"; }
        String tg = cut(tag, 40).toUpperCase(Locale.ROOT);
        if (!tg.equals(t.tag) && tools.existsByTag(tg)) { ra.addFlashAttribute("error", tg + " is already in Tools & Equipment."); return "redirect:/Vehicles"; }
        t.tag = tg; t.name = cut(name, 160); t.brandModel = cut(brandModel, 120); t.officeId = id(officeId);
        tools.save(t);
        ra.addFlashAttribute("success", "Saved " + t.tag + " " + t.name + ".");
        return "redirect:/Vehicles";
    }

    /** Takes a tool or vehicle added by mistake off the register. One that was used keeps its history, so it is retired instead. */
    @PostMapping("/{id}/delete")
    @Transactional
    public String delete(@PathVariable Long id, @RequestParam(defaultValue = "") String from, RedirectAttributes ra) {
        adminOnly("delete a tool or vehicle");
        String back = "tools".equals(from) ? "redirect:/Inventory/ToolsAndEquipments" : "redirect:/Vehicles";
        Tool t = tools.lockById(id).orElse(null);
        if (t == null) return back; // already deleted
        List<String> used = new ArrayList<>();
        if (toolIssues.existsByToolId(id)) used.add("issued before");
        if (checks.existsByToolId(id)) used.add("on a vehicle checklist");
        if (repairs.existsByToolId(id)) used.add("on a repair record");
        if (!used.isEmpty()) {
            ra.addFlashAttribute("error", "Can't delete " + t.tag + " " + t.name + ": it was " + String.join(" and ", used) + ", so its history must stay. In Tools & Equipment, edit it and set the status to Retired instead.");
            return back;
        }
        tools.delete(t);
        ra.addFlashAttribute("success", "Deleted " + t.tag + " " + t.name + ".");
        return back;
    }

    private void adminOnly(String what) {
        if (!AccessService.isAdminRole(auth.getCurrentUser().getRole())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an administrator can " + what + ".");
    }

    @GetMapping("/check")
    @Transactional(readOnly = true)
    public String form(@RequestParam(required = false) Long vehicle, Model model) {
        Map<String, String> draft = new HashMap<>();
        if (vehicle != null) {
            draft.put("vehicle", vehicle.toString());
            VehicleCheck last = checks.lastOfEach().stream().filter(c -> c.toolId.equals(vehicle)).reduce((a, b) -> b).orElse(null);
            draft.put("direction", last != null && last.isOut() ? "IN" : "OUT");
            if (last != null && last.isOut()) draft.put("driver", last.driver);
            tools.findById(vehicle).ifPresent(t -> { if (t.officeId != null) draft.put("officeId", t.officeId.toString()); });
        }
        return form(draft, model);
    }

    private String form(Map<String, String> draft, Model model) {
        model.addAttribute("draft", draft);
        model.addAttribute("vehicles", vehicles());
        model.addAttribute("checker", auth.getCurrentUser().getName());
        model.addAttribute("items", ITEMS);
        model.addAttribute("today", LocalDate.now());
        model.addAttribute("places", offices.findByActiveTrueOrderBySortOrderAscIdAsc());
        model.addAttribute("drivers", employees.findByActiveTrue().stream().filter(e -> e.getFullName() != null)
                .sorted(Comparator.comparing((Employee e) -> !e.isDriver()).thenComparing(Employee::getFullName)).map(Employee::getFullName).toList());
        model.addAttribute("activePage", "vehicles");
        return "vehicle-check-form";
    }

    /** Each item is answered: r0, r1 … (OK, BAD, NA) and n0, n1 … what is wrong. */
    @PostMapping("/check")
    @Transactional
    public String save(@RequestParam(required = false) String signatureData, @RequestParam(name = "files", required = false) List<MultipartFile> uploads,
                       HttpServletRequest q, Model model, RedirectAttributes ra) throws IOException {
        User me = auth.getCurrentUser();
        try {
            Long vid = id(q.getParameter("vehicle"));
            Tool t = vid == null ? null : tools.findById(vid).orElse(null);
            if (t == null || !isVehicle(t)) throw new IllegalArgumentException("Choose the vehicle.");
            VehicleCheck c = new VehicleCheck();
            c.toolId = t.id; c.checkedOn = date(q.getParameter("checkedOn")); c.direction = q.getParameter("direction");
            if (c.checkedOn == null || c.checkedOn.isAfter(LocalDate.now())) throw new IllegalArgumentException("Enter the date. It can't be after today.");
            if (!"OUT".equals(c.direction) && !"IN".equals(c.direction)) throw new IllegalArgumentException("Choose Out or In.");
            c.officeId = id(q.getParameter("officeId")); c.driver = cut(q.getParameter("driver"), 160); c.odometer = odometer(q.getParameter("odometer"));
            if (c.driver == null) throw new IllegalArgumentException("Enter the driver's name.");
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < ITEMS.size(); i++) {
                String a = q.getParameter("r" + i), n = q.getParameter("n" + i);
                if (a == null || !List.of("OK", "BAD", "NA").contains(a)) throw new IllegalArgumentException("Answer every item. Missing: " + ITEMS.get(i) + ".");
                boolean bad = "BAD".equals(a);
                if (bad) c.badCount++;
                s.append(a).append('\t').append(ITEMS.get(i)).append('\t').append(bad && n != null ? Objects.requireNonNullElse(cut(n.replaceAll("\\s+", " "), 200), "") : "").append('\n');
            }
            c.results = s.toString(); c.notes = cut(q.getParameter("notes"), 1000);
            c.driverSig = SignatureImages.decodePng(signatureData);
            c.checkedBy = Objects.requireNonNullElse(cut(q.getParameter("checkedBy"), 160), me.getName()); c.recordedById = me.getId();
            files.check(uploads, false, null);
            c.number = numbers.nextNumber("inv_vehicle_check", "VC");
            checks.save(c);
            files.addOwn(AttachmentService.Owner.VEHCHECK, c.id, uploads, "Photo", me);
            if (c.badCount > 0) notices.toModule(AccessModule.INVENTORY, me, "INFO", "Vehicle " + t.tag + ": " + c.badCount + " not OK",
                    c.driver + " · " + String.join("; ", c.getBad().stream().map(VehicleCheck.Answer::item).limit(3).toList()), "/Vehicles/check/" + c.id);
            ra.addFlashAttribute("success", c.number + " saved: " + t.tag + " " + t.name + " is " + (c.isOut() ? "out" : "in") + "." + (c.badCount > 0 ? " " + c.badCount + " not OK." : " All OK."));
            return "redirect:/Vehicles";
        } catch (IllegalArgumentException e) {
            Map<String, String> draft = new HashMap<>();
            q.getParameterMap().forEach((k, v) -> { if (!"signatureData".equals(k) && v.length > 0) draft.put(k, v[0]); });
            model.addAttribute("error", e.getMessage() + " The driver has to sign again.");
            return form(draft, model);
        }
    }

    private static Integer odometer(String s) {
        BigDecimal n = num(s);
        if (blank(s)) return null;
        if (n == null || n.signum() < 0 || n.compareTo(BigDecimal.valueOf(9_999_999)) > 0) throw new IllegalArgumentException("Enter the odometer as a number of kilometers.");
        return n.setScale(0, RoundingMode.DOWN).intValue();
    }

    @GetMapping("/checks")
    @Transactional(readOnly = true)
    public String list(@RequestParam(required = false) Long vehicle, @RequestParam(required = false) String from, @RequestParam(required = false) String to, Model model) {
        LocalDate t = Optional.ofNullable(date(to)).orElse(LocalDate.now()), f = Optional.ofNullable(date(from)).orElse(t.minusDays(30));
        List<VehicleCheck> rows = checks.between(vehicle, f, t, org.springframework.data.domain.PageRequest.of(0, SHOWN));
        Map<Long, Tool> map = new HashMap<>();
        for (Tool x : tools.findAll()) map.put(x.id, x);
        model.addAttribute("rows", rows); model.addAttribute("toolMap", map); model.addAttribute("full", rows.size() == SHOWN);
        model.addAttribute("vehicles", vehicles()); model.addAttribute("vehicle", vehicle); model.addAttribute("from", f); model.addAttribute("to", t);
        model.addAttribute("placeMap", offices.byId());
        model.addAttribute("activePage", "vehicles");
        return "vehicle-checks";
    }

    @GetMapping("/check/{id}")
    @Transactional(readOnly = true)
    public String view(@PathVariable Long id, Model model) {
        VehicleCheck c = checks.findById(id).orElseThrow(VehicleController::gone);
        model.addAttribute("c", c);
        model.addAttribute("tool", tools.findById(c.toolId).orElse(null));
        model.addAttribute("place", c.officeId == null ? null : numbers.placeName(c.officeId));
        model.addAttribute("canRemove", mayRemove(c));
        model.addAttribute("activePage", "vehicles");
        return "vehicle-check";
    }

    @GetMapping("/check/{id}/signature")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> signature(@PathVariable Long id) {
        byte[] b = checks.findById(id).map(c -> c.driverSig).orElse(null);
        if (b == null) throw gone();
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore()).body(b);
    }

    private boolean mayRemove(VehicleCheck c) {
        User me = auth.getCurrentUser();
        return AccessService.isAdminRole(me.getRole()) || me.getId().equals(c.recordedById) && c.recordedAt.toLocalDate().equals(LocalDate.now());
    }

    @PostMapping("/check/{id}/remove")
    @Transactional
    public String remove(@PathVariable Long id, RedirectAttributes ra) {
        VehicleCheck c = checks.findById(id).orElseThrow(VehicleController::gone);
        if (!mayRemove(c)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an administrator can remove this, or the person who wrote it on the same day.");
        files.removeAll(AttachmentService.Owner.VEHCHECK, c.id);
        checks.delete(c);
        ra.addFlashAttribute("success", c.number + " removed.");
        return "redirect:/Vehicles";
    }

    // ---------------------------------------------------------------- repairs

    public record CostRow(Tool tool, int count, BigDecimal year, BigDecimal all, LocalDate last, boolean open) {}

    /** Every vehicle, and every other tool that was ever repaired, with what was spent on it. */
    @GetMapping("/Repairs")
    @Transactional(readOnly = true)
    public String repairs(@RequestParam(required = false) Integer year, Model model) {
        int y = year == null || year < 2000 || year > 2100 ? LocalDate.now().getYear() : year;
        Map<Long, List<VehicleRepair>> by = new HashMap<>();
        TreeSet<Integer> years = new TreeSet<>(Comparator.reverseOrder());
        years.add(LocalDate.now().getYear()); years.add(y);
        for (VehicleRepair r : repairs.findAll()) { by.computeIfAbsent(r.toolId, k -> new ArrayList<>()).add(r); years.add(r.startedOn.getYear()); }
        List<CostRow> rows = new ArrayList<>();
        BigDecimal inYear = BigDecimal.ZERO, all = BigDecimal.ZERO;
        for (Tool t : tools.findAllByOrderByTagAsc()) {
            List<VehicleRepair> l = by.getOrDefault(t.id, List.of());
            if (l.isEmpty() && (!isVehicle(t) || "RETIRED".equals(t.status))) continue;
            CostRow c = new CostRow(t, l.size(), sum(l.stream().filter(r -> r.startedOn.getYear() == y).toList()), sum(l), l.stream().map(r -> r.startedOn).max(Comparator.naturalOrder()).orElse(null), l.stream().anyMatch(VehicleRepair::isOpen));
            rows.add(c); inYear = inYear.add(c.year()); all = all.add(c.all());
        }
        rows.sort(Comparator.comparing(CostRow::year).reversed());
        model.addAttribute("rows", rows); model.addAttribute("year", y); model.addAttribute("years", years);
        model.addAttribute("inYear", inYear); model.addAttribute("all", all);
        model.addAttribute("openCount", rows.stream().filter(CostRow::open).count());
        model.addAttribute("activePage", "vehicle-repairs");
        return "vehicle-repairs";
    }

    private static BigDecimal sum(Collection<VehicleRepair> l) { return l.stream().map(VehicleRepair::getTotal).reduce(BigDecimal.ZERO, BigDecimal::add); }

    @GetMapping("/Repairs/{toolId}")
    @Transactional(readOnly = true)
    public String history(@PathVariable Long toolId, @RequestParam(required = false) Long check, Model model) {
        Tool t = tool(toolId);
        List<VehicleRepair> l = repairs.findByToolIdOrderByStartedOnDescIdDesc(toolId);
        int y = LocalDate.now().getYear();
        model.addAttribute("t", t); model.addAttribute("rows", l); model.addAttribute("year", y);
        model.addAttribute("vehicle", isVehicle(t));
        model.addAttribute("all", sum(l)); model.addAttribute("inYear", sum(l.stream().filter(r -> r.startedOn.getYear() == y).toList()));
        model.addAttribute("openCount", l.stream().filter(VehicleRepair::isOpen).count());
        model.addAttribute("receipts", files.listMany("REPAIR", l.stream().map(r -> r.id).toList()));
        // from a checklist: what was not OK is filled in as the problem
        VehicleCheck c = check == null ? null : checks.findById(check).filter(x -> x.toolId.equals(toolId)).orElse(null);
        model.addAttribute("found", c == null ? null : String.join("; ", c.getBad().stream().map(a -> a.item() + (a.note().isBlank() ? "" : ": " + a.note())).toList()));
        model.addAttribute("today", LocalDate.now());
        model.addAttribute("place", t.officeId == null ? null : numbers.placeName(t.officeId));
        model.addAttribute("activePage", "vehicle-repairs");
        return "vehicle-repair";
    }

    @PostMapping("/Repairs/{toolId}")
    @Transactional
    public String saveRepair(@PathVariable Long toolId, @RequestParam(required = false) Long id, @RequestParam(required = false) String startedOn, @RequestParam(required = false) String finishedOn,
                             @RequestParam(required = false) String problem, @RequestParam(required = false) String workDone, @RequestParam(required = false) String shop, @RequestParam(required = false) String odometer,
                             @RequestParam(required = false) String partsCost, @RequestParam(required = false) String laborCost, @RequestParam(required = false) String otherCost, @RequestParam(required = false) String receiptNo,
                             @RequestParam(name = "files", required = false) List<MultipartFile> uploads, RedirectAttributes ra) throws IOException {
        Tool t = tools.lockById(toolId).orElseThrow(VehicleController::gone);
        User me = auth.getCurrentUser();
        try {
            VehicleRepair r = id == null ? new VehicleRepair() : repairs.findById(id).filter(x -> x.toolId.equals(toolId)).orElseThrow(VehicleController::gone);
            LocalDate from = date(startedOn), done = date(finishedOn), today = LocalDate.now();
            if (from == null || from.isAfter(today)) throw new IllegalArgumentException("Enter the date it was brought for repair. It can't be after today.");
            if (done != null && (done.isBefore(from) || done.isAfter(today))) throw new IllegalArgumentException("The finish date must be from the repair date up to today.");
            if (blank(problem)) throw new IllegalArgumentException("Write what is broken.");
            if (done != null && blank(workDone)) throw new IllegalArgumentException("Write what was repaired before finishing it.");
            BigDecimal parts = cost(partsCost, "parts"), labor = cost(laborCost, "labor"), other = cost(otherCost, "other");
            Integer km = odometer(odometer);
            files.check(uploads, false, null);
            r.toolId = toolId; r.startedOn = from; r.finishedOn = done; r.problem = cut(problem, 1000); r.workDone = cut(workDone, 1000); r.shop = cut(shop, 160); r.odometer = km;
            r.partsCost = parts; r.laborCost = labor; r.otherCost = other; r.receiptNo = cut(receiptNo, 120);
            r.recordedBy = me.getName(); r.updatedAt = java.time.LocalDateTime.now();
            if (r.number == null) r.number = numbers.nextNumber("inv_repair", "VR");
            repairs.saveAndFlush(r);
            files.addOwn(AttachmentService.Owner.REPAIR, r.id, uploads, "Official receipt", me);
            status(t);
            ra.addFlashAttribute("success", r.number + " saved. " + (r.isOpen() ? t.tag + " is in maintenance until you enter the finish date." : "Total ₱" + String.format(Locale.ENGLISH, "%,.2f", r.getTotal()) + "."));
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/Vehicles/Repairs/" + toolId;
    }

    private static BigDecimal cost(String s, String what) {
        if (blank(s)) return BigDecimal.ZERO;
        BigDecimal n = num(s.replace("₱", ""));
        if (n == null || n.signum() < 0 || n.compareTo(new BigDecimal("999999999")) > 0) throw new IllegalArgumentException("Enter the " + what + " cost as an amount, 0 or more.");
        return n.setScale(2, RoundingMode.HALF_UP);
    }

    /** In maintenance while a repair is open, available again after the last one. A set of several pieces keeps its own count in repair. */
    private void status(Tool t) {
        if (t.isSet() || "RETIRED".equals(t.status)) return;
        boolean open = repairs.findByToolIdOrderByStartedOnDescIdDesc(t.id).stream().anyMatch(VehicleRepair::isOpen);
        if (open && "AVAILABLE".equals(t.status)) t.status = "MAINTENANCE";
        else if (!open && "MAINTENANCE".equals(t.status)) {
            t.status = toolIssues.findByToolIdOrderByIdDesc(t.id).stream().anyMatch(ToolIssue::isOut) ? "ISSUED" : "AVAILABLE";
            if ("NEEDS_REPAIR".equals(t.condition)) t.condition = "GOOD";
        } else return;
        tools.save(t);
    }

    @PostMapping("/Repairs/{toolId}/{id}/remove")
    @Transactional
    public String removeRepair(@PathVariable Long toolId, @PathVariable Long id, RedirectAttributes ra) {
        if (!AccessService.isAdminRole(auth.getCurrentUser().getRole())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an administrator can remove a repair.");
        VehicleRepair r = repairs.findById(id).filter(x -> x.toolId.equals(toolId)).orElseThrow(VehicleController::gone);
        files.removeAll(AttachmentService.Owner.REPAIR, r.id);
        repairs.delete(r); repairs.flush();
        tools.lockById(toolId).ifPresent(this::status);
        ra.addFlashAttribute("success", r.number + " removed.");
        return "redirect:/Vehicles/Repairs/" + toolId;
    }
}
