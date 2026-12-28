package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.entity.UserLoginStep;
import com.asmsi.admin_system.repository.UserRepository;
import com.asmsi.admin_system.service.LoginStepService;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** The second step at sign-in: the code page, and turning it on or off under My profile. */
@Controller
public class LoginStepController {

    private final LoginStepService steps;
    private final UserRepository users;
    private final PasswordEncoder encoder;

    public LoginStepController(LoginStepService steps, UserRepository users, PasswordEncoder encoder) {
        this.steps = steps; this.users = users; this.encoder = encoder;
    }

    @GetMapping("/login/code")
    public String page(@AuthenticationPrincipal User me, HttpSession session, Model model) {
        if (me == null) return "redirect:/login";
        if (session.getAttribute(LoginStepService.PENDING) == null) return "redirect:/home";
        UserLoginStep s = steps.of(me.getId());
        if (!steps.needed(me.getId())) { session.removeAttribute(LoginStepService.PENDING); return "redirect:/home"; } // reset by an administrator
        model.addAttribute("byEmail", !s.isApp());
        model.addAttribute("days", steps.days());
        model.addAttribute("notSent", !s.isApp() && session.getAttribute(LoginStepService.SEND_ERROR) != null);
        model.addAttribute("to", mask(me.getEmail()));
        return "login-code";
    }

    @PostMapping("/login/code")
    public String verify(@AuthenticationPrincipal User me, @RequestParam(required = false) String code, HttpSession session,
                         jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response, RedirectAttributes ra) {
        if (me == null) return "redirect:/login";
        if (session.getAttribute(LoginStepService.PENDING) == null) return "redirect:/home";
        try {
            steps.verify(me, code, session);
            session.removeAttribute(LoginStepService.PENDING);
            steps.rememberDevice(me, request, response);
            return "redirect:/home";
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/login/code";
        }
    }

    @PostMapping("/login/code/resend")
    public String resend(@AuthenticationPrincipal User me, HttpSession session, RedirectAttributes ra) {
        if (me == null) return "redirect:/login";
        if (!steps.of(me.getId()).isApp()) sendAndTell(me, session, ra);
        return "redirect:/login/code";
    }

    // ---- My profile

    @PostMapping("/profile/login-step/{what}")
    public String setup(@PathVariable String what, @AuthenticationPrincipal User me, @RequestParam(required = false) String code,
                        @RequestParam(required = false) String password, HttpSession session, RedirectAttributes ra) {
        if (me == null) return "redirect:/login";
        User u = users.findById(me.getId()).orElseThrow();
        try {
            if (!what.startsWith("confirm") && (password == null || !encoder.matches(password, u.getPassword())))
                throw new IllegalArgumentException("Type your current password to change the second sign-in step.");
            switch (what) {
                case "app" -> { steps.startApp(u.getId()); ra.addFlashAttribute("stepSetup", "APP"); }
                case "email" -> { if (sendAndTell(u, session, ra)) ra.addFlashAttribute("stepSetup", "EMAIL"); }
                case "confirm-app" -> {
                    ra.addFlashAttribute("stepSetup", "APP");
                    steps.confirmApp(u.getId(), code);
                    ra.addFlashAttribute("stepSetup", null);
                    ra.addFlashAttribute("success", "Done. You'll be asked for a code from the authenticator app each time you sign in.");
                }
                case "confirm-email" -> {
                    ra.addFlashAttribute("stepSetup", "EMAIL");
                    steps.confirmEmail(u, code, session);
                    ra.addFlashAttribute("stepSetup", null);
                    ra.addFlashAttribute("success", "Done. A code is emailed to you each time you sign in.");
                }
                case "off" -> { steps.turnOff(u.getId()); ra.addFlashAttribute("success", steps.isRequired()
                        ? "The authenticator app is off. Your sign-in code is emailed to you instead." : "The second sign-in step is off. Only your password is needed."); }
                default -> { }
            }
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/profile#login-step";
    }

    private boolean sendAndTell(User u, HttpSession session, RedirectAttributes ra) {
        String why = steps.sendCode(u, session);
        if (why == null) session.removeAttribute(LoginStepService.SEND_ERROR);
        if (why == null) ra.addFlashAttribute("success", "A code was sent to " + mask(u.getEmail()) + ".");
        else ra.addFlashAttribute("error", "The code couldn't be emailed. Try again, or contact an administrator.");
        return why == null;
    }

    static String mask(String e) {
        int at = e == null ? -1 : e.indexOf('@');
        return at < 1 ? "your email" : e.charAt(0) + "•••" + e.substring(at);
    }
}
