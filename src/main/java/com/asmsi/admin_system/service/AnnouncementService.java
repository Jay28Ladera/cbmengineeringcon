package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Pop-up announcements: what each person still has to press "Okay" on, recording the Okay,
 * and saving announcements with their formatted text cleaned to a safe allow-list.
 */
@Service
public class AnnouncementService {

    public static final int MAX_BODY = 60_000;
    public static final int MAX_CODE = 300_000;
    private static final DateTimeFormatter POSTED = DateTimeFormatter.ofPattern("MMM d, yyyy");

    private final AnnouncementRepository announcements;
    private final AnnouncementAckRepository acks;
    private final UserRepository users;
    private final OrganizationNodeRepository nodes;
    private final AttachmentService files;

    public AnnouncementService(AnnouncementRepository announcements, AnnouncementAckRepository acks, UserRepository users,
                               OrganizationNodeRepository nodes, AttachmentService files) {
        this.announcements = announcements; this.acks = acks; this.users = users; this.nodes = nodes; this.files = files;
    }

    // ------------------------------------------------------------------
    // For everyone: the pop-up
    // ------------------------------------------------------------------

    /** Announcements this person has not pressed Okay on yet, oldest first. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> pendingFor(User user) {
        LocalDateTime now = LocalDateTime.now();
        List<Announcement> live = announcements.findByActiveTrueOrderByCreatedAtAscIdAsc().stream()
                .filter(a -> "ACTIVE".equals(a.state(now))).toList();
        if (live.isEmpty()) return List.of();
        Set<String> done = new HashSet<>();
        for (Object[] p : acks.ackedPairs(user.getId(), live.stream().map(Announcement::getId).toList())) done.add(p[0] + ":" + p[1]);
        live = live.stream().filter(a -> !done.contains(a.getId() + ":" + a.getRevision())).toList();
        if (live.isEmpty()) return List.of();
        Set<String> mine = departmentsOf(user.getId());
        return live.stream().filter(a -> isFor(a, mine)).map(this::view).toList();
    }

    /** Records the Okay. Pressing it twice is harmless. */
    @Transactional
    public void acknowledge(Long id, int revision, User user) {
        Announcement a = announcements.findById(id).orElse(null);
        if (a == null || !isFor(a, departmentsOf(user.getId()))) return; // deleted meanwhile, or not for this person: nothing to record
        // An Okay on an older revision still counts for that revision only.
        int rev = revision > 0 && revision <= a.getRevision() ? revision : a.getRevision();
        if (acks.existsByAnnouncementIdAndUserIdAndRevision(id, user.getId(), rev)) return;
        acks.save(new AnnouncementAck(id, rev, user.getId(), clip(nameOf(user), 150)));
    }

    /** The picture, for the people the announcement is for (and for administrators, who post them). */
    @Transactional(readOnly = true)
    public Optional<AttachmentService.Download> picture(Long id, User user) {
        return announcements.findById(id).filter(a -> a.getPictureId() != null)
                .filter(a -> AccessService.isAdminRole(user.getRole()) || "ACTIVE".equals(a.state(LocalDateTime.now())) && isFor(a, departmentsOf(user.getId())))
                .flatMap(a -> files.openChecked(a.getPictureId()));
    }

    /** What the pop-up needs. bodyHtml is the cleaned HTML saved with the announcement. */
    private Map<String, Object> view(Announcement a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("revision", a.getRevision());
        m.put("title", a.getTitle());
        m.put("from", a.getFromOffice() == null ? "" : a.getFromOffice());
        m.put("bodyHtml", a.getBodyHtml() == null ? "" : a.getBodyHtml());
        m.put("codeHtml", a.getCodeHtml() == null ? "" : a.getCodeHtml());
        m.put("imageUrl", a.getPictureId() == null ? "" : "/announcements/" + a.getId() + "/picture?v=" + a.getPictureId());
        LocalDateTime posted = a.getUpdatedAt() != null && a.getRevision() > 1 ? a.getUpdatedAt() : a.getCreatedAt();
        m.put("posted", posted == null ? "" : posted.format(POSTED));
        m.put("updated", a.getRevision() > 1);
        return m;
    }

    // ------------------------------------------------------------------
    // For administrators
    // ------------------------------------------------------------------

    public record Draft(Long id, String title, String fromOffice, String bodyHtml, String codeHtml, List<String> audience,
                        LocalDateTime startsAt, LocalDateTime endsAt, boolean active, boolean askAgain,
                        boolean removeImage) {}

    @Transactional(rollbackFor = Exception.class)
    public Announcement save(Draft d, MultipartFile photo, User by) throws IOException {
        String title = d.title() == null ? "" : d.title().strip();
        if (title.isEmpty()) throw new IllegalArgumentException("Please write a title.");
        if (title.length() > 200) throw new IllegalArgumentException("The title is too long (200 characters at most).");
        String code = cleanCode(d.codeHtml());
        String body = code.isEmpty() ? clean(d.bodyHtml()) : ""; // one or the other
        Announcement a = d.id() == null ? new Announcement() : find(d.id());
        boolean newPicture = photo != null && !photo.isEmpty();
        if (newPicture) {
            String type = AttachmentService.typeOf(photo.getOriginalFilename());
            if (!AttachmentService.isImage(type) || !AttachmentService.opensInBrowser(type)) throw new IllegalArgumentException("The picture must be a JPG, PNG or WebP file.");
        }
        boolean hasPicture = newPicture || !d.removeImage() && a.getPictureId() != null;
        if (code.isEmpty() && Jsoup.parse(body).text().isBlank() && !hasPicture) throw new IllegalArgumentException("Write a message or add a picture.");
        if (d.startsAt() != null && d.endsAt() != null && !d.endsAt().isAfter(d.startsAt()))
            throw new IllegalArgumentException("\"Show until\" must be after \"Show from\".");
        a.setTitle(title);
        a.setFromOffice(clip(blankToNull(d.fromOffice()), 150));
        a.setBodyHtml(body);
        a.setCodeHtml(blankToNull(code));
        String audience = d.audience() == null ? "" : d.audience().stream().map(DepartmentAccess::keyOf).filter(s -> !s.isEmpty())
                .distinct().sorted().collect(Collectors.joining("\n"));
        a.setAudience(audience.isEmpty() ? null : audience);
        a.setStartsAt(d.startsAt());
        a.setEndsAt(d.endsAt());
        a.setActive(d.active());
        if (a.getId() == null) {
            a.setCreatedBy(by.getUsername());
            a.setCreatedByName(clip(nameOf(by), 150));
        } else {
            a.setUpdatedBy(by.getUsername());
            a.setUpdatedAt(LocalDateTime.now());
            if (d.askAgain()) a.setRevision(a.getRevision() + 1);
        }
        a = announcements.saveAndFlush(a);
        if (newPicture || d.removeImage()) {
            files.removeAll(AttachmentService.Owner.ANNOUNCE, a.getId());
            a.setPictureId(null);
            if (newPicture) {
                files.add(AttachmentService.Owner.ANNOUNCE, a.getId(), List.of(photo), "Picture", null, by);
                a.setPictureId(files.list("ANNOUNCE", a.getId()).get(0).id);
            }
            a = announcements.save(a);
        }
        // The person posting has read it: don't pop it up for them right after posting.
        acknowledge(a.getId(), a.getRevision(), by);
        return a;
    }

    @Transactional
    public void setActive(Long id, boolean active) { Announcement a = find(id); a.setActive(active); announcements.save(a); }

    @Transactional
    public void delete(Long id) {
        Announcement a = find(id);
        acks.deleteByAnnouncementId(id);
        files.removeAll(AttachmentService.Owner.ANNOUNCE, id);
        announcements.delete(a);
    }

    /** Rows for the list page: state, audience and how many pressed Okay. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> overview() {
        LocalDateTime now = LocalDateTime.now();
        List<User> people = users.findByIsApprovedTrue();
        Map<Long, Set<String>> departments = departmentsByUser();
        Map<String, String> names = departmentNames();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Announcement a : announcements.findAllByOrderByCreatedAtDescIdDesc()) {
            Map<String, Object> m = view(a);
            Set<Long> okayed = acks.findByAnnouncementIdAndRevisionOrderByAckedAtAscIdAsc(a.getId(), a.getRevision()).stream().map(k -> k.userId).collect(Collectors.toSet());
            List<User> target = audienceOf(a, people, departments);
            long ok = target.stream().filter(u -> okayed.contains(u.getId())).count();
            m.put("state", a.state(now));
            m.put("active", a.isActive());
            m.put("audience", audienceLabel(a, names));
            m.put("okayed", ok);
            m.put("target", target.size());
            m.put("percent", target.isEmpty() ? 0 : ok * 100 / target.size());
            m.put("by", a.getCreatedByName() != null ? a.getCreatedByName() : a.getCreatedBy());
            m.put("window", windowLabel(a));
            boolean coded = a.getCodeHtml() != null;
            String plain = Jsoup.parse(coded ? a.getCodeHtml() : a.getBodyHtml() == null ? "" : a.getBodyHtml()).body().text();
            m.put("plain", coded && plain.isBlank() ? "(custom design)" : clip(plain, 160));
            rows.add(m);
        }
        return rows;
    }

    /** Everything the editor needs to open an announcement again. */
    @Transactional(readOnly = true)
    public Map<String, Object> forEdit(Long id) {
        Announcement a = find(id);
        Map<String, Object> m = view(a);
        m.put("active", a.isActive());
        m.put("audience", split(a.getAudience()));
        m.put("startsAt", a.getStartsAt() == null ? "" : a.getStartsAt().toString());
        m.put("endsAt", a.getEndsAt() == null ? "" : a.getEndsAt().toString());
        return m;
    }

    public record Person(String name, String username, String department, String at) {}
    public record Responses(String title, int revision, List<Person> okayed, List<Person> waiting) {}

    /** Who pressed Okay on the current revision, and who has not yet. */
    @Transactional(readOnly = true)
    public Responses responses(Long id) {
        Announcement a = find(id);
        DateTimeFormatter at = DateTimeFormatter.ofPattern("MMM d, yyyy h:mm a", Locale.ENGLISH);
        Map<Long, AnnouncementAck> first = new HashMap<>();
        for (AnnouncementAck k : acks.findByAnnouncementIdAndRevisionOrderByAckedAtAscIdAsc(id, a.getRevision())) first.putIfAbsent(k.userId, k);
        Map<Long, Set<String>> departments = departmentsByUser();
        Map<String, String> names = departmentNames();
        List<Person> okayed = new ArrayList<>(), waiting = new ArrayList<>();
        for (User u : audienceOf(a, users.findByIsApprovedTrueOrderByNameAsc(), departments)) {
            AnnouncementAck k = first.get(u.getId());
            String dept = departments.getOrDefault(u.getId(), Set.of()).stream().map(x -> names.getOrDefault(x, x)).sorted().collect(Collectors.joining(", "));
            (k == null ? waiting : okayed).add(new Person(nameOf(u), u.getUsername(), dept, k == null ? "" : k.ackedAt.format(at)));
        }
        return new Responses(a.getTitle(), a.getRevision(), okayed, waiting);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private Announcement find(Long id) {
        return announcements.findById(id).orElseThrow(() -> new IllegalArgumentException("That announcement no longer exists."));
    }

    /** Departments on the org chart: key to the name as written there. */
    @Transactional(readOnly = true)
    public Map<String, String> departmentNames() {
        Map<String, String> m = new TreeMap<>();
        for (OrganizationNode n : nodes.findAll()) {
            String key = n.isResigned() ? "" : DepartmentAccess.keyOf(n.getDepartment());
            if (!key.isEmpty()) m.putIfAbsent(key, n.getDepartment().trim().replaceAll("\\s+", " "));
        }
        return m;
    }

    /** The departments of each login, from the boxes the person holds on the org chart. */
    private Map<Long, Set<String>> departmentsByUser() {
        Map<Long, Set<String>> m = new HashMap<>();
        for (OrganizationNode n : nodes.findAll()) if (n.getAccountUserId() != null) addDepartment(m.computeIfAbsent(n.getAccountUserId(), k -> new HashSet<>()), n);
        return m;
    }

    private Set<String> departmentsOf(Long userId) {
        Set<String> s = new HashSet<>();
        for (OrganizationNode n : nodes.findByAccountUserId(userId)) addDepartment(s, n);
        return s;
    }

    private static void addDepartment(Set<String> to, OrganizationNode n) {
        String key = n.isResigned() ? "" : DepartmentAccess.keyOf(n.getDepartment());
        if (!key.isEmpty()) to.add(key);
    }

    private static boolean isFor(Announcement a, Set<String> departments) {
        List<String> only = split(a.getAudience());
        return only.isEmpty() || !Collections.disjoint(only, departments);
    }

    private static List<User> audienceOf(Announcement a, List<User> people, Map<Long, Set<String>> departments) {
        return people.stream().filter(u -> isFor(a, departments.getOrDefault(u.getId(), Set.of()))).toList();
    }

    private static List<String> split(String lines) {
        return lines == null || lines.isBlank() ? List.of() : Arrays.stream(lines.split("\n")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static String audienceLabel(Announcement a, Map<String, String> names) {
        List<String> only = split(a.getAudience());
        return only.isEmpty() ? "Everyone" : only.stream().map(k -> names.getOrDefault(k, k)).collect(Collectors.joining(", "));
    }

    private static String windowLabel(Announcement a) {
        DateTimeFormatter f = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.ENGLISH);
        if (a.getStartsAt() == null && a.getEndsAt() == null) return "";
        if (a.getEndsAt() == null) return "From " + a.getStartsAt().format(f);
        if (a.getStartsAt() == null) return "Until " + a.getEndsAt().format(f);
        return a.getStartsAt().format(f) + " – " + a.getEndsAt().format(f);
    }

    private static String nameOf(User u) { return u.getName() == null || u.getName().isBlank() ? u.getUsername() : u.getName(); }
    private static String clip(String s, int max) { return s == null || s.length() <= max ? s : s.substring(0, max); }
    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    // ------------------------------------------------------------------
    // Cleaning the formatted text
    // ------------------------------------------------------------------

    private static final String UNSAFE_TAGS = "script, iframe, frame, frameset, object, embed, applet, base, meta[http-equiv]";
    private static final Set<String> STYLE_PROPS = Set.of(
            "color", "background-color", "text-align", "font-size", "font-weight", "font-style",
            "text-decoration", "text-decoration-line");
    private static final Pattern STYLE_VALUE = Pattern.compile("^[#a-zA-Z0-9(),.%\\s-]{1,60}$");
    private static final Pattern COLOR = Pattern.compile("^(#[0-9a-fA-F]{3,8}|[a-zA-Z]{3,20}|rgba?\\([0-9.,\\s%]{5,40}\\))$");

    /**
     * Keeps simple formatting (bold, italic, underline, colours, sizes, lists, alignment, links)
     * and drops everything else, so a pasted or crafted text can never run scripts.
     */
    public static String clean(String html) {
        if (html == null || html.isBlank()) return "";
        if (html.length() > MAX_BODY) throw new IllegalArgumentException("The message is too long.");
        Safelist allowed = new Safelist()
                .addTags("b", "strong", "i", "em", "u", "s", "strike", "sub", "sup", "br", "p", "div", "span",
                        "font", "ul", "ol", "li", "h2", "h3", "h4", "blockquote", "a", "hr")
                .addAttributes("a", "href")
                .addAttributes("font", "color", "size")
                .addAttributes(":all", "style")
                .addProtocols("a", "href", "http", "https", "mailto");
        Document.OutputSettings out = new Document.OutputSettings().prettyPrint(false);
        String safe = Jsoup.clean(html, "", allowed, out);
        Document doc = Jsoup.parseBodyFragment(safe);
        doc.outputSettings(out);
        for (Element e : doc.body().select("[style]")) {
            String style = cleanStyle(e.attr("style"));
            if (style.isEmpty()) e.removeAttr("style"); else e.attr("style", style);
        }
        for (Element e : doc.body().select("font[color]")) {
            if (!COLOR.matcher(e.attr("color").strip()).matches()) e.removeAttr("color");
        }
        for (Element e : doc.body().select("font[size]")) {
            if (!e.attr("size").strip().matches("^[1-7]$")) e.removeAttr("size");
        }
        for (Element e : doc.body().select("a[href]")) {
            e.attr("target", "_blank");
            e.attr("rel", "noopener noreferrer");
        }
        String result = doc.body().html().strip();
        return Jsoup.parse(result).text().isBlank() && !result.contains("<hr") ? "" : result;
    }

    /**
     * The poster's own HTML and CSS. It is shown in a sandboxed frame where scripts cannot run (js/announcements.js);
     * whatever could only be meant to run or load something is taken out here as well. Anything else stays as typed.
     */
    public static String cleanCode(String html) {
        if (html == null || html.isBlank()) return "";
        if (html.length() > MAX_CODE) throw new IllegalArgumentException("The code is too long. Use links to pictures instead of pictures inside the code.");
        Document doc = Jsoup.parse(html);
        boolean changed = !doc.select(UNSAFE_TAGS).isEmpty();
        doc.select(UNSAFE_TAGS).remove();
        for (Element e : doc.getAllElements()) {
            for (Attribute at : e.attributes().asList()) {
                String value = at.getValue() == null ? "" : at.getValue().replaceAll("[\\s\\p{Cntrl}]", "").toLowerCase(Locale.ROOT);
                if (at.getKey().toLowerCase(Locale.ROOT).startsWith("on") || value.startsWith("javascript:")) { e.removeAttr(at.getKey()); changed = true; }
            }
        }
        if (doc.body().text().isBlank() && doc.body().childrenSize() == 0)
            throw new IllegalArgumentException("The code has nothing to show. Add some HTML, not only styles or scripts.");
        if (!changed) return html.strip();
        doc.outputSettings(new Document.OutputSettings().prettyPrint(false));
        return doc.outerHtml().strip();
    }

    private static String cleanStyle(String style) {
        StringBuilder sb = new StringBuilder();
        for (String decl : style.split(";")) {
            int colon = decl.indexOf(':');
            if (colon <= 0) continue;
            String prop = decl.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = decl.substring(colon + 1).strip();
            String lower = value.toLowerCase(Locale.ROOT);
            if (!STYLE_PROPS.contains(prop) || !STYLE_VALUE.matcher(value).matches()
                    || lower.contains("url") || lower.contains("expression")) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(prop).append(": ").append(value).append(';');
        }
        return sb.toString();
    }
}
