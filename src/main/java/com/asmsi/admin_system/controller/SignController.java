package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.*;
import com.asmsi.admin_system.service.HrPaperService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDateTime;

/** The page where an employee or subcontractor reads and signs a memo (/m) or contract (/c). No sign-in: the random link is the key. */
@Controller
public class SignController {

    private final HrMemoRepository memos;
    private final HrMemoCopyRepository copies;
    private final HrContractRepository contracts;
    private final HrPaperService paper;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.PayPinService pins;

    public SignController(HrMemoRepository memos, HrMemoCopyRepository copies, HrContractRepository contracts, HrPaperService paper) {
        this.memos = memos; this.copies = copies; this.contracts = contracts; this.paper = paper;
    }

    private static String none(Model model, HttpServletResponse r) { r.setStatus(404); model.addAttribute("invalid", true); return "sign"; }
    private static void quiet(HttpServletResponse r) { r.setHeader("X-Robots-Tag", "noindex, nofollow"); r.setHeader("Referrer-Policy", "no-referrer"); }

    @GetMapping("/m/{token}")
    public String memo(@PathVariable String token, @AuthenticationPrincipal User me, Model model, HttpServletResponse response) {
        quiet(response);
        HrMemoCopy c = copies.findByPublicToken(token).orElse(null);
        HrMemo m = c == null ? null : memos.findById(c.memoId).orElse(null);
        if (m == null || m.isDraft()) return none(model, response);
        if (c.seenAt == null && mine(me, c.employeeId)) { c.seenAt = LocalDateTime.now(); copies.save(c); }
        model.addAttribute("m", m); model.addAttribute("copy", c);
        model.addAttribute("signedIn", me != null);
        return "sign";
    }

    /** HR looking at the page is not the employee reading it. */
    private boolean mine(User me, Long employeeId) {
        if (me == null) return true;
        Employee e = paper.employeeOf(me);
        return e != null && e.getId().equals(employeeId);
    }

    @PostMapping("/m/{token}/sign")
    public String signMemo(@PathVariable String token, @RequestParam(required = false) String signatureData, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        return act("/m/" + token, ra, "Signed. Thank you.", () -> paper.signMemo(copies.findByPublicToken(token).orElseThrow(() -> new IllegalStateException("This link is not valid.")), signatureData, me));
    }

    @PostMapping("/m/{token}/reply")
    public String reply(@PathVariable String token, @RequestParam(required = false) String reply, RedirectAttributes ra) {
        ra.addFlashAttribute("draftReply", reply);
        return act("/m/" + token, ra, "Your explanation was sent to HR.", () -> paper.reply(copies.findByPublicToken(token).orElseThrow(() -> new IllegalStateException("This link is not valid.")), reply));
    }

    @GetMapping("/c/{token}")
    public String contract(@PathVariable String token, @AuthenticationPrincipal User me, Model model, HttpServletRequest request, HttpServletResponse response) {
        quiet(response);
        HrContract c = contracts.findByPublicToken(token).orElse(null);
        if (c == null || c.isDraft()) return none(model, response);
        // It states the pay: someone else at this person's open account should not read it.
        if (me != null && mine(me, c.employeeId) && !pins.isOpen(me, request.getSession())) return pins.ask("/c/" + token, request.getSession());
        if (c.seenAt == null && mine(me, c.employeeId)) { c.seenAt = LocalDateTime.now(); contracts.save(c); }
        model.addAttribute("c", c);
        model.addAttribute("signedIn", me != null);
        return "sign";
    }

    @PostMapping("/c/{token}/sign")
    public String signContract(@PathVariable String token, @RequestParam(required = false) String name, @RequestParam(required = false) String signatureData,
                               @RequestParam(defaultValue = "false") boolean agree, @AuthenticationPrincipal User me, HttpServletRequest request, RedirectAttributes ra) {
        String f = request.getHeader("X-Forwarded-For"), ip = f != null && !f.isBlank() ? f.split(",")[0].trim() : request.getRemoteAddr();
        return act("/c/" + token, ra, "Signed. Thank you. You can print or save your copy at the top of the page.",
                () -> paper.signContract(contracts.findByPublicToken(token).orElseThrow(() -> new IllegalStateException("This link is not valid.")), name, signatureData, agree, me, ip));
    }

    private static String act(String back, RedirectAttributes ra, String done, Runnable r) {
        try { r.run(); ra.addFlashAttribute("success", done); }
        catch (IllegalArgumentException | IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:" + back;
    }
}
