package com.asmsi.admin_system.service;

import static org.springframework.web.util.HtmlUtils.htmlEscape;

/** The plain CBM email layout: company line, the message, one button. */
public final class MailLayout {
    private MailLayout() {}

    /** @param html   body, already escaped; @param link  full URL of the button */
    public static String page(String html, String link, String button) {
        return "<div style='font-family:Segoe UI,Arial,sans-serif;color:#0b1524;line-height:1.55;max-width:600px'>"
                + "<div style='padding:14px 0;border-bottom:3px solid #c8102e;margin-bottom:18px;font-weight:700;letter-spacing:.04em'>CBM ENGINEERING &amp; CONSTRUCTION</div>"
                + html
                + (link == null ? "" : "<p style='margin:22px 0'><a href='" + esc(link) + "' style='display:inline-block;padding:12px 22px;background:#c8102e;color:#fff;text-decoration:none;border-radius:6px;font-weight:600'>" + esc(button) + "</a></p>")
                + "</div>";
    }
    public static String esc(String s) { return s == null ? "" : htmlEscape(s); }
}
