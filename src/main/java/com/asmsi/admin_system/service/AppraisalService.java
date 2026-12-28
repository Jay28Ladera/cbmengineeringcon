package com.asmsi.admin_system.service;

import com.asmsi.admin_system.admin.AppSettings;
import com.asmsi.admin_system.admin.SettingsService;
import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;
import java.util.stream.Collectors;

/** Performance appraisals: several raters score each employee, and their weights give the overall score. */
@Service
public class AppraisalService {
    private final AppraisalRepository appraisals;
    private final AppraisalRaterRepository raters;
    private final AppraisalMemberRepository members;
    private final AppraisalRatingRepository ratings;
    private final EmployeeEvaluationRepository evaluations;
    private final EmployeeRepository employees;
    private final OrganizationNodeRepository nodes;
    private final SettingsService settings;

    public AppraisalService(AppraisalRepository appraisals, AppraisalRaterRepository raters, AppraisalMemberRepository members, AppraisalRatingRepository ratings,
                            EmployeeEvaluationRepository evaluations, EmployeeRepository employees, OrganizationNodeRepository nodes, SettingsService settings) {
        this.appraisals = appraisals; this.raters = raters; this.members = members; this.ratings = ratings;
        this.evaluations = evaluations; this.employees = employees; this.nodes = nodes; this.settings = settings;
    }

    /** One rater's part in an employee's score. Nobody rates themselves. */
    public record Cell(AppraisalRater rater, AppraisalRating rating, BigDecimal weight, boolean self) {
        public boolean needed() { return !self && weight.signum() > 0; }
        public boolean counts() { return needed() && rating != null; }
    }
    /** An employee's row. The total covers the raters who have scored so far, by their weights. */
    public record Line(AppraisalMember member, Employee employee, List<Cell> cells, BigDecimal total, long done, long need) {
        public boolean complete() { return need > 0 && done == need; }
        public String rating() { return total == null ? null : EmployeeEvaluation.scale(total); }
        public String tone() { return total == null ? null : EmployeeEvaluation.scaleTone(total); }
    }
    public record Part(String name, BigDecimal weight, BigDecimal average) {}

    // ---------- reading ----------
    public List<Appraisal> all() { return appraisals.findAllByOrderByAppraisedOnDescIdDesc(); }
    public Appraisal get(Long id) { return appraisals.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)); }
    public List<AppraisalRater> ratersOf(Long id) { return raters.findByAppraisalIdOrderById(id); }
    public AppraisalRater rater(Long id) { return raters.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)); }
    public List<AppSettings.GeneralRate> criteria(Appraisal a) { return AppSettings.criteriaOf(a.criteria); }

    /** A score of 1 to 10, halves allowed; null when it is not. */
    public static BigDecimal score(String s) {
        try { return score(new BigDecimal(s.trim())); } catch (RuntimeException e) { return null; }
    }
    private static BigDecimal score(BigDecimal n) {
        return n == null || n.compareTo(BigDecimal.ONE) < 0 || n.compareTo(BigDecimal.TEN) > 0 || n.stripTrailingZeros().scale() > 1 ? null : n;
    }
    public static List<BigDecimal> scores(AppraisalRating r) { return r == null ? List.of() : Arrays.stream(r.scores.split(",")).map(BigDecimal::new).toList(); }

    /** The employee record of an account, through the organizational chart. */
    private Long employeeOf(Long userId) {
        if (userId == null) return null;
        for (OrganizationNode n : nodes.findByAccountUserId(userId)) { var e = employees.findByOrgNodeId(n.getId()); if (e.isPresent()) return e.get().getId(); }
        return null;
    }

    @Transactional(readOnly = true)
    public List<Line> lines(Appraisal a) {
        List<AppraisalRater> rs = ratersOf(a.id);
        Map<Long, Long> self = new HashMap<>(); rs.forEach(r -> self.put(r.id, employeeOf(r.userId)));
        Map<String, AppraisalRating> given = new HashMap<>(); ratings.findByAppraisalIdOrderByUpdatedAtAscIdAsc(a.id).forEach(r -> given.put(r.raterId + ":" + r.employeeId, r));
        List<AppraisalMember> ms = members.findByAppraisalIdOrderById(a.id);
        Map<Long, Employee> people = employees.findAllById(ms.stream().map(m -> m.employeeId).toList()).stream().collect(Collectors.toMap(Employee::getId, e -> e));
        List<Line> out = new ArrayList<>(); Set<Long> seen = new HashSet<>();
        for (AppraisalMember m : ms) {
            Employee e = people.get(m.employeeId); if (e == null || !seen.add(e.getId())) continue;
            List<Cell> cells = rs.stream().map(r -> new Cell(r, given.get(r.id + ":" + e.getId()), r.weight(m.office), e.getId().equals(self.get(r.id)))).toList();
            BigDecimal w = BigDecimal.ZERO, p = BigDecimal.ZERO;
            for (Cell c : cells) if (c.counts()) { w = w.add(c.weight()); p = p.add(c.weight().multiply(c.rating().total)); }
            out.add(new Line(m, e, cells, w.signum() == 0 ? null : p.divide(w, 2, RoundingMode.HALF_UP), cells.stream().filter(Cell::counts).count(), cells.stream().filter(Cell::needed).count()));
        }
        out.sort(Comparator.comparing((Line l) -> l.member().office).thenComparing(l -> l.employee().getFullName().toLowerCase()));
        return out;
    }
    public Line line(Appraisal a, Long employeeId) {
        return lines(a).stream().filter(l -> l.employee().getId().equals(employeeId)).findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /** The weighted average of the raters for each criterion. */
    public List<Part> parts(Appraisal a, Line l) {
        var cs = criteria(a); List<Part> out = new ArrayList<>();
        for (int i = 0; i < cs.size(); i++) {
            BigDecimal w = BigDecimal.ZERO, p = BigDecimal.ZERO;
            for (Cell c : l.cells()) if (c.counts()) { w = w.add(c.weight()); p = p.add(c.weight().multiply(scores(c.rating()).get(i))); }
            out.add(new Part(cs.get(i).name(), cs.get(i).rate(), w.signum() == 0 ? null : p.divide(w, 2, RoundingMode.HALF_UP)));
        }
        return out;
    }

    // ---------- the raters' own pages ----------
    private volatile Set<Long> raterIds = Set.of(); private volatile long raterIdsUntil;
    /** Whether this account scores in an open appraisal (kept for a minute: every page asks for the menu). */
    public boolean isRater(Long userId) {
        if (System.currentTimeMillis() > raterIdsUntil) {
            Set<Long> s = new HashSet<>();
            for (Appraisal a : appraisals.findByStatusOrderByAppraisedOnDescIdDesc("OPEN")) for (AppraisalRater r : ratersOf(a.id)) if (r.userId != null) s.add(r.userId);
            raterIds = s; raterIdsUntil = System.currentTimeMillis() + 60_000;
        }
        return raterIds.contains(userId);
    }
    private void ratersChanged() { raterIdsUntil = 0; }
    public List<AppraisalRater> mine(Long userId) { return raters.findByUserIdOrderByIdDesc(userId); }

    // ---------- setting up ----------
    @Transactional
    public Appraisal create(String title, LocalDate on, String purpose, User by) {
        Appraisal a = blank(title, on, purpose, by, criteriaText());
        Appraisal before = all().stream().filter(x -> !x.id.equals(a.id)).findFirst().orElse(null);
        List<AppraisalRater> last = before == null ? List.of() : ratersOf(before.id);
        if (last.isEmpty()) {
            addRater(a, "Operations manager 1", null, "30", "15"); addRater(a, "Operations manager 2", null, "30", "15"); addRater(a, "HR", null, "10", "10");
            addRater(a, "CEO / General manager", null, "15", "30"); addRater(a, "Finance & HR manager", null, "15", "30");
        } else for (AppraisalRater r : last) addRater(a, r.label, r.userId, r.weightSite.toPlainString(), r.weightOffice.toPlainString());
        Map<Long, Boolean> group = new HashMap<>();
        if (before != null) members.findByAppraisalIdOrderById(before.id).forEach(m -> group.put(m.employeeId, m.office));
        for (Employee e : employees.findByActiveTrue()) addMember(a, e.getId(), group.getOrDefault(e.getId(), e.isOffice()));
        ratersChanged();
        return a;
    }
    private String criteriaText() { return settings.app().getCriteriaText(); }
    private Appraisal blank(String title, LocalDate on, String purpose, User by, String criteria) {
        if (title == null || title.isBlank()) throw new IllegalArgumentException("Give the appraisal a name, for example June 2026.");
        Appraisal a = new Appraisal();
        a.title = cut(title, 80); a.appraisedOn = on == null ? LocalDate.now() : on; a.purpose = PURPOSES.containsKey(purpose) ? purpose : "ANNUAL"; a.criteria = criteria; a.createdBy = name(by);
        return appraisals.save(a);
    }
    public static final Map<String, String> PURPOSES = new LinkedHashMap<>(Map.of("ANNUAL", "Annual"));
    static { PURPOSES.put("REGULARIZATION", "Regularization"); PURPOSES.put("TRANSFER", "Transfer of area"); PURPOSES.put("PROMOTION", "Promotion"); }

    private AppraisalRater addRater(Appraisal a, String label, Long userId, String site, String office) {
        AppraisalRater r = new AppraisalRater(); r.appraisalId = a.id; r.label = cut(label, 80); r.userId = userId; r.weightSite = new BigDecimal(site); r.weightOffice = new BigDecimal(office);
        return raters.save(r);
    }
    private void addMember(Appraisal a, Long employeeId, boolean office) {
        AppraisalMember m = new AppraisalMember(); m.appraisalId = a.id; m.employeeId = employeeId; m.office = office; members.save(m);
    }
    private static void open(Appraisal a) { if (!a.isOpen()) throw new IllegalArgumentException("This appraisal is finished. Reopen it to change it."); }

    public record RaterForm(Long id, String label, Long userId, String site, String office) {}
    /** Saves the raters' list. A row with an empty name is removed, unless that rater already gave scores. */
    @Transactional
    public void saveRaters(Long id, List<RaterForm> rows) {
        Appraisal a = get(id); open(a);
        Map<Long, AppraisalRater> have = ratersOf(id).stream().collect(Collectors.toMap(r -> r.id, r -> r));
        BigDecimal site = BigDecimal.ZERO, office = BigDecimal.ZERO; List<AppraisalRater> save = new ArrayList<>(), drop = new ArrayList<>(); Set<Long> users = new HashSet<>();
        for (RaterForm f : rows) {
            AppraisalRater r = f.id() == null ? null : have.get(f.id());
            if (f.id() != null && r == null) continue;
            if (f.label() == null || f.label().isBlank()) {
                if (r == null) continue;
                if (!ratings.findByRaterIdOrderByUpdatedAtAscIdAsc(r.id).isEmpty()) throw new IllegalArgumentException(r.label + " already gave scores and can't be removed. Set the weight to 0 instead.");
                drop.add(r); continue;
            }
            if (f.userId() != null && !users.add(f.userId())) throw new IllegalArgumentException("Each account can be one rater only.");
            if (r == null) { r = new AppraisalRater(); r.appraisalId = id; }
            r.label = cut(f.label(), 80); r.userId = f.userId(); r.weightSite = weight(f.site()); r.weightOffice = weight(f.office());
            site = site.add(r.weightSite); office = office.add(r.weightOffice); save.add(r);
        }
        for (var t : Map.of("site", site, "office", office).entrySet())
            if (t.getValue().compareTo(BigDecimal.valueOf(100)) != 0) throw new IllegalArgumentException("The weights for the " + t.getKey() + " team add up to " + t.getValue().stripTrailingZeros().toPlainString() + "%. They must be 100%.");
        raters.saveAll(save); raters.deleteAll(drop); ratersChanged();
    }
    private static BigDecimal weight(String s) {
        try { BigDecimal w = s == null || s.isBlank() ? BigDecimal.ZERO : new BigDecimal(s.trim().replace("%", "")).setScale(2, RoundingMode.HALF_UP); if (w.signum() >= 0 && w.compareTo(BigDecimal.valueOf(100)) <= 0) return w; } catch (NumberFormatException ignore) { }
        throw new IllegalArgumentException("A weight must be from 0 to 100.");
    }

    @Transactional
    public void setMember(Long id, Long employeeId, String group) {
        Appraisal a = get(id); open(a);
        List<AppraisalMember> have = members.findByAppraisalIdOrderById(id).stream().filter(m -> m.employeeId.equals(employeeId)).toList();
        if ("REMOVE".equals(group)) {
            if (ratings.findByAppraisalIdOrderByUpdatedAtAscIdAsc(id).stream().anyMatch(r -> r.employeeId.equals(employeeId))) throw new IllegalArgumentException("This employee already has scores and can't be taken out.");
            members.deleteAll(have); return;
        }
        boolean office = "OFFICE".equals(group);
        if (have.isEmpty()) { employees.findById(employeeId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)); addMember(a, employeeId, office); }
        else for (AppraisalMember m : have) { m.office = office; members.save(m); }
    }

    // ---------- scoring ----------
    @Transactional
    public AppraisalRating rate(AppraisalRater r, Long employeeId, List<BigDecimal> scores, String remarks, User by) {
        Appraisal a = get(r.appraisalId); open(a);
        var cs = criteria(a);
        if (scores.size() != cs.size() || scores.stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException("Give a score from 1 to 10 for every criterion.");
        if (members.findByAppraisalIdOrderById(a.id).stream().noneMatch(m -> m.employeeId.equals(employeeId))) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (employeeId.equals(employeeOf(r.userId))) throw new IllegalArgumentException("You can't rate yourself.");
        AppraisalRating v = ratings.findByRaterIdOrderByUpdatedAtAscIdAsc(r.id).stream().filter(x -> x.employeeId.equals(employeeId)).reduce((x, y) -> y).orElseGet(AppraisalRating::new);
        v.appraisalId = a.id; v.raterId = r.id; v.employeeId = employeeId;
        v.scores = scores.stream().map(s -> s.stripTrailingZeros().toPlainString()).collect(Collectors.joining(","));
        BigDecimal w = BigDecimal.ZERO, p = BigDecimal.ZERO;
        for (int i = 0; i < cs.size(); i++) { w = w.add(cs.get(i).rate()); p = p.add(cs.get(i).rate().multiply(scores.get(i))); }
        v.total = p.divide(w, 2, RoundingMode.HALF_UP); v.remarks = cut(remarks, 1500); v.ratedBy = name(by); v.updatedAt = LocalDateTime.now();
        return ratings.save(v);
    }

    /** Puts each overall score on the employee's record, where the Employees page shows it. */
    @Transactional
    public int finish(Long id, User by) {
        Appraisal a = get(id); open(a);
        List<Line> scored = lines(a).stream().filter(l -> l.total() != null).toList();
        if (scored.isEmpty()) throw new IllegalArgumentException("Nobody has a score yet.");
        for (Line l : scored) {
            EmployeeEvaluation v = new EmployeeEvaluation();
            v.employeeId = l.employee().getId(); v.evaluatedOn = a.appraisedOn; v.periodLabel = a.title; v.outOf = 10; v.appraisalId = a.id;
            v.evaluatedBy = l.done() + (l.done() == 1 ? " rater" : " raters") + (l.complete() ? "" : " of " + l.need());
            v.score(parts(a, l).stream().map(x -> new EmployeeEvaluation.Score(x.name(), x.weight(), x.average(), 10)).toList());
            v.grade = l.total().movePointRight(1).setScale(2, RoundingMode.HALF_UP);
            evaluations.save(v);
        }
        a.status = "DONE"; a.finishedBy = name(by); a.finishedAt = LocalDateTime.now(); appraisals.save(a); ratersChanged();
        return scored.size();
    }
    @Transactional
    public void reopen(Long id) {
        Appraisal a = get(id); if (a.isOpen()) return;
        evaluations.deleteAll(evaluations.findByAppraisalId(id)); a.status = "OPEN"; a.finishedBy = null; a.finishedAt = null; appraisals.save(a); ratersChanged();
    }
    @Transactional
    public void delete(Long id) {
        Appraisal a = get(id); open(a);
        ratings.deleteAll(ratings.findByAppraisalIdOrderByUpdatedAtAscIdAsc(id)); members.deleteAll(members.findByAppraisalIdOrderById(id)); raters.deleteAll(ratersOf(id)); appraisals.delete(a); ratersChanged();
    }

    // ---------- from CBM's Excel file ----------
    public record Imported(Appraisal appraisal, int scores, int kept, int problems) {}

    /**
     * Reads the appraisal workbook into a new appraisal, or into one that is open. Scores already in the portal are kept,
     * so the same file can be uploaded again after a name was fixed.
     */
    @Transactional
    public Imported upload(Long into, String title, InputStream file, User by) throws IOException {
        AppraisalFile.Book book = AppraisalFile.read(file);
        List<String> notes = new ArrayList<>();
        Appraisal a;
        if (into != null) { a = get(into); open(a); }
        else {
            String t = title != null && !title.isBlank() ? title : book.overall() == null ? null : tidy(book.overall().title());
            a = blank(t == null || t.isBlank() ? "Appraisal " + LocalDate.now().getYear() : t, monthEnd(t), "ANNUAL", by, fileCriteria(book, notes));
        }
        List<AppraisalRater> rs = new ArrayList<>(ratersOf(a.id));
        if (rs.isEmpty()) {
            if (book.overall() != null) for (var r : book.overall().raters()) rs.add(addRater(a, r.label(), null, r.site().toPlainString(), r.office().toPlainString()));
            else for (var t : book.tabs()) rs.add(addRater(a, t.name(), null, "0", "0"));
            if (book.overall() == null) notes.add("The file has no OVERALL tab, so set the raters' weights.");
        }
        // who is who
        List<Employee> active = employees.findByActiveTrue(); Map<String, Long> found = new HashMap<>(); Set<Long> taken = new HashSet<>(); Set<String> unknown = new LinkedHashSet<>();
        Map<Long, AppraisalMember> have = new HashMap<>(); members.findByAppraisalIdOrderById(a.id).forEach(m -> have.put(m.employeeId, m));
        Map<String, String> names = new LinkedHashMap<>(); Set<String> office = new HashSet<>(), site = new HashSet<>();
        if (book.overall() != null) {
            book.overall().site().forEach(n -> { names.put(AppraisalFile.key(n), n); site.add(AppraisalFile.key(n)); });
            book.overall().office().forEach(n -> { names.put(AppraisalFile.key(n), n); office.add(AppraisalFile.key(n)); });
        }
        book.tabs().forEach(t -> t.entries().forEach(e -> names.putIfAbsent(AppraisalFile.key(e.name()), e.name())));
        for (var n : names.entrySet()) {
            Employee e = match(n.getValue(), active);
            if (e == null || !taken.add(e.getId())) { unknown.add(n.getValue()); continue; }
            found.put(n.getKey(), e.getId());
            if (!have.containsKey(e.getId())) addMember(a, e.getId(), office.contains(n.getKey()) || !site.contains(n.getKey()) && e.isOffice());
        }
        // the scores
        var cs = criteria(a); int added = 0, kept = 0; Set<String> done = new HashSet<>(); ratings.findByAppraisalIdOrderByUpdatedAtAscIdAsc(a.id).forEach(r -> done.add(r.raterId + ":" + r.employeeId));
        for (var t : book.tabs()) {
            int ri = AppraisalFile.raterOf(t.name(), rs.stream().map(r -> r.label).toList());
            if (ri < 0) { notes.add("Tab " + t.name() + ": no rater with that name, so it was skipped."); continue; }
            AppraisalRater r = rs.get(ri); int[] at = new int[cs.size()]; boolean fits = true, sameWeights = true;
            for (int i = 0; i < at.length; i++) {
                at[i] = -1; for (int j = 0; j < t.criteria().size(); j++) if (sameCriterion(cs.get(i).name(), t.criteria().get(j).name())) at[i] = j;
                if (at[i] < 0) fits = false; else if (t.criteria().get(at[i]).weight().compareTo(cs.get(i).rate()) != 0) sameWeights = false;
            }
            if (!fits) { notes.add("Tab " + t.name() + ": its criteria differ from this appraisal's, so it was skipped."); continue; }
            Long self = employeeOf(r.userId); boolean any = false; List<String> partial = new ArrayList<>();
            for (var e : t.entries()) {
                if (e.scores().isEmpty()) continue; any = true;
                Long emp = found.get(AppraisalFile.key(e.name())); if (emp == null || emp.equals(self)) continue;
                if (done.contains(r.id + ":" + emp)) { kept++; continue; }
                List<BigDecimal> s = new ArrayList<>(); for (int j : at) s.add(score(e.scores().get(j)));
                if (s.contains(null)) { partial.add(e.name()); continue; }
                rate(r, emp, s, e.remarks(), by); done.add(r.id + ":" + emp); added++;
            }
            if (any && !sameWeights) notes.add("Tab " + t.name() + " uses different criteria weights than the others. The portal used this appraisal's weights, so the totals differ from the file's.");
            if (!partial.isEmpty()) notes.add("Tab " + t.name() + ": a score is missing or not from 1 to 10 for " + String.join("; ", partial) + ".");
        }
        if (!unknown.isEmpty()) notes.add(0, "Not matched to an active employee: " + String.join("; ", unknown) + ". Fix the name in Employees or add them, then upload the file again.");
        a.importNote = notes.isEmpty() ? null : cut(String.join("\n", notes), 4000); appraisals.save(a);
        return new Imported(a, added, kept, notes.size());
    }

    /** The weights most tabs use; a tab that differs is reported while its scores are read. */
    private String fileCriteria(AppraisalFile.Book book, List<String> notes) {
        Map<String, Integer> votes = new LinkedHashMap<>(); var known = AppSettings.criteriaOf(AppSettings.CRITERIA);
        for (var t : book.tabs()) votes.merge(t.criteria().stream().map(c -> known.stream().map(AppSettings.GeneralRate::name).filter(k -> sameCriterion(k, c.name())).findFirst().orElse(c.name().replace('=', ' ')) + " = " + c.weight().stripTrailingZeros().toPlainString()).collect(Collectors.joining("\n")), 1, Integer::sum);
        String best = Collections.max(votes.entrySet(), Map.Entry.comparingByValue()).getKey();
        if (AppSettings.criteriaOf(best).size() == book.tabs().get(0).criteria().size()) return best;
        notes.add("The criteria weights in the file could not be read, so the ones in Settings are used."); return criteriaText();
    }
    private static boolean sameCriterion(String a, String b) { return AppraisalFile.key(a).replace(" AND ", " ").equals(AppraisalFile.key(b).replace(" AND ", " ")); }

    /** The one active employee a listed name fits best, or null when none or several do. */
    static Employee match(String listed, List<Employee> people) {
        Employee best = null; int top = 0; boolean tie = false;
        for (Employee e : people) { int s = AppraisalFile.sameName(listed, e.getFullName()); if (s > top) { best = e; top = s; tie = false; } else if (s == top && s > 0) tie = true; }
        return tie ? null : best;
    }
    private static final DateTimeFormatter MONTH = new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("MMMM yyyy").toFormatter(Locale.ENGLISH);
    private static LocalDate monthEnd(String t) {
        try { LocalDate d = YearMonth.parse(t.trim(), MONTH).atEndOfMonth(); return d.isAfter(LocalDate.now()) ? LocalDate.now() : d; } catch (RuntimeException e) { return LocalDate.now(); }
    }
    private static String tidy(String s) { return Arrays.stream(s.toLowerCase().split("\\s+")).filter(w -> !w.isEmpty()).map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1)).collect(Collectors.joining(" ")); }
    private static String name(User u) { return u == null ? null : u.getName(); }
    private static String cut(String s, int n) { return s == null || s.isBlank() ? null : s.trim().substring(0, Math.min(n, s.trim().length())); }
}
