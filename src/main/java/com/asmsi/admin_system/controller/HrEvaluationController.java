package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.admin.SettingsService;
import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.EmployeeEvaluationRepository;
import com.asmsi.admin_system.repository.EmployeeRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.*;

/** HR › Evaluations: scores per criterion, with the overall grade shown per employee. */
@Controller
@RequestMapping("/HR/Evaluations")
public class HrEvaluationController {
    private final EmployeeEvaluationRepository evaluations;
    private final EmployeeRepository employees;
    private final SettingsService settings;

    public HrEvaluationController(EmployeeEvaluationRepository evaluations, EmployeeRepository employees, SettingsService settings) {
        this.evaluations = evaluations; this.employees = employees; this.settings = settings;
    }

    public record Row(Employee employee, EmployeeEvaluation latest) {}

    @GetMapping
    @Transactional(readOnly = true)
    public String list(Model model) {
        Map<Long, EmployeeEvaluation> latest = evaluations.latest();
        List<Row> rows = employees.findByActiveTrue().stream().sorted(Comparator.comparing(e -> e.getFullName() == null ? "" : e.getFullName().toLowerCase()))
                .map(e -> new Row(e, latest.get(e.getId()))).toList();
        model.addAttribute("rows", rows);
        var graded = rows.stream().filter(r -> r.latest() != null).toList();
        model.addAttribute("graded", graded.size());
        model.addAttribute("average", graded.isEmpty() ? null : graded.stream().mapToDouble(r -> r.latest().grade.doubleValue()).average().orElse(0));
        model.addAttribute("activePage", "evaluations");
        return "hr-evaluations";
    }

    @GetMapping("/employee/{id}")
    @Transactional(readOnly = true)
    public String employee(@PathVariable Long id, Model model) {
        model.addAttribute("employee", employees.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("list", evaluations.findByEmployeeIdOrderByEvaluatedOnDescIdDesc(id));
        model.addAttribute("criteria", settings.app().evaluationCriteria());
        model.addAttribute("today", LocalDate.now());
        model.addAttribute("activePage", "evaluations");
        return "hr-evaluation";
    }

    @PostMapping("/employee/{id}")
    @Transactional
    public String save(@PathVariable Long id, @RequestParam(required = false) String evaluatedOn, @RequestParam(required = false) String periodLabel,
                       @RequestParam(required = false) String strengths, @RequestParam(required = false) String improve, @RequestParam(required = false) String suggestions,
                       HttpServletRequest request, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        Employee e = employees.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        List<EmployeeEvaluation.Score> scores = new ArrayList<>();
        var criteria = settings.app().evaluationCriteria();
        for (int i = 0; i < criteria.size(); i++) {
            int s; try { s = Integer.parseInt(request.getParameter("score_" + i)); } catch (NumberFormatException x) { s = 0; }
            if (s < 1 || s > 5) { ra.addFlashAttribute("error", "Give a score from 1 to 5 for every criterion."); return "redirect:/HR/Evaluations/employee/" + id; }
            scores.add(new EmployeeEvaluation.Score(criteria.get(i).name(), criteria.get(i).rate(), s));
        }
        EmployeeEvaluation v = new EmployeeEvaluation();
        LocalDate d; try { d = LocalDate.parse(evaluatedOn); } catch (Exception x) { d = LocalDate.now(); }
        v.employeeId = id; v.evaluatedOn = d.isAfter(LocalDate.now()) ? LocalDate.now() : d; v.periodLabel = cut(periodLabel, 80);
        v.strengths = cut(strengths, 1500); v.improve = cut(improve, 1500); v.suggestions = cut(suggestions, 1500); v.evaluatedBy = me == null ? null : me.getName();
        v.score(scores);
        evaluations.save(v);
        ra.addFlashAttribute("success", e.getFullName() + ": overall grade " + v.gradeText() + ", " + v.rating().toLowerCase() + ".");
        return "redirect:/HR/Evaluations/employee/" + id;
    }

    @PostMapping("/{id}/delete")
    @Transactional
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        var v = evaluations.findById(id).orElse(null);
        if (v == null) return "redirect:/HR/Evaluations";
        evaluations.delete(v);
        ra.addFlashAttribute("success", "Evaluation removed.");
        return "redirect:/HR/Evaluations/employee/" + v.employeeId;
    }

    private static String cut(String s, int n) { return s == null || s.isBlank() ? null : s.trim().substring(0, Math.min(n, s.trim().length())); }
}
