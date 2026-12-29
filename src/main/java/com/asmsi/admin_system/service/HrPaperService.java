package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.inventory.InventoryService;
import com.asmsi.admin_system.inventory.SupplierRepository;
import com.asmsi.admin_system.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;

import static com.asmsi.admin_system.service.MailLayout.esc;

/**
 * HR's memos and contracts: issuing them and signing them on the portal. Each employee's copy and each contract has a random
 * link, so someone without an account can sign too, on their own phone or on HR's screen.
 */
@Service
public class HrPaperService {

    private static final SecureRandom RANDOM = new SecureRandom();
    static String token() { byte[] b = new byte[24]; RANDOM.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }

    private final HrMemoRepository memos;
    private final HrMemoCopyRepository copies;
    private final HrContractRepository contracts;
    private final EmployeeRepository employees;
    private final OrganizationNodeRepository nodes;
    private final SupplierRepository suppliers;
    private final UserSignatureRepository signatures;
    private final InventoryService numbers;
    private final HrNotices notices;
    private final NoticeService bell;
    private final EmailService email;
    private final AttachmentService files;

    public HrPaperService(HrMemoRepository memos, HrMemoCopyRepository copies, HrContractRepository contracts, EmployeeRepository employees, OrganizationNodeRepository nodes,
                          SupplierRepository suppliers, UserSignatureRepository signatures, InventoryService numbers, HrNotices notices, NoticeService bell, EmailService email, AttachmentService files) {
        this.memos = memos; this.copies = copies; this.contracts = contracts; this.employees = employees; this.nodes = nodes; this.suppliers = suppliers;
        this.signatures = signatures; this.numbers = numbers; this.notices = notices; this.bell = bell; this.email = email; this.files = files;
    }

    private byte[] signatureOf(User u) { return signatures.findById(u.getId()).map(s -> s.image).orElse(null); }
    private String titleOf(User u) { return nodes.findByAccountUserId(u.getId()).stream().filter(n -> !n.isResigned()).map(OrganizationNode::getTitle).filter(t -> t != null && !t.isBlank()).findFirst().orElse(null); }

    // ---------------------------------------------------------------- memos

    /** Saves a new memo or changes a draft, with a copy for each employee. */
    @Transactional
    public HrMemo saveMemo(HrMemo m, Collection<Employee> people, User by) {
        if (people.isEmpty()) throw new IllegalArgumentException("Choose who the memo is for.");
        if (m.id == null) { m.number = numbers.nextNumber("hr_memo", "MEMO"); m.preparedBy = by.getName(); }
        else copies.deleteAll(copies.findByMemoIdOrderByEmployeeNameAsc(m.id));
        memos.save(m);
        for (Employee e : people) {
            HrMemoCopy c = new HrMemoCopy();
            c.memoId = m.id; c.employeeId = e.getId(); c.employeeName = e.getFullName(); c.position = e.getPosition(); c.department = e.getDepartment(); c.publicToken = token();
            copies.save(c);
        }
        return m;
    }

    /** Gives the memo to its employees. Everyone with an account gets it in their bell; a notice or warning is also emailed. */
    @Transactional
    public String issue(HrMemo m, User by) {
        if (!m.isDraft()) throw new IllegalStateException("This memo was already issued.");
        m.status = "ISSUED"; m.issuedAt = LocalDateTime.now(); m.issuedBy = by.getName(); m.issuedTitle = titleOf(by); m.issuerSig = signatureOf(by);
        memos.save(m);
        List<HrMemoCopy> all = copies.findByMemoIdOrderByEmployeeNameAsc(m.id);
        int unreached = 0; String last = "";
        for (HrMemoCopy c : all) {
            String title = m.getKindLabel() + ": " + m.subject;
            if (m.isGeneral()) { if (!notices.bellOnly(c.employeeId, title, "Please read it and sign that you received it.", "/m/" + c.publicToken)) unreached++; }
            else {
                last = notices.personal(c.employeeId, by, title, "<p>HR sent you a <b>" + esc(m.getKindLabel().toLowerCase()) + "</b> (" + esc(m.number) + "): " + esc(m.subject) + ".</p><p>Please read it and sign that you received it."
                        + (m.replyBy == null ? "" : " Your written explanation is due on <b>" + HrNotices.date(m.replyBy) + "</b>; you can write it on the same page.") + "</p>", "/m/" + c.publicToken, "Open and sign");
                if (last.startsWith(" No email")) unreached++;
            }
        }
        if (all.size() == 1 && !m.isGeneral()) return last;
        return unreached == 0 ? "" : " " + unreached + " of " + all.size() + " can't be reached through the portal" + (m.isGeneral() ? " (no account)" : " (no email address)") + ". Print it for them, or let them sign on your screen.";
    }

    @Transactional
    public void cancel(HrMemo m, String reason, User by) {
        if (!m.isIssued()) throw new IllegalStateException("Only an issued memo can be cancelled.");
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("Write why it is cancelled.");
        m.status = "CANCELLED"; m.cancelledBy = by.getName(); m.cancelReason = cut(reason, 300);
        memos.save(m);
        for (HrMemoCopy c : copies.findByMemoIdOrderByEmployeeNameAsc(m.id)) notices.bellOnly(c.employeeId, "Cancelled: " + m.getKindLabel() + " " + m.number, m.subject, "/m/" + c.publicToken);
    }

    @Transactional
    public void signMemo(HrMemoCopy c, String signature, User screen) {
        HrMemo m = open(c);
        if (c.isSigned()) throw new IllegalStateException("This memo is already signed.");
        c.signature = SignatureImages.decodePng(signature); c.signedAt = LocalDateTime.now(); c.signedHow = how(c.employeeId, screen);
        copies.save(c);
        if (!m.isGeneral()) bell.toModule(AccessModule.HR, null, "INFO", "Received and signed: " + m.number + " · " + c.employeeName, m.getKindLabel() + ", " + m.subject, "/HR/Memos/" + m.id);
    }

    @Transactional
    public void reply(HrMemoCopy c, String text) {
        HrMemo m = open(c);
        if (m.isGeneral()) throw new IllegalStateException("This memo does not ask for an explanation.");
        if (c.reply != null) throw new IllegalStateException("Your explanation was already sent.");
        if (text == null || text.isBlank()) throw new IllegalArgumentException("Write your explanation first.");
        if (text.trim().length() > 5000) throw new IllegalArgumentException("The explanation is too long. Keep it under 5,000 characters.");
        c.reply = text.trim(); c.repliedAt = LocalDateTime.now();
        copies.save(c);
        bell.toModule(AccessModule.HR, null, "INFO", "Explanation from " + c.employeeName, m.number + ", " + m.subject, "/HR/Memos/" + m.id);
    }

    private HrMemo open(HrMemoCopy c) {
        HrMemo m = memos.findById(c.memoId).orElseThrow(() -> new IllegalStateException("This memo no longer exists."));
        if (!m.isIssued()) throw new IllegalStateException("This memo is not open for signing.");
        return m;
    }

    /** Signed on paper, or the employee would not sign. Written by HR. */
    @Transactional
    public void paper(HrMemoCopy c, boolean refused, String note, User by) {
        open(c);
        if (c.isSigned()) throw new IllegalStateException("This memo is already signed.");
        if (refused) {
            if (note == null || note.isBlank()) throw new IllegalArgumentException("Write who was there when the employee would not sign.");
            c.refusedAt = LocalDateTime.now(); c.refusedNote = cut(note, 300); c.refusedBy = by.getName();
        } else { c.signedAt = LocalDateTime.now(); c.signedHow = "on paper, recorded by " + by.getName(); }
        copies.save(c);
    }

    // ---------------------------------------------------------------- contracts

    /** CBM's side signs with the saved signature of an administrator, and the other side gets the link. */
    @Transactional
    public String signAndSend(HrContract c, User by) {
        if (!c.isDraft()) throw new IllegalStateException("This contract was already sent.");
        if (!AccessService.isAdminRole(by.getRole())) throw new IllegalStateException("Only an administrator can sign for CBM.");
        if (c.body.contains(ContractTexts.BLANK)) throw new IllegalStateException("The contract still has blank lines (____). Complete them first.");
        byte[] sig = signatureOf(by);
        if (sig == null) throw new IllegalStateException("Save your signature on My profile first. It is printed on the contracts you sign.");
        c.cbmSigner = by.getName(); c.cbmSignerTitle = titleOf(by); c.cbmSig = sig; c.cbmSignedAt = LocalDateTime.now();
        c.status = "SENT"; if (c.publicToken == null) c.publicToken = token();
        contracts.save(c);
        return tell(c, by);
    }

    /** Emails the link again. */
    public String tell(HrContract c, User by) {
        if (!c.isSent()) throw new IllegalStateException("This contract is not waiting for a signature.");
        String subject = "For your signature: " + c.title + " (" + c.number + ")";
        String html = "<p>CBM signed the <b>" + esc(c.title) + "</b> (" + esc(c.number) + "). Please read it and sign it on the page below. You can also print or save a copy there.</p>";
        if (c.employeeId != null) return notices.personal(c.employeeId, by, subject, html, "/c/" + c.publicToken, "Read and sign");
        if (c.partyEmail == null || c.partyEmail.isBlank()) return " No email was sent: " + c.partyName + " has no email address. Copy the link below, or let them sign on your screen.";
        String link = email.link("/c/" + c.publicToken);
        email.sendHtml(c.partyEmail.trim(), null, by.getEmail(), subject, MailLayout.page("<p>Hello " + esc(c.partyName) + ",</p>" + html, link, "Read and sign"), subject + "\n\n" + link);
        return " An email goes to " + c.partyEmail.trim() + ".";
    }

    @Transactional
    public void signContract(HrContract c, String name, String signature, boolean agree, User screen, String ip) {
        if (!c.isSent()) throw new IllegalStateException("This contract is not open for signing.");
        if (!agree) throw new IllegalArgumentException("Tick the box to confirm that you read and agree to the contract.");
        if (name == null || name.trim().length() < 2) throw new IllegalArgumentException("Type your full name.");
        c.partySig = SignatureImages.decodePng(signature); c.partySigner = cut(name, 160); c.signedAt = LocalDateTime.now(); c.signedHow = how(c.employeeId, screen); c.signedIp = cut(ip, 64);
        c.status = "SIGNED";
        contracts.save(c);
        bell.toModule(AccessModule.HR, null, "DECISION", "Contract signed: " + c.partyName, c.number + ", " + c.title, "/HR/Contracts/" + c.id);
    }

    /** Signed on paper: the scanned copy must be attached. */
    @Transactional
    public void contractOnPaper(HrContract c, java.time.LocalDate on, User by) {
        if (!c.isDraft() && !c.isSent()) throw new IllegalStateException("This contract is already " + c.getStatusLabel().toLowerCase() + ".");
        if (files.list("CONTRACT", c.id).isEmpty()) throw new IllegalStateException("Attach the signed copy under Files first.");
        if (on == null || on.isAfter(java.time.LocalDate.now())) throw new IllegalArgumentException("Enter the date it was signed. It can't be after today.");
        c.status = "SIGNED"; c.signedAt = on.atStartOfDay(); c.signedHow = "on paper, recorded by " + by.getName();
        contracts.save(c);
    }

    @Transactional
    public void cancel(HrContract c, String reason, User by) {
        if ("CANCELLED".equals(c.status)) throw new IllegalStateException("This contract is already cancelled.");
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("Write why it is cancelled or ended.");
        c.status = "CANCELLED"; c.cancelledBy = by.getName(); c.cancelReason = cut(reason, 300);
        contracts.save(c);
    }

    // ---------------------------------------------------------------- helpers

    /** The employee record of a signed-in person, through their box on the org chart. */
    public Employee employeeOf(User u) {
        if (u == null) return null;
        for (OrganizationNode n : nodes.findByAccountUserId(u.getId())) { Employee e = employees.findByOrgNodeId(n.getId()).orElse(null); if (e != null) return e; }
        return null;
    }

    private String how(Long employeeId, User screen) {
        if (screen == null) return "through the private link";
        Employee mine = employeeOf(screen);
        return employeeId != null && mine != null && employeeId.equals(mine.getId()) ? "signed in as " + screen.getUsername() : "in person, on the screen of " + screen.getName();
    }

    static String cut(String s, int n) { if (s == null || s.isBlank()) return null; String t = s.trim(); return t.length() <= n ? t : t.substring(0, n); }
}
