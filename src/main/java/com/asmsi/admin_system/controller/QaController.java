package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.service.AuthUtil;
import com.asmsi.admin_system.service.QaService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/** QA Monitoring: the daily sheet of every job order. Follows the Implementation access. */
@Controller
@RequestMapping("/QA")
public class QaController {

    private final QaService qa;
    private final AuthUtil auth;
    public QaController(QaService qa, AuthUtil auth) { this.qa = qa; this.auth = auth; }

    public record FlagCount(QaService.Flag flag, long count) {}
    public record EditRow(QaService.Row row, Map<String, String> v, String was) {}

    @GetMapping
    public String sheet(@RequestParam(required = false) String date, @RequestParam(required = false) String show, Model model) {
        LocalDate today = LocalDate.now(), day = today;
        try { if (date != null && !date.isBlank()) day = LocalDate.parse(date.trim()); } catch (java.time.format.DateTimeParseException ignore) { }
        if (day.isAfter(today)) day = today;
        List<QaService.Row> all = qa.sheet(day), active = all.stream().filter(r -> !closed(r)).toList();
        QaService.Flag flag = Arrays.stream(QaService.Flag.values()).filter(f -> f.name().equals(show)).findFirst().orElse(null);
        model.addAttribute("rows", flag != null ? active.stream().filter(r -> r.flags().contains(flag)).toList() : "all".equals(show) ? all : active);
        model.addAttribute("flags", Arrays.stream(QaService.Flag.values()).map(f -> new FlagCount(f, active.stream().filter(r -> r.flags().contains(f)).count())).filter(f -> f.count() > 0 || f.flag() == flag).toList());
        model.addAttribute("show", flag != null ? flag.name() : "all".equals(show) ? "all" : "");
        model.addAttribute("activeCount", active.size());
        model.addAttribute("allCount", all.size());
        List<BigDecimal> p = active.stream().map(QaService.Row::overall).filter(Objects::nonNull).toList();
        model.addAttribute("average", p.isEmpty() ? null : QaService.pct(p.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(p.size()), 1, RoundingMode.HALF_UP)));
        model.addAttribute("doneCount", active.stream().filter(QaService.Row::done).count());
        for (QaService.Flag f : List.of(QaService.Flag.OVERDUE, QaService.Flag.TO_BILL, QaService.Flag.NO_UPDATE)) model.addAttribute("n" + f.name(), active.stream().filter(r -> r.flags().contains(f)).count());
        model.addAttribute("day", day); model.addAttribute("today", today); model.addAttribute("isToday", day.equals(today));
        model.addAttribute("activePage", "qa");
        return "qa";
    }

    /** Finished and paid in full: off the daily sheet, still under "All". */
    private static boolean closed(QaService.Row r) { return r.completed() && r.paid(); }

    @GetMapping("/edit")
    public String edit(Model model) {
        return form(qa.sheet(LocalDate.now()).stream().filter(r -> !closed(r)).map(r -> { var v = QaService.typed(r); return new EditRow(r, v, QaService.packed(v)); }).toList(), model);
    }

    private String form(List<EditRow> rows, Model model) {
        model.addAttribute("rows", rows); model.addAttribute("today", LocalDate.now()); model.addAttribute("activePage", "qa");
        return "qa-edit";
    }

    @PostMapping("/edit")
    public String save(@RequestParam(name = "job", required = false) List<Long> ids, @RequestParam(defaultValue = "false") boolean checkedAll, HttpServletRequest q, Model model, RedirectAttributes ra) {
        List<QaService.Input> in = new ArrayList<>();
        if (ids != null) for (Long id : new LinkedHashSet<>(ids)) {
            Map<String, String> v = new LinkedHashMap<>();
            for (String f : QaService.FIELDS) v.put(f, Objects.requireNonNullElse(q.getParameter(f + "_" + id), ""));
            in.add(new QaService.Input(id, v, q.getParameter("was_" + id)));
        }
        try {
            int n = qa.save(in, checkedAll, auth.getCurrentUser().getName());
            ra.addFlashAttribute("success", (n == 0 ? "No project was changed." : n + (n == 1 ? " project" : " projects") + " updated.") + (checkedAll ? " All are marked as checked today." : ""));
            return "redirect:/QA";
        } catch (IllegalArgumentException e) { // show the form again with everything that was typed
            Map<Long, QaService.Row> rows = new HashMap<>();
            for (QaService.Row r : qa.sheet(LocalDate.now())) rows.put(r.job().id(), r);
            model.addAttribute("error", e.getMessage() + " Nothing was saved yet.");
            model.addAttribute("checkedAll", checkedAll);
            return form(in.stream().filter(i -> rows.containsKey(i.jobOrderId())).map(i -> new EditRow(rows.get(i.jobOrderId()), i.values(), i.was())).toList(), model);
        }
    }
}
