package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.AccessModule;
import com.asmsi.admin_system.entity.User;
import jakarta.servlet.http.HttpSession;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The answers on the Help page. They are written in resources/help/articles.txt (the format is explained at the
 * top of that file), read once at start-up, and shown only to people who can open the page an answer is about.
 */
@Service
public class HelpService {

    /** A piece of a line: plain, or bold for the name of a button or menu. */
    public record Part(String text, boolean bold) {}
    /** kind: step, point, note or text. need: who sees this line (null = everyone who sees the answer). */
    public record Line(String kind, String need, List<Part> parts) {}
    public record Article(String id, String question, String need, String page, String pageLabel, String find, List<Line> lines) {}
    public record Group(String name, String icon, List<Article> articles) {}

    private final List<Group> groups;
    private final AccessService access;
    private final FlowService flows;

    public HelpService(AccessService access, FlowService flows) {
        this.access = access; this.flows = flows;
        try { groups = read(new ClassPathResource("help/articles.txt").getContentAsString(StandardCharsets.UTF_8)); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    /** The answers this person may see, by group. */
    public List<Group> visible(User user, HttpSession session) {
        AccessService.Access mine = access.current(user, session);
        Map<String, Boolean> known = new HashMap<>();
        java.util.function.Predicate<String> can = need -> need == null || known.computeIfAbsent(need, n -> allowed(n, user, mine));
        List<Group> out = new ArrayList<>();
        for (Group g : groups) {
            List<Article> seen = g.articles().stream().filter(a -> can.test(a.need()) && (a.page() == null || mine.opens(a.page())))
                    .map(a -> new Article(a.id(), a.question(), a.need(), a.page(), a.pageLabel(), a.find(), a.lines().stream().filter(l -> can.test(l.need())).toList())).toList();
            if (!seen.isEmpty()) out.add(new Group(g.name(), g.icon(), seen));
        }
        return out;
    }

    /** The answers about the page the person came from: those with the longest matching page. */
    public static List<Article> about(String from, List<Group> visible) {
        if (from == null || from.isBlank()) return List.of();
        String f = from.toLowerCase(Locale.ROOT);
        int best = 0;
        List<Article> out = new ArrayList<>();
        for (Group g : visible) for (Article a : g.articles()) {
            if (a.page() == null) continue;
            String p = a.page().toLowerCase(Locale.ROOT);
            if (!f.equals(p) && !f.startsWith(p + "/")) continue;
            if (p.length() > best) { best = p.length(); out.clear(); }
            if (p.length() == best) out.add(a);
        }
        return out;
    }

    private boolean allowed(String need, User user, AccessService.Access mine) {
        return switch (need) {
            case "ADMIN" -> mine.admin();
            case "PAYROLL" -> flows.payroll(user);
            case "SUPERVISOR" -> mine.can(AccessModule.POS) && flows.canOrAdmin(user, FlowService.Step.POS_SUPERVISE);
            default -> mine.can(AccessModule.valueOf(need));
        };
    }

    // ------------------------------------------------------------------ reading the file

    static List<Group> read(String text) {
        List<Group> groups = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        String question = null, need = null, page = null, label = null, find = "";
        List<Line> lines = new ArrayList<>();
        for (String raw : (text + "\n# ").split("\\R")) {
            String s = raw.strip();
            boolean group = s.equals("#") || s.startsWith("# "), next = s.startsWith("## ");
            if (group || next) {
                if (question != null) {
                    if (lines.isEmpty()) throw new IllegalStateException("No answer in help/articles.txt: " + question);
                    String id = question.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
                    if (!ids.add(id)) throw new IllegalStateException("Twice in help/articles.txt: " + question);
                    groups.get(groups.size() - 1).articles().add(new Article(id, question, need, page, label, find, List.copyOf(lines)));
                }
                question = need = page = label = null; find = ""; lines.clear();
                if (next) question = s.substring(3).strip();
                else if (s.length() > 2) { String[] p = s.substring(2).split("\\|"); groups.add(new Group(p[0].strip(), p[1].strip(), new ArrayList<>())); }
            } else if (s.isEmpty() || s.startsWith("//") || question == null) continue;
            else if (s.startsWith("need:")) need = need(s.substring(5).strip());
            else if (s.startsWith("find:")) find = s.substring(5).strip();
            else if (s.startsWith("page:")) { String[] p = s.substring(5).split("\\|"); page = p[0].strip(); label = p[1].strip(); }
            else lines.add(line(s));
        }
        return groups;
    }

    private static Line line(String s) {
        String kind = "text", need = null;
        if (s.matches("\\d+\\. .*")) { kind = "step"; s = s.substring(s.indexOf(' ') + 1); }
        else if (s.startsWith("- ")) { kind = "point"; s = s.substring(2); }
        else if (s.startsWith("! ")) { kind = "note"; s = s.substring(2); }
        if (s.startsWith("{")) { int e = s.indexOf('}'); need = need(s.substring(1, e)); s = s.substring(e + 1).strip(); }
        List<Part> parts = new ArrayList<>();
        String[] bits = s.split("\\*\\*", -1);
        for (int i = 0; i < bits.length; i++) if (!bits[i].isEmpty()) parts.add(new Part(bits[i], i % 2 == 1));
        return new Line(kind, need, List.copyOf(parts));
    }

    /** Stops the start-up on a misspelled access key, so an answer is never shown to the wrong people. */
    private static String need(String n) {
        if (n.equals("ALL")) return null;
        if (!Set.of("ADMIN", "PAYROLL", "SUPERVISOR").contains(n)) AccessModule.valueOf(n);
        return n;
    }
}
