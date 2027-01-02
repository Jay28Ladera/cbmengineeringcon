package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.service.AuthUtil;
import com.asmsi.admin_system.service.HelpService;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** How-to answers for everyone signed in. Searching happens on the page itself (js/help.js). */
@Controller
public class HelpController {

    private final HelpService help;
    private final AuthUtil auth;

    public HelpController(HelpService help, AuthUtil auth) { this.help = help; this.auth = auth; }

    /** from: the page the person was on when they clicked Help, so its answers come first. */
    @GetMapping("/Help")
    public String help(@RequestParam(required = false) String from, Model model, HttpSession session) {
        var groups = help.visible(auth.getCurrentUser(), session);
        model.addAttribute("groups", groups);
        model.addAttribute("about", HelpService.about(from, groups));
        model.addAttribute("activePage", "help");
        return "help";
    }
}
