package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.AccessModule;
import com.asmsi.admin_system.entity.DepartmentAccess;
import com.asmsi.admin_system.entity.OrganizationNode;
import com.asmsi.admin_system.repository.DepartmentAccessRepository;
import com.asmsi.admin_system.repository.OrganizationNodeRepository;
import com.asmsi.admin_system.service.AccessService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.*;

/**
 * Administration → Department Access: which modules each department gets by default.
 * Departments come from the boxes on the Organizational Chart. Admin-only (/Admin/** in SecurityConfig).
 */
@Controller
public class DepartmentAccessController {

    private final DepartmentAccessRepository departments;
    private final OrganizationNodeRepository nodes;
    private final AccessService accessService;

    public DepartmentAccessController(DepartmentAccessRepository departments, OrganizationNodeRepository nodes,
                                      AccessService accessService) {
        this.departments = departments;
        this.nodes = nodes;
        this.accessService = accessService;
    }

    public record Row(String name, Set<String> modules, boolean saved, long people, long accounts, boolean onChart, Set<String> off, List<String> heads, Set<String> headModules) {
        public int offCount() { int n = 0; for (var i : com.asmsi.admin_system.service.PortalPages.all()) if (modules.contains(i.module().name()) && off.contains(i.path())) n++; return n; }
    }

    @GetMapping("/Admin/DepartmentAccess")
    public String page(Model model) {
        Map<String, String> names = new TreeMap<>();
        Map<String, long[]> counts = new HashMap<>();
        for (OrganizationNode n : nodes.findAll()) {
            if (n.isResigned() || n.getDepartment() == null || n.getDepartment().isBlank()) continue;
            String key = DepartmentAccess.keyOf(n.getDepartment());
            names.putIfAbsent(key, n.getDepartment().trim().replaceAll("\\s+", " "));
            long[] c = counts.computeIfAbsent(key, k -> new long[2]);
            if (n.getPersonName() != null && !n.getPersonName().isBlank()) c[0]++;
            if (n.getAccountUserId() != null) c[1]++;
        }
        Map<String, DepartmentAccess> saved = new HashMap<>();
        departments.findAll().forEach(d -> saved.put(d.getDepartmentKey(), d));
        saved.forEach((k, d) -> names.putIfAbsent(k, d.getDepartmentName()));

        names.putIfAbsent("safety", "Safety"); // always offered; starts with what Engineering can open
        Map<String, List<String>> heads = accessService.headNames();
        List<Row> rows = new ArrayList<>();
        names.forEach((key, name) -> {
            DepartmentAccess d = saved.get(key);
            Set<AccessModule> mods = accessService.departmentModules(name);
            Set<String> keys = new HashSet<>();
            mods.forEach(m -> keys.add(m.name()));
            long[] c = counts.getOrDefault(key, new long[2]);
            rows.add(new Row(name, keys, d != null, c[0], c[1], counts.containsKey(key), accessService.departmentOff(name), heads.getOrDefault(key, List.of()),
                    accessService.headModules(name, d).stream().map(AccessModule::name).collect(java.util.stream.Collectors.toSet())));
        });

        model.addAttribute("activePage", "department-access");
        model.addAttribute("rows", rows);
        model.addAttribute("modules", AccessModule.values());
        model.addAttribute("pages", com.asmsi.admin_system.service.PortalPages.byModule());
        model.addAttribute("unsaved", rows.stream().filter(r -> !r.saved()).count());
        return "department-access";
    }

    /** Takes a department that is no longer on the org chart off the list. */
    @PostMapping("/Admin/DepartmentAccess/remove")
    @Transactional
    public String remove(@org.springframework.web.bind.annotation.RequestParam String name, RedirectAttributes flash) {
        String key = DepartmentAccess.keyOf(name), back = "redirect:/Admin/DepartmentAccess";
        DepartmentAccess d = departments.findByDepartmentKey(key).orElse(null);
        if (d == null) return back;
        if (nodes.findAll().stream().anyMatch(n -> !n.isResigned() && DepartmentAccess.keyOf(n.getDepartment()).equals(key))) {
            flash.addFlashAttribute("error", d.getDepartmentName() + " is on the org chart, so it stays here.");
            return back;
        }
        long left = accessService.stillUsing(name);
        if (left > 0) {
            flash.addFlashAttribute("error", left + (left == 1 ? " person" : " people") + " from " + d.getDepartmentName() + " without a box on the org chart still open their pages through it. Put them in a box first.");
            return back;
        }
        departments.delete(d);
        accessService.changed();
        flash.addFlashAttribute("success", d.getDepartmentName() + " was removed from the list.");
        return back;
    }

    @PostMapping("/Admin/DepartmentAccess")
    @Transactional
    public String save(HttpServletRequest request, RedirectAttributes flash) {
        int count = 0;
        for (int i = 0; i < 500; i++) {
            String name = request.getParameter("dept_" + i);
            if (name == null) break;
            String key = DepartmentAccess.keyOf(name);
            if (key.isEmpty()) continue;
            Set<AccessModule> mods = EnumSet.noneOf(AccessModule.class);
            String[] values = request.getParameterValues("mods_" + i);
            if (values != null) for (String v : values) { AccessModule m = AccessModule.parse(v); if (m != null) mods.add(m); }
            DepartmentAccess d = departments.findByDepartmentKey(key).orElseGet(DepartmentAccess::new);
            d.setDepartmentKey(key);
            d.setDepartmentName(name.trim());
            d.setModules(AccessService.join(mods));
            d.setSalesSet(true);
            if (request.getParameter("headShown_" + i) != null) {
                Set<AccessModule> head = EnumSet.noneOf(AccessModule.class);
                String[] on = request.getParameterValues("head_" + i);
                if (on != null) for (String v : on) { AccessModule m = AccessModule.parse(v); if (m != null) head.add(m); }
                d.setHeadModules(AccessService.join(head));
            }
            if (request.getParameter("pagesShown_" + i) != null) {
                String[] on = request.getParameterValues("pages_" + i);
                d.setPagesOff(com.asmsi.admin_system.service.PortalPages.offFrom(on == null ? List.of() : List.of(on)));
            }
            departments.save(d);
            count++;
        }
        accessService.changed();
        flash.addFlashAttribute("success", "Saved access for " + count + (count == 1 ? " department" : " departments")
                + ". People who follow their department get the new access on their next page load.");
        return "redirect:/Admin/DepartmentAccess";
    }
}
