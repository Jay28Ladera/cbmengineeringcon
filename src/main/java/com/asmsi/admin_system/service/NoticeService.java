package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.AccessModule;
import com.asmsi.admin_system.entity.Notice;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.NoticeRepository;
import com.asmsi.admin_system.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The notification bell.
 *
 * Notices are things that happened, kept for each person: every email the portal sends to a staff
 * member (approval requests, decisions, HR notices…) also lands in their bell, even if the email
 * itself fails, and new inquiries and account requests are added here directly.
 *
 * Alerts are worked out live from the data (approvals waiting, overdue billings, low stock…) and
 * only show for people whose access covers that part of the portal.
 */
@Service
public class NoticeService {

    private static final Logger log = LoggerFactory.getLogger(NoticeService.class);
    /** Notices older than this are removed. */
    private static final int KEEP_DAYS = 120;
    /** Alerts are worked out again after this long (each one is a database query). */
    private static final long ALERT_MILLIS = 60_000;
    private static final Pattern URL = Pattern.compile("https?://\\S+");

    /** A live alert line: what needs attention, how many, and where to see them. */
    public record Alert(String icon, String title, String detail, String link, long count, boolean action) {}

    private record Cached(long at, List<Alert> alerts) {}

    private final NoticeRepository notices;
    private final UserRepository users;
    private final AccessService access;
    private final ApprovalsWaiting approvals;
    private final EntityManager em;
    private final Map<Long, Cached> alertCache = new ConcurrentHashMap<>();
    private volatile LocalDate cleaned;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.beans.factory.ObjectProvider<com.asmsi.admin_system.accounting.ClientBillingService> billing;

    public NoticeService(NoticeRepository notices, UserRepository users, AccessService access, ApprovalsWaiting approvals, EntityManager em) {
        this.notices = notices; this.users = users; this.access = access; this.approvals = approvals; this.em = em;
    }

    // ------------------------------------------------------------------ adding notices

    /** Adds a notice to one person's bell. Never throws: a notice must not stop the action behind it. */
    @Transactional
    public void add(Long userId, String kind, String title, String body, String link) {
        if (userId == null || title == null || title.isBlank()) return;
        try {
            Notice n = new Notice();
            n.userId = userId; n.kind = kind == null ? "INFO" : kind;
            n.title = cut(title, 200); n.body = cut(body, 300); n.link = cut(link, 300);
            notices.save(n);
            alertCache.remove(userId);
            cleanUp();
        } catch (RuntimeException e) {
            log.warn("Could not add a notice for user {}: {}", userId, e.getMessage());
        }
    }

    /** Adds a notice for everyone whose access covers this module, except the person who caused it. */
    @Transactional
    public void toModule(AccessModule module, User except, String kind, String title, String body, String link) {
        for (User u : activeUsers()) {
            if (except != null && u.getId().equals(except.getId())) continue;
            try { if (access.forUser(u).can(module)) add(u.getId(), kind, title, body, link); }
            catch (RuntimeException e) { log.warn("Access check for user {} failed: {}", u.getId(), e.getMessage()); }
        }
    }

    /** Everyone whose access covers this module. */
    @Transactional(readOnly = true)
    public List<User> peopleOf(AccessModule module) {
        return activeUsers().stream().filter(u -> { try { return access.forUser(u).can(module); } catch (RuntimeException e) { return false; } }).toList();
    }

    /** Adds a notice for every administrator. */
    @Transactional
    public void toAdmins(String kind, String title, String body, String link) {
        for (User u : activeUsers()) if (AccessService.isAdminRole(u.getRole())) add(u.getId(), kind, title, body, link);
    }

    /**
     * Called for every staff email: the people it goes to who have a portal account get the same
     * message in their bell, linked to the page the email points to.
     */
    @Transactional
    public void fromEmail(String to, Collection<String> cc, String subject, String text) {
        try {
            Set<String> addresses = new LinkedHashSet<>();
            if (to != null && !to.isBlank()) addresses.add(to.trim().toLowerCase(Locale.ROOT));
            if (cc != null) for (String c : cc) if (c != null && !c.isBlank()) addresses.add(c.trim().toLowerCase(Locale.ROOT));
            if (addresses.isEmpty()) return;
            String link = linkIn(text);
            String kind = kindOf(subject);
            for (String a : addresses) {
                users.findFirstByEmailIgnoreCase(a).filter(User::isEnabled).ifPresent(u -> add(u.getId(), kind, subject, null, link));
            }
        } catch (RuntimeException e) {
            log.warn("Could not add notices for an email: {}", e.getMessage());
        }
    }

    static String kindOf(String subject) {
        String s = subject == null ? "" : subject.toLowerCase(Locale.ROOT);
        if (s.contains("approved") || s.contains("returned") || s.contains("rejected") || s.contains("declined") || s.contains("accepted")) return "DECISION";
        if (s.contains("approval") || s.contains("approve") || s.contains("waiting") || s.contains("to check") || s.contains("review")) return "APPROVAL";
        return "INFO";
    }

    /** The portal page an email links to, e.g. /Approvals, or null. */
    static String linkIn(String text) {
        if (text == null) return null;
        Matcher m = URL.matcher(text);
        if (!m.find()) return null;
        try {
            URI u = URI.create(m.group().replaceAll("[).,;]+$", ""));
            String path = u.getRawPath();
            if (path == null || path.isBlank() || !path.startsWith("/")) return null;
            return path + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery()) + (u.getRawFragment() == null ? "" : "#" + u.getRawFragment());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private List<User> activeUsers() { return users.findByIsApprovedTrue(); }

    /** Once a day, removes old notices. */
    private void cleanUp() {
        LocalDate today = LocalDate.now();
        if (today.equals(cleaned)) return;
        cleaned = today;
        try { notices.deleteOlderThan(LocalDateTime.now().minusDays(KEEP_DAYS)); }
        catch (RuntimeException e) { log.warn("Could not remove old notices: {}", e.getMessage()); }
    }

    // ------------------------------------------------------------------ reading

    @Transactional(readOnly = true)
    public List<Notice> latest(User u) { return notices.findTop12ByUserIdOrderByCreatedAtDescIdDesc(u.getId()); }

    @Transactional(readOnly = true)
    public long unread(User u) { return notices.countByUserIdAndReadAtIsNull(u.getId()); }

    /** Opens one notice: marks it read and returns where it points (only the person's own notices). */
    @Transactional
    public Optional<String> open(Long id, User u) {
        return notices.findById(id).filter(n -> n.userId.equals(u.getId())).map(n -> {
            if (n.readAt == null) n.readAt = LocalDateTime.now();
            return n.link == null || n.link.isBlank() ? "/Notifications" : n.link;
        });
    }

    @Transactional
    public int readAll(User u) { return notices.readAll(u.getId(), LocalDateTime.now()); }

    /** What the bell's badge shows: unread notices plus things waiting for this person to act on. */
    public long badge(User u) {
        long n = unread(u);
        for (Alert a : alerts(u)) if (a.action()) n += a.count();
        return n;
    }

    /** True when there are alerts that do not count in the badge (overdue billings, low stock…). */
    public boolean hasOtherAlerts(User u) { return alerts(u).stream().anyMatch(a -> !a.action()); }

    // ------------------------------------------------------------------ alerts

    /** The live alerts for this person (kept for a minute). */
    public List<Alert> alerts(User u) {
        Cached c = alertCache.get(u.getId());
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < ALERT_MILLIS) return c.alerts();
        List<Alert> list = work(u);
        alertCache.put(u.getId(), new Cached(now, list));
        return list;
    }

    /** Forgets the kept alerts, e.g. after something was approved, so the bell shows the change at once. */
    public void refresh(Long userId) { if (userId == null) alertCache.clear(); else alertCache.remove(userId); }

    List<Alert> work(User u) {
        List<Alert> out = new ArrayList<>();
        AccessService.Access can;
        try { can = access.forUser(u); } catch (RuntimeException e) { return out; }
        LocalDate today = LocalDate.now();

        long n = safe(() -> approvals.of(u).waiting());
        if (n > 0) out.add(new Alert("bi-check2-square", plural(n, "item waits", "items wait") + " for your approval", "Quotations, requests and payments", "/Approvals", n, true));

        if (AccessService.isAdminRole(u.getRole())) {
            n = safe(() -> count("select count(x) from User x where x.isApproved = false"));
            if (n > 0) out.add(new Alert("bi-person-plus", plural(n, "account request", "account requests") + " to approve", "People who signed up for the portal", "/users", n, true));
        }
        if (can.can(AccessModule.INQUIRY)) {
            n = safe(() -> count("select count(x) from Inquiry x where x.status = 'NEW' and x.archivedAt is null"));
            if (n > 0) out.add(new Alert("bi-inboxes", plural(n, "new inquiry", "new inquiries") + " without a quotation", "Client inquiries not yet quoted", "/Clients", n, true));
        }
        if (can.can(AccessModule.ACCOUNTING) || can.can(AccessModule.IMPLEMENTATION)) {
            n = safe(() -> billing.getObject().retentionDue().size());
            if (n > 0) out.add(new Alert("bi-safe", plural(n, "job order has", "job orders have") + " retention ready to bill", "The retention period is over",
                    can.can(AccessModule.ACCOUNTING) ? "/Accounting/Billing" : "/JobOrders?status=COMPLETED", n, false));
        }
        if (can.can(AccessModule.ACCOUNTING)) {
            n = safe(() -> count("select count(x) from BillingRequest x where x.status = 'OPEN'"));
            if (n > 0) out.add(new Alert("bi-send", plural(n, "billing request", "billing requests") + " from the project side", "Waiting for Accounting", "/Accounting/Billing", n, true));
            n = safe(() -> count("select count(x) from ClientBilling x where x.status in ('ISSUED','PARTIAL') and x.dueDate < :d", today));
            if (n > 0) out.add(new Alert("bi-receipt", plural(n, "client billing is", "client billings are") + " overdue", "Past the due date and not fully paid", "/Accounting/Billing", n, false));
            n = safe(() -> count("select count(x) from Bill x where x.status in ('OPEN','PARTIAL') and x.dueDate < :d", today));
            if (n > 0) out.add(new Alert("bi-calendar-x", plural(n, "supplier bill is", "supplier bills are") + " overdue", "Past the due date and not fully paid", "/Accounting/Payables", n, false));
            n = safe(() -> count("select count(x) from CashAdvance x where x.status = 'OPEN' and x.dueDate < :d", today));
            if (n > 0) out.add(new Alert("bi-cash-coin", plural(n, "cash advance is", "cash advances are") + " not yet liquidated", "Past the date it was due", "/Accounting/PettyCash", n, false));
            LocalDate a = today.withDayOfMonth(1);
            n = safe(() -> count("select count(x) from PettyCashVoucher x where x.status = 'POSTED' and x.voucherDate between :a and :b"
                            + " and not exists (select f from Attachment f where f.ownerType = 'PETTY' and f.ownerId = x.id)", a, today)
                    + count("select count(x) from PaymentVoucher x where x.status = 'RELEASED' and x.voucherDate between :a and :b"
                            + " and not exists (select f from Attachment f where f.ownerType = 'VOUCHER' and f.ownerId = x.id)", a, today)
                    + count("select count(x) from Bill x where x.status <> 'VOID' and x.billDate between :a and :b"
                            + " and not exists (select f from Attachment f where f.ownerType = 'BILL' and f.ownerId = x.id)", a, today)
                    + count("select count(x) from CashAdvance x where x.status = 'LIQUIDATED' and x.advanceDate between :a and :b"
                            + " and not exists (select f from Attachment f where f.ownerType = 'ADVANCE' and f.ownerId = x.id)", a, today));
            if (n > 0) out.add(new Alert("bi-file-earmark-x", plural(n, "payment has", "payments have") + " no receipt yet", "This month, in Missing receipts", "/Accounting/Receipts", n, false));
        }
        if (can.can(AccessModule.INVENTORY)) {
            n = safe(() -> count("select count(x) from Material x where x.active = true and x.reorderLevel > 0 and x.onHand <= x.reorderLevel"));
            if (n > 0) out.add(new Alert("bi-box-seam", plural(n, "material is", "materials are") + " low on stock", "At or below the reorder level", "/Inventory/Materials?low=1", n, false));
            n = safe(() -> count("select count(x) from ToolIssue x where x.returnedOn is null and x.expectedReturn < :d", today));
            if (n > 0) out.add(new Alert("bi-tools", plural(n, "tool is", "tools are") + " overdue for return", "Issued and past the return date", "/Inventory/ToolsAndEquipments", n, false));
        }
        return List.copyOf(out);
    }

    private long count(String jpql, LocalDate... dates) {
        var q = em.createQuery(jpql, Long.class);
        if (dates.length == 1) q.setParameter("d", dates[0]);
        if (dates.length == 2) { q.setParameter("a", dates[0]); q.setParameter("b", dates[1]); }
        Long r = q.getSingleResult();
        return r == null ? 0 : r;
    }

    private static long safe(java.util.function.LongSupplier s) {
        try { return s.getAsLong(); } catch (RuntimeException e) { log.warn("An alert could not be worked out: {}", e.getMessage()); return 0; }
    }

    private static String plural(long n, String one, String many) { return n + " " + (n == 1 ? one : many); }

    private static String cut(String s, int n) { return s == null || s.isBlank() ? null : (s.trim().length() <= n ? s.trim() : s.trim().substring(0, n - 1) + "…"); }
}
