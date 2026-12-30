package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.service.PositionStepService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

/** Administration → Approval Summary: who approves each document, in order, and a way to change it. Administrators only (SecurityConfig). */
@Controller
@RequestMapping("/Admin/ApprovalSummary")
public class ApprovalSummaryController {

    private final PositionStepService steps;

    public ApprovalSummaryController(PositionStepService steps) { this.steps = steps; }

    @GetMapping
    public String page(@RequestParam(required = false) String edit, Model model) {
        model.addAttribute("activePage", "approval-summary");
        var documents = steps.summary();
        model.addAttribute("documents", documents);
        model.addAttribute("toFinish", PositionStepService.toFinish(documents));
        model.addAttribute("edit", edit);
        if (edit != null) model.addAttribute("positions", steps.positions(edit));
        return "approval-summary";
    }

    @PostMapping
    public String save(@RequestParam String step, @RequestParam(required = false) List<Long> box, RedirectAttributes flash) {
        try {
            flash.addFlashAttribute("success", "Saved: " + steps.setHolders(step, box == null ? List.of() : box) + ".");
        } catch (IllegalArgumentException e) { flash.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/Admin/ApprovalSummary";
    }
}
