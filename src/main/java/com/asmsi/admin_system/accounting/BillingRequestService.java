package com.asmsi.admin_system.accounting;

import com.asmsi.admin_system.entity.AccessModule;
import com.asmsi.admin_system.entity.Attachment;
import com.asmsi.admin_system.entity.JobOrder;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.JobOrderRepository;
import com.asmsi.admin_system.repository.SiteReportRepository;
import com.asmsi.admin_system.repository.UserRepository;
import com.asmsi.admin_system.service.*;
import com.asmsi.admin_system.service.AttachmentService.Owner;
import com.asmsi.admin_system.service.FlowService.Step;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

import static org.springframework.web.util.HtmlUtils.htmlEscape;

/**
 * Billing requests from the site. The rule: everything billed so far (downpayment plus progress billings) can't be
 * more than the progress of the site. At 60%, a 30% downpayment and up to 30% of progress can be billed.
 */
@Service
public class BillingRequestService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** Amounts are to the cent, so percentages worked out from them can be off by a hair. */
    private static final BigDecimal HAIR = new BigDecimal("0.01");

    private final BillingRequestRepository requests;
    private final ClientBillingRepository billings;
    private final ClientBillingService service;
    private final JobContractRepository contracts;
    private final JobOrderRepository jobs;
    private final SiteReportRepository reports;
    private final AttachmentService files;
    private final FlowService flows;
    private final EmailService email;
    private final NoticeService notices;
    private final VoucherService mails;
    private final UserRepository users;
    private final JobSites sites;

    public BillingRequestService(BillingRequestRepository requests, ClientBillingRepository billings, ClientBillingService service, JobContractRepository contracts,
                                 JobOrderRepository jobs, SiteReportRepository reports, AttachmentService files, FlowService flows, EmailService email,
                                 NoticeService notices, VoucherService mails, UserRepository users, JobSites sites) {
        this.requests = requests; this.billings = billings; this.service = service; this.contracts = contracts; this.jobs = jobs; this.reports = reports;
        this.files = files; this.flows = flows; this.email = email; this.notices = notices; this.mails = mails; this.users = users; this.sites = sites;
    }

    static String pct(BigDecimal p) { return p.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%"; }

    // ================================================================== how much can be billed

    /**
     * Where a job stands, in % of the contract.
     * @param site progress of the site from its latest report (null when none gives it)
     * @param dp downpayment billed or requested, @param progress progress billings billed or requested
     * @param dpLeft downpayment still to request
     */
    public record Room(Integer site, BigDecimal dp, BigDecimal progress, BigDecimal dpLeft) {
        public BigDecimal getUsed() { return dp.add(progress); }
        public BigDecimal getLeft() { return site == null ? BigDecimal.ZERO : BigDecimal.valueOf(site).subtract(getUsed()).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP); }
        public String getLeftText() { return pct(getLeft()); }
        public String getUsedText() { return pct(getUsed()); }
        public String getDpText() { return pct(dp); }
        public String getProgressText() { return pct(progress); }
        public boolean isAny() { return getLeft().signum() > 0; }
        public boolean isDpOpen() { return dpLeft.compareTo(HAIR) > 0; }
        public String getLeftPlain() { return getLeft().stripTrailingZeros().toPlainString(); }
        public String getUsedPlain() { return getUsed().setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); }
        public String getDpLeftPlain() { return dpLeft.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); }
    }

    /** Progress of the site: the latest report that gives it, or 100% once the work is completed. */
    @Transactional(readOnly = true)
    public Integer sitePct(Long jobId) {
        JobOrder j = service.job(jobId);
        if ("COMPLETED".equals(j.getStatus())) return 100;
        return reports.latestProgress(jobId, org.springframework.data.domain.PageRequest.of(0, 1)).stream().findFirst().orElse(null);
    }

    /** What one billing takes of the contract: a progress billing counts without the downpayment it recoups. */
    static BigDecimal share(ClientBilling b, BigDecimal contract) {
        if (contract.signum() == 0 || "RETENTION".equals(b.kind) || "VOID".equals(b.status)) return BigDecimal.ZERO;
        BigDecimal net = "DOWNPAYMENT".equals(b.kind) ? b.gross : b.gross.subtract(b.recoupment);
        return net.multiply(HUNDRED).divide(contract, 6, RoundingMode.HALF_UP);
    }

    @Transactional(readOnly = true)
    public Room room(Long jobId) {
        JobContract c = service.contract(jobId);
        BigDecimal dp = BigDecimal.ZERO, pr = BigDecimal.ZERO;
        for (ClientBilling b : billings.findByJobOrderIdOrderByIdAsc(jobId)) {
            if ("DOWNPAYMENT".equals(b.kind)) dp = dp.add(share(b, c.contractAmount)); else pr = pr.add(share(b, c.contractAmount));
        }
        for (BillingRequest r : requests.findByJobOrderIdAndStatusIn(jobId, BillingRequest.LIVE)) {
            if (r.billPct == null) continue;
            if ("DOWNPAYMENT".equals(r.kind)) dp = dp.add(r.billPct); else pr = pr.add(r.billPct);
        }
        return new Room(sitePct(jobId), dp, pr, c.dpPct.subtract(dp).max(BigDecimal.ZERO));
    }

    /** Refuses a progress billing that would bring the total above the progress of the site. */
    private static void align(Integer site, BigDecimal used, BigDecimal now, String usedText) {
        if (site == null) throw new IllegalStateException("Post a site report with the progress (%) of the job first. Billing follows the progress of the site.");
        BigDecimal total = used.add(now);
        if (total.compareTo(BigDecimal.valueOf(site).add(HAIR)) <= 0) return;
        BigDecimal left = BigDecimal.valueOf(site).subtract(used).max(BigDecimal.ZERO);
        throw new IllegalStateException("Not yet. The site is at " + site + "%, but " + usedText + " + " + pct(now) + " now = " + pct(total) + ". "
                + (left.compareTo(HAIR) > 0 ? "You can bill up to " + pct(left) + " now." : "You can bill again when the site progress goes up."));
    }

    /** Checked again when Accounting submits a progress billing: billings already issued plus this one. */
    void checkAligned(ClientBilling b, JobContract c) {
        BigDecimal used = BigDecimal.ZERO;
        for (ClientBilling x : billings.findByJobOrderIdOrderByIdAsc(b.jobOrderId)) if (x.isIssued() && !x.id.equals(b.id)) used = used.add(share(x, c.contractAmount));
        align(sitePct(b.jobOrderId), used, share(b, c.contractAmount), pct(used) + " already billed");
    }

    // ================================================================== the request

    @Transactional
    public BillingRequest request(Long jobId, String kind, BigDecimal billPct, String note, String site, List<MultipartFile> letter, User me) throws IOException {
        JobOrder j = service.job(jobId);
        if ("CANCELLED".equals(j.getStatus())) throw new IllegalStateException("This job order is cancelled.");
        BillingRequest r = new BillingRequest();
        r.jobOrderId = jobId; r.kind = List.of("DOWNPAYMENT", "RETENTION").contains(kind) ? kind : "PROGRESS";
        r.note = note == null || note.isBlank() ? null : cut(note.trim(), 1000);
        r.requestedBy = me.getName(); r.requestedById = me.getId();
        Room room = room(jobId);
        switch (r.kind) {
            case "DOWNPAYMENT" -> {
                boolean terms = contracts.existsById(jobId);
                if (terms && !room.isDpOpen()) throw new IllegalStateException("The whole downpayment is already billed or requested.");
                BigDecimal p = billPct == null ? room.dpLeft() : percent(billPct);
                if (p.signum() <= 0) throw new IllegalArgumentException("Enter the downpayment % to bill.");
                if (terms && p.compareTo(room.dpLeft().add(HAIR)) > 0) throw new IllegalStateException("Only " + pct(room.dpLeft()) + " of the downpayment is left to bill.");
                // before any progress billing the downpayment does not depend on the site; after that it counts like the rest
                if (room.progress().signum() > 0) align(room.site(), room.getUsed(), p, room.getUsedText() + " already billed or requested");
                files.check(letter, true, "Attach the billing letter signed by the client. The downpayment goes to Accounting with it.");
                r.billPct = p; r.progressPct = room.site(); r.status = "OPEN"; r.signedAt = LocalDateTime.now();
            }
            case "RETENTION" -> {
                if (requests.findByJobOrderIdAndStatusIn(jobId, BillingRequest.LIVE).stream().anyMatch(x -> "RETENTION".equals(x.kind)))
                    throw new IllegalStateException("The retention is already requested.");
                files.check(letter, false, null);
                r.status = "OPEN";
            }
            default -> {
                if (billPct == null || billPct.signum() <= 0) throw new IllegalArgumentException("Enter the % to bill this time.");
                BigDecimal p = percent(billPct);
                align(room.site(), room.getUsed(), p, room.dp().signum() > 0 && room.progress().signum() == 0
                        ? pct(room.dp()) + " downpayment" : room.getUsedText() + " already billed or requested");
                enough(jobId, room, p);
                String at = sites.clean(site);
                if (at != null && j.getSite() == null) { j.setSite(at); jobs.save(j); }
                if (j.getSite() == null && sites.sites().size() > 1) throw new IllegalArgumentException("Choose the location of the job, so the request goes to its project manager.");
                files.check(letter, false, null);
                r.billPct = p; r.progressPct = room.site(); r.status = "WAIT_PM";
            }
        }
        requests.save(r);
        files.addOwn(Owner.BILLREQ, r.id, letter, "Billing letter", me);
        if (r.isOpen()) toAccounting(r, j, me); else ask(r, j, Step.BILLREQ_PM, me);
        return r;
    }

    /** The first progress billing also carries the retention on the downpayment, so a very small one would leave nothing to collect. */
    private void enough(Long jobId, Room room, BigDecimal p) {
        JobContract c = service.contract(jobId);
        if (c.contractAmount.signum() == 0) return;
        BigDecimal recouped = service.summary(jobId).recouped().multiply(HUNDRED).divide(c.contractAmount, 6, RoundingMode.HALF_UP);
        BigDecimal open = room.dp().subtract(recouped).max(BigDecimal.ZERO), keep = HUNDRED.subtract(c.retentionPct);
        if (keep.signum() <= 0 || p.add(open).multiply(keep).compareTo(open.multiply(HUNDRED)) > 0) return;
        BigDecimal least = open.multiply(c.retentionPct).divide(keep, 0, RoundingMode.FLOOR).add(BigDecimal.ONE);
        throw new IllegalStateException("Too small: the " + pct(c.retentionPct) + " retention would take all of it. Bill at least " + pct(least) + ".");
    }

    private static BigDecimal percent(BigDecimal p) {
        if (p.signum() < 0 || p.compareTo(HUNDRED) > 0) throw new IllegalArgumentException("The % must be 0 to 100.");
        return p.setScale(2, RoundingMode.HALF_UP);
    }

    public BillingRequest find(Long id) { return requests.findById(id).orElseThrow(() -> new IllegalArgumentException("Billing request not found.")); }

    // ================================================================== approval: Project Manager, then Operations Manager

    /** The people set in Users for this step, or an administrator. */
    public boolean canDecide(BillingRequest r, User u) {
        return switch (r.status) {
            case "WAIT_PM" -> u != null && (AccessService.isAdminRole(u.getRole()) || sites.handles(u, service.job(r.jobOrderId).getSite()));
            case "WAIT_OM" -> flows.canOrAdmin(u, Step.BILLREQ_OM);
            default -> false;
        };
    }

    @Transactional
    public String approve(Long id, User me) {
        BillingRequest r = find(id);
        mustDecide(r, me);
        JobOrder j = service.job(r.jobOrderId);
        LocalDateTime now = LocalDateTime.now();
        if ("WAIT_PM".equals(r.status)) {
            r.pmBy = me.getName(); r.pmAt = now;
            // an administrator, or whoever holds both steps, approves once for both
            if (!flows.canOrAdmin(me, Step.BILLREQ_OM)) {
                r.status = "WAIT_OM"; requests.save(r);
                ask(r, j, Step.BILLREQ_OM, me);
                return "Approved. It now goes to " + flows.names(Step.BILLREQ_OM) + ".";
            }
        }
        r.omBy = me.getName(); r.omById = me.getId(); r.omAt = now; r.status = "WAIT_CL";
        requests.save(r);
        tell(r, me, "Billing request approved: " + number(j), r.getTitle() + ". Have the client sign the billing letter, then attach it.");
        return "Approved. Next: the client signs the billing letter and the site attaches it.";
    }

    @Transactional
    public String giveBack(Long id, String note, User me) {
        BillingRequest r = find(id);
        mustDecide(r, me);
        if (note == null || note.isBlank()) throw new IllegalArgumentException("Say what should change.");
        r.status = "RETURNED"; r.returnNote = cut(note.trim(), 600); r.closedBy = me.getName(); r.closedAt = LocalDateTime.now();
        requests.save(r);
        tell(r, me, "Billing request returned: " + number(service.job(r.jobOrderId)), r.getTitle() + ". " + r.returnNote);
        return "Returned to " + r.requestedBy + ".";
    }

    private void mustDecide(BillingRequest r, User me) {
        if (!r.isWaitingApproval()) throw new IllegalStateException("This request is not waiting for approval: " + r.getStatusLabel() + ".");
        if (!canDecide(r, me)) throw new IllegalStateException("This step is for " + ("WAIT_PM".equals(r.status) ? sites.names(service.job(r.jobOrderId).getSite()) : flows.names(Step.BILLREQ_OM)) + ".");
    }

    /** The letter came back signed by the client: the request goes to Accounting. */
    @Transactional
    public void signed(Long id, List<MultipartFile> letter, User me) throws IOException {
        BillingRequest r = find(id);
        if (!"WAIT_CL".equals(r.status)) throw new IllegalStateException("This request is not waiting for the client's signature: " + r.getStatusLabel() + ".");
        files.check(letter, true, "Attach the billing letter signed by the client.");
        files.addOwn(Owner.BILLREQ, r.id, letter, "Signed by the client", me);
        r.status = "OPEN"; r.signedAt = LocalDateTime.now();
        requests.save(r);
        toAccounting(r, service.job(r.jobOrderId), me);
    }

    @Transactional
    public void withdraw(Long id, User me) {
        BillingRequest r = find(id);
        if (!r.isLive()) throw new IllegalStateException("This request is already " + r.getStatusLabel().toLowerCase() + ".");
        if (!canWithdraw(r, me)) throw new IllegalStateException("Only " + r.requestedBy + " or an administrator can withdraw this request.");
        close(r, me);
    }
    public boolean canWithdraw(BillingRequest r, User u) { return r.isLive() && u != null && (u.getId().equals(r.requestedById) || AccessService.isAdminRole(u.getRole())); }

    void close(BillingRequest r, User me) {
        r.status = "CLOSED"; r.closedBy = me.getName(); r.closedAt = LocalDateTime.now();
        requests.save(r);
    }

    // ================================================================== Accounting

    /** Makes the billing of a request, filled in with the requested %. Only this request is marked billed. */
    @Transactional
    public ClientBilling bill(BillingRequest r, User me) {
        if (!r.isOpen()) throw new IllegalStateException("This request is not with Accounting: " + r.getStatusLabel() + ".");
        JobContract c = service.contract(r.jobOrderId);
        BigDecimal amount = r.billPct == null ? null : ClientBillingService.pctOf(c.contractAmount, r.billPct);
        ClientBilling b = switch (r.kind) {
            case "DOWNPAYMENT" -> service.draftDownpayment(r.jobOrderId, amount, me);
            case "RETENTION" -> service.draftRetention(r.jobOrderId, null, me);
            default -> service.draftProgress(r.jobOrderId, amount, me);
        };
        r.status = "BILLED"; r.closedBy = me.getName(); r.closedAt = LocalDateTime.now(); r.billingId = b.id;
        requests.save(r);
        return b;
    }

    public BillingRequest of(ClientBilling b) { return b.id == null ? null : requests.findByBillingId(b.id).stream().findFirst().orElse(null); }

    /** The request came with a file (the letter signed by the client, a certificate of acceptance). */
    public boolean hasFile(BillingRequest r) { return r != null && !files.list(Owner.BILLREQ.name(), r.id).isEmpty(); }

    /** Approved by the PM and OM, signed by the client and billed at the % they approved: Accounting only records it. */
    public boolean recordOnly(ClientBilling b, BillingRequest r) {
        return r != null && "PROGRESS".equals(b.kind) && r.billPct != null && r.omAt != null && r.signedAt != null && hasFile(r)
                && share(b, service.contract(b.jobOrderId).contractAmount).subtract(r.billPct).abs().compareTo(HAIR) <= 0;
    }

    /** The billing was deleted or voided: its request is with Accounting again. */
    void reopen(Long billingId) {
        for (BillingRequest r : requests.findByBillingId(billingId)) {
            r.billingId = null; r.status = "OPEN"; r.closedBy = null; r.closedAt = null;
            requests.save(r);
        }
    }

    // ================================================================== for the pages

    /** A request with what the page shows about it. */
    public record Row(BillingRequest r, String job, ClientBilling billing, List<Attachment> letters, boolean canDecide, boolean canWithdraw) {
        /** Where the request is, including the billing made from it. */
        public String getState() {
            if (billing == null) return r.getStatusLabel();
            return switch (billing.status) {
                case "DRAFT" -> "Accounting is preparing the billing";
                case "FOR_APPROVAL" -> "Billing for approval";
                case "ISSUED" -> "Billed, waiting for collection";
                case "PARTIAL" -> "Billed, partly collected";
                case "PAID" -> "Collected";
                default -> r.getStatusLabel();
            };
        }
        public String getTone() {
            return "RETURNED".equals(r.status) || "CLOSED".equals(r.status) ? "status-rejected" : billing != null && billing.isIssued() ? "status-accepted" : "status-sent";
        }
    }

    @Transactional(readOnly = true)
    public List<Row> rows(List<BillingRequest> list, User me) {
        if (list.isEmpty()) return List.of();
        Map<Long, List<Attachment>> letters = files.listMany(Owner.BILLREQ.name(), list.stream().map(r -> r.id).toList());
        Map<Long, ClientBilling> bills = new HashMap<>();
        billings.findAllById(list.stream().map(r -> r.billingId).filter(Objects::nonNull).toList()).forEach(b -> bills.put(b.id, b));
        Map<Long, String> labels = new HashMap<>();
        for (BillingRequest r : list) labels.computeIfAbsent(r.jobOrderId, service::jobLabel);
        return list.stream().map(r -> new Row(r, labels.get(r.jobOrderId), r.billingId == null ? null : bills.get(r.billingId),
                letters.getOrDefault(r.id, List.of()), canDecide(r, me), canWithdraw(r, me))).toList();
    }

    @Transactional(readOnly = true)
    public List<Row> ofJob(Long jobId, User me) { return rows(requests.findByJobOrderIdOrderByIdDesc(jobId), me); }

    @Transactional(readOnly = true)
    public List<Row> withAccounting(Long jobId, User me) {
        return rows(jobId == null ? requests.findByStatusOrderByIdAsc("OPEN") : requests.findByJobOrderIdAndStatusOrderByIdAsc(jobId, "OPEN"), me);
    }

    /** Requests waiting at the steps this person holds. */
    @Transactional(readOnly = true)
    public List<Row> waitingFor(Set<Step> steps, User me) {
        List<String> states = new ArrayList<>();
        if (steps.contains(Step.BILLREQ_PM)) states.add("WAIT_PM");
        if (steps.contains(Step.BILLREQ_OM)) states.add("WAIT_OM");
        if (states.isEmpty()) return List.of();
        // a project manager sees the jobs at their location only
        return rows(requests.findByStatusInOrderByIdAsc(states).stream()
                .filter(r -> !"WAIT_PM".equals(r.status) || sites.handles(me, service.job(r.jobOrderId).getSite())).toList(), me);
    }

    // ================================================================== notices

    private void ask(BillingRequest r, JobOrder j, Step step, User by) {
        String subject = "Billing request for approval: " + number(j) + " · " + r.getTitle();
        for (User u : step == Step.BILLREQ_PM ? sites.managersOf(j.getSite()) : flows.people(step)) {
            if (u.getId().equals(by.getId())) continue;
            if (u.getEmail() == null || u.getEmail().isBlank()) { notices.add(u.getId(), "APPROVAL", subject, r.requestedBy, "/Approvals"); continue; }
            email.sendHtml(u.getEmail(), null, by.getEmail(), subject, mails.mail("<p>" + esc(r.requestedBy) + " asks to bill the client.</p><p><b>" + esc(service.jobLabel(j.getId())) + "</b><br>"
                    + esc(r.getTitle()) + "<br>Site progress: " + r.progressPct + "%</p>" + (r.note == null ? "" : "<blockquote>" + esc(r.note) + "</blockquote>"), "/Approvals", "Open Approvals"),
                    subject + "\n\n" + email.link("/Approvals"));
        }
    }

    private void tell(BillingRequest r, User by, String subject, String body) {
        if (r.requestedById == null || r.requestedById.equals(by.getId())) return;
        String path = "/JobOrders/" + r.jobOrderId;
        User u = users.findById(r.requestedById).orElse(null);
        if (u == null) return;
        if (u.getEmail() == null || u.getEmail().isBlank()) { notices.add(u.getId(), "DECISION", subject, body, path); return; }
        email.sendHtml(u.getEmail(), null, by.getEmail(), subject, mails.mail("<p>" + esc(by.getName()) + ": " + esc(body) + "</p>", path, "Open the job order"), subject + "\n\n" + body + "\n\n" + email.link(path));
    }

    private void toAccounting(BillingRequest r, JobOrder j, User me) {
        notices.toModule(AccessModule.ACCOUNTING, me, "APPROVAL", "Billing to record: " + number(j) + " · " + r.getTitle(),
                me.getName() + (r.signedAt == null ? "" : " · signed by the client"), "/Accounting/Billing/job/" + r.jobOrderId);
    }

    private static String number(JobOrder j) { return j.getJobOrderNumber() == null ? "JO #" + j.getId() : j.getJobOrderNumber(); }
    private static String esc(String s) { return s == null ? "" : htmlEscape(s); }
    private static String cut(String s, int n) { return s.length() <= n ? s : s.substring(0, n); }
}
