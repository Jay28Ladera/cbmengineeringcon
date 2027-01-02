package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.*;

/** Files attached to job orders, employees, quotations, purchasing and accounting documents. */
@Service("attachments")
public class AttachmentService {

    public static final long MAX_BYTES = 10L * 1024 * 1024;

    /** Records that can hold files, the module that guards them, and the usual kinds of document. */
    public enum Owner {
        JOB("Job order", AccessModule.IMPLEMENTATION, "/JobOrders/%d", "JHA / safety", "Permit", "Drawing / plan", "Contract / client PO", "Report to client", "Photo", "Other"),
        QUOTATION("Quotation", AccessModule.INQUIRY, "/Quotations/%d", "Client request", "Drawing / plan", "Supplier quotation", "Report to client", "Other"),
        EMPLOYEE("Employee", AccessModule.HR, "/HR/Employees", "Resume / application", "Contract", "Government ID", "Certificate / training", "Medical", "Memo", "Other"),
        LEAVE("Leave", AccessModule.HR, "/HR/Leave", "Medical certificate", "Leave form", "Other"),
        CANVASS("Canvass", AccessModule.PURCHASING, "/Purchasing/Canvasses/%d", "Supplier quotation", "Other"),
        PO("Purchase order", AccessModule.PURCHASING, "/Purchasing/Procurements/%d", "Supplier quotation", "Delivery receipt", "Invoice", "Other"),
        RECEIPT("Stock receiving", AccessModule.INVENTORY, "/Inventory/StockReceiving/%d", "Delivery receipt", "Invoice", "Photo", "Other"),
        SAFETY("Safety record", AccessModule.IMPLEMENTATION, "/JobOrders/safety/%d", "Photo", "Attendance sheet", "Permit", "Other"),
        ISSUE("Problem report", AccessModule.IMPLEMENTATION, "/Issues/%d", "Photo", "Document", "Other"),
        INCIDENT("Incident report", AccessModule.IMPLEMENTATION, "/Safety/Incidents/%d", "Photo", "Signed form", "Medical certificate", "Police report", "Other"),
        MEMO("Memo or warning", AccessModule.HR, "/HR/Memos/%d", "Signed copy", "Evidence", "Written explanation", "Other"),
        CONTRACT("Contract", AccessModule.HR, "/HR/Contracts/%d", "Signed copy", "Government ID", "Attachment to the contract", "Other"),
        APPLICANT("Job applicant", AccessModule.HR, "/HR/Applicants/%d", "Resume", "Cover letter", "Picture", "Certificate", "Other"),
        REMITTANCE("Remittance", AccessModule.ACCOUNTING, "/Accounting/Remittances", "Proof of payment", "Contribution list", "Other"),
        TAXFORM("BIR 2307 to give", AccessModule.ACCOUNTING, "/Accounting/Bir", "Signed 2307", "Proof of receipt", "Other"),
        LOAN("Loan or cash advance", AccessModule.HR, "/HR/Loans", "Signed request", "Proof of release", "Other"),
        ISSUANCE("Stock issuance", AccessModule.INVENTORY, "/Inventory/StockIssuance/%d", "Signed slip", "Photo", "Other"),
        VEHCHECK("Vehicle checklist", AccessModule.INVENTORY, "/Vehicles/check/%d", "Photo", "Other"),
        REPAIR("Vehicle repair", AccessModule.INVENTORY, "/Vehicles/Repairs", "Official receipt", "Photo", "Other"),
        BILLREQ("Billing request", AccessModule.IMPLEMENTATION, "/JobOrders", "Billing letter", "Signed by the client"),
        BILLING("Client billing", AccessModule.ACCOUNTING, "/Accounting/Billing/%d", "Report to client", "Accomplishment report", "Signed copy", "Other"),
        VOUCHER("Payment voucher", AccessModule.ACCOUNTING, "/Accounting/Payments/%d", "Invoice", "Official receipt", "Signed 2307", "Other"),
        MRF("Material request", null, "/MaterialRequests/%d", "Signed form", "Drawing / plan", "Photo", "Other"),
        SITE_REPORT("Site report", AccessModule.IMPLEMENTATION, "/JobOrders/SiteReports", "Site photo"),
        BILL("Supplier bill", AccessModule.ACCOUNTING, "/Accounting/Payables/%d", "Invoice", "Official receipt", "Delivery receipt", "Other"),
        PETTY("Petty cash voucher", AccessModule.ACCOUNTING, "/Accounting/PettyCash", "Official receipt", "Cash receipt / acknowledgment", "Other"),
        ADVANCE("Cash advance", AccessModule.ACCOUNTING, "/Accounting/PettyCash/advance/%d", "Official receipt", "Liquidation form", "Other"),
        COLLECTION("Collection", AccessModule.ACCOUNTING, "/Accounting/Collections/%d", "Official receipt issued", "Deposit slip", "Cheque copy", "Signed 2307", "Other"),
        JOURNAL("Journal entry", AccessModule.ACCOUNTING, "/Accounting/Journal/%d", "Supporting document", "Official receipt", "Other"),
        ANNOUNCE("Announcement", null, "/Admin/Announcements", "Picture"),
        ASSET("Fixed asset", AccessModule.ACCOUNTING, "/Accounting/FixedAssets/%d", "Invoice / OR", "Registration / title", "Photo", "Other");

        private final String label, path;
        private final AccessModule module;
        private final List<String> categories;
        Owner(String label, AccessModule module, String path, String... categories) {
            this.label = label; this.module = module; this.path = path; this.categories = List.of(categories);
        }
        public String getLabel() { return label; }
        public AccessModule getModule() { return module; }
        public List<String> getCategories() { return categories; }
        public String pathFor(Long id) { return path.contains("%d") ? String.format(path, id) : path; }
        static Owner parse(String v) { try { return valueOf(v.toUpperCase(Locale.ROOT)); } catch (RuntimeException e) { return null; } }
    }

    /** Types that are safe to open in the browser; anything else is downloaded. */
    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"),
            Map.entry("webp", "image/webp"), Map.entry("gif", "image/gif"), Map.entry("heic", "image/heic"), Map.entry("txt", "text/plain"), Map.entry("csv", "text/csv"),
            Map.entry("doc", "application/msword"), Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"), Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("ppt", "application/vnd.ms-powerpoint"), Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry("dwg", "application/acad"), Map.entry("dxf", "application/dxf"), Map.entry("zip", "application/zip"));
    private static final Set<String> INLINE = Set.of("application/pdf", "image/png", "image/jpeg", "image/webp", "image/gif");

    /** The type of a file that may be attached, from its name (null when it may not). */
    public static String typeOf(String fileName) {
        int dot = fileName == null ? -1 : fileName.lastIndexOf('.');
        return dot < 0 ? null : TYPES.get(fileName.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** True when a file of this type is shown in the browser rather than downloaded. */
    public static boolean opensInBrowser(String contentType) { return INLINE.contains(contentType); }

    private final AttachmentRepository files;
    private final AttachmentDataRepository data;
    private final AccessService access;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PhotoStorageService photos;

    public AttachmentService(AttachmentRepository files, AttachmentDataRepository data, AccessService access) {
        this.files = files; this.data = data; this.access = access;
    }

    public static Owner owner(String type) {
        Owner o = type == null ? null : Owner.parse(type);
        if (o == null) throw new IllegalArgumentException("Unknown kind of record.");
        return o;
    }

    /** For templates: the files of one record, newest first. */
    public List<Attachment> list(String type, Long id) {
        return id == null ? List.of() : files.findByOwnerTypeAndOwnerIdOrderByIdDesc(owner(type).name(), id);
    }
    public List<String> categories(String type) { return owner(type).getCategories(); }

    /** How many files each of these records has (records with none are left out). */
    public Map<Long, Long> counts(String type, Collection<Long> ids) {
        Map<Long, Long> m = new HashMap<>();
        if (ids == null || ids.isEmpty()) return m;
        for (Object[] r : files.countByOwner(owner(type).name(), ids)) m.put(((Number) r[0]).longValue(), ((Number) r[1]).longValue());
        return m;
    }

    /** The files of many records at once, oldest first within each record. */
    public Map<Long, List<Attachment>> listMany(String type, Collection<Long> ids) {
        Map<Long, List<Attachment>> m = new HashMap<>();
        if (ids == null || ids.isEmpty()) return m;
        for (Attachment a : files.findByOwnerTypeAndOwnerIdInOrderByIdAsc(owner(type).name(), ids)) m.computeIfAbsent(a.ownerId, k -> new ArrayList<>()).add(a);
        return m;
    }

    public static boolean isImage(String contentType) { return contentType != null && contentType.startsWith("image/"); }

    /** Accounting records: their files are receipts and proofs. */
    public boolean isAccounting(String type) { return owner(type).getModule() == AccessModule.ACCOUNTING; }

    public boolean canOpen(User u, Owner o) {
        if (o == Owner.ANNOUNCE) return u != null && AccessService.isAdminRole(u.getRole()); // readers get the picture from the pop-up
        return u != null && (o.getModule() == null || access.forUser(u).can(o.getModule())
                || o == Owner.LEAVE && flows.canOrAdmin(u, FlowService.Step.LEAVE_APPROVE) // the approver checks the certificate
                || o == Owner.BILLREQ && (access.forUser(u).can(AccessModule.ACCOUNTING) || flows.canOrAdmin(u, FlowService.Step.BILLREQ_PM) || flows.canOrAdmin(u, FlowService.Step.BILLREQ_OM)));
    }

    /** Signed employee contracts show the rate, which only administrators see. */
    private boolean showsRate(User u, Attachment a) {
        return "CONTRACT".equals(a.ownerType) && !AccessService.isAdminRole(u.getRole()) && contracts.findById(a.ownerId).map(c -> !c.isSubcontract()).orElse(true);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.asmsi.admin_system.repository.HrContractRepository contracts;

    @org.springframework.beans.factory.annotation.Autowired
    private FlowService flows;

    @org.springframework.beans.factory.annotation.Autowired
    private com.asmsi.admin_system.admin.SettingsService settings;

    /** Receipts and proofs are required on money records (Admin › Settings › Email & system). */
    public boolean isRequired() { return settings.app().isRequireFiles(); }

    /** Stops a step while the record has no file yet. */
    public void mustHave(Owner o, Long id, String message) {
        if (isRequired() && files.countByOwner(o.name(), List.of(id)).isEmpty()) throw new IllegalStateException(message);
    }

    /** Checks files sent together with a new record before that record is saved. Returns whether there are any. */
    public boolean check(List<MultipartFile> uploads, boolean needed, String message) {
        boolean any = false;
        for (MultipartFile f : uploads == null ? List.<MultipartFile>of() : uploads) {
            if (f == null || f.isEmpty()) continue;
            String name = f.getOriginalFilename() == null ? "file" : f.getOriginalFilename();
            if (typeOf(name) == null) throw new IllegalArgumentException("\"" + name + "\" can't be attached. Use PDF, pictures, Word, Excel or ZIP files.");
            if (f.getSize() > MAX_BYTES) throw new IllegalArgumentException("\"" + name + "\" is larger than 10 MB.");
            any = true;
        }
        if (!any && needed) throw new IllegalArgumentException(message);
        return any;
    }

    @Transactional
    public int add(Owner o, Long id, List<MultipartFile> uploads, String category, String note, User by) throws IOException {
        if (!canOpen(by, o)) throw new IllegalStateException("Your access does not include these files.");
        return store(o, id, uploads, category, note, by);
    }

    /** Files a person adds to their own record without having the module. The caller checks that the record is theirs. */
    @Transactional
    public int addOwn(Owner o, Long id, List<MultipartFile> uploads, String category, User by) throws IOException {
        if (!check(uploads, false, null)) return 0; // the file was optional
        return store(o, id, uploads, category, null, by);
    }

    private int store(Owner o, Long id, List<MultipartFile> uploads, String category, String note, User by) throws IOException {
        if (id == null) throw new IllegalArgumentException("Save the record first, then attach files.");
        int n = 0;
        for (MultipartFile f : uploads == null ? List.<MultipartFile>of() : uploads) {
            if (f == null || f.isEmpty()) continue;
            String name = f.getOriginalFilename() == null ? "file" : f.getOriginalFilename().replaceAll("^.*[\\\\/]", "").replaceAll("[\\p{Cntrl}]", "");
            int dot = name.lastIndexOf('.');
            String type = dot < 0 ? null : TYPES.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
            if (type == null) throw new IllegalArgumentException("\"" + name + "\" can't be attached. Use PDF, pictures, Word, Excel, PowerPoint, CAD (DWG/DXF), text or ZIP files.");
            if (f.getSize() > MAX_BYTES) throw new IllegalArgumentException("\"" + name + "\" is larger than 10 MB.");
            Attachment a = new Attachment();
            a.ownerType = o.name(); a.ownerId = id; a.fileName = keepEnd(name, 200); a.contentType = type; a.size = f.getSize();
            a.category = cut(category, 60); a.note = cut(note, 300);
            a.uploadedBy = by.getName(); a.uploadedById = by.getId(); a.uploadedAt = LocalDateTime.now();
            byte[] bytes = f.getBytes();
            // Pictures go to Cloudinary when it is set up; other files (and pictures when the upload fails) stay in the database.
            PhotoStorageService.Upload up = a.isImage() && photos != null ? photos.upload(bytes, folderOf(o)) : null;
            if (up != null) { a.cloudUrl = up.url(); a.cloudId = up.publicId(); }
            files.save(a);
            if (up == null) {
                AttachmentData d = new AttachmentData(a.id, bytes);
                d.thumb = Thumbs.of(bytes, type);
                data.save(d);
            }
            n++;
        }
        if (n == 0) throw new IllegalArgumentException("Choose a file to attach.");
        return n;
    }

    /** A file to send: its bytes, or for a picture on Cloudinary the address to send the browser to. */
    public record Download(Attachment file, byte[] bytes, boolean inline, String url) {}

    @Transactional(readOnly = true)
    public Optional<Download> open(Long id, User by) {
        return files.findById(id).filter(a -> canOpen(by, owner(a.ownerType)) && !showsRate(by, a)).flatMap(a -> a.isInCloud()
                ? Optional.of(new Download(a, null, true, a.cloudUrl))
                : data.findById(a.id).map(d -> new Download(a, d.data, INLINE.contains(a.contentType), null)));
    }

    /** A file whose access the caller has already checked (a reporter opening the photos of their own report). */
    @Transactional(readOnly = true)
    public Optional<Download> openChecked(Long id) {
        return files.findById(id).flatMap(a -> a.isInCloud()
                ? Optional.of(new Download(a, null, true, a.cloudUrl))
                : data.findById(a.id).map(d -> new Download(a, d.data, INLINE.contains(a.contentType), null)));
    }

    /** A small preview of a picture; the picture itself when no preview was made. */
    @Transactional(readOnly = true)
    public Optional<Preview> thumb(Long id, User by) {
        return files.findById(id).filter(a -> INLINE.contains(a.contentType) && isImage(a.contentType) && canOpen(by, owner(a.ownerType)) && !showsRate(by, a)).flatMap(a -> {
            if (a.isInCloud()) return Optional.of(new Preview(null, null, PhotoStorageService.previewOf(a.cloudUrl)));
            byte[] t = data.thumbOf(a.id);
            if (t != null) return Optional.of(new Preview(t, "image/jpeg", null));
            return data.findById(a.id).map(d -> new Preview(d.data, a.contentType, null));
        });
    }
    public record Preview(byte[] bytes, String contentType, String url) {}

    // ------------------------------------------------------------------ pictures on Cloudinary

    /** Pictures that can be kept on Cloudinary. */
    private static final Set<String> PICTURES = Set.of("image/jpeg", "image/png", "image/webp", "image/gif");

    private static String folderOf(Owner o) { return "files/" + o.name().toLowerCase(Locale.ROOT); }

    /** Pictures attached before Cloudinary was used, whose bytes are still in the database. */
    public long picturesInDatabase() { return files.countNotInCloud(PICTURES); }

    private final java.util.concurrent.atomic.AtomicBoolean moving = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile String moveNote;

    public boolean isMoving() { return moving.get(); }
    /** How the last move went, for Admin › Settings. */
    public String getMoveNote() { return moveNote; }

    /**
     * Moves the pictures still in the database to Cloudinary, one at a time in the background.
     * Returns false if a move is already running or Cloudinary is not set up.
     */
    public boolean startMoveToCloud() {
        if (photos == null || !photos.isCloudConfigured() || !moving.compareAndSet(false, true)) return false;
        moveNote = "Moving pictures to Cloudinary…";
        Thread t = new Thread(() -> {
            int moved = 0, failed = 0;
            try {
                Set<Long> skip = new HashSet<>();
                while (true) {
                    List<Long> ids = files.idsNotInCloud(PICTURES, org.springframework.data.domain.PageRequest.of(0, 20 + skip.size()));
                    ids = ids.stream().filter(i -> !skip.contains(i)).toList();
                    if (ids.isEmpty()) break;
                    for (Long id : ids) {
                        if (moveOne(id)) moved++; else { failed++; skip.add(id); }
                        moveNote = "Moving pictures to Cloudinary… " + moved + " moved so far.";
                    }
                }
                moveNote = moved + (moved == 1 ? " picture" : " pictures") + " moved to Cloudinary" + (failed > 0 ? "; " + failed + " could not be moved (they stay in the database)." : ".");
            } catch (RuntimeException e) {
                moveNote = "Moving stopped after " + moved + " pictures: " + e.getMessage();
            } finally {
                moving.set(false);
            }
        }, "pictures-to-cloud");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /** Uploads one picture and then removes its bytes from the database. */
    private boolean moveOne(Long id) {
        Attachment a = files.findById(id).orElse(null);
        if (a == null || a.isInCloud()) return true;
        AttachmentData d = data.findById(id).orElse(null);
        if (d == null || d.data == null) return false;
        PhotoStorageService.Upload up = photos.upload(d.data, folderOf(owner(a.ownerType)));
        if (up == null) return false;
        a.cloudUrl = up.url(); a.cloudId = up.publicId();
        files.save(a);
        data.deleteById(id);
        return true;
    }

    /** Removes a picture from Cloudinary once the removal is saved (never for a removal that was rolled back). */
    private void dropFromCloud(Attachment a) {
        if (!a.isInCloud() || photos == null) return;
        String cloudId = a.cloudId;
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { photos.delete(cloudId); }
                    });
        } else {
            photos.delete(cloudId);
        }
    }

    /** Removes every file of a record (used when the record itself is deleted). */
    @Transactional
    public void removeAll(Owner o, Long id) {
        for (Attachment a : files.findByOwnerTypeAndOwnerIdOrderByIdDesc(o.name(), id)) { data.deleteById(a.id); files.delete(a); dropFromCloud(a); }
    }

    /** Whoever attached a file, or an administrator, can remove it. */
    @Transactional
    public Attachment remove(Long id, User by) {
        Attachment a = files.findById(id).filter(x -> canOpen(by, owner(x.ownerType))).orElseThrow(() -> new IllegalStateException("That file no longer exists."));
        if (!by.getId().equals(a.uploadedById) && !AccessService.isAdminRole(by.getRole()))
            throw new IllegalStateException("Only " + a.uploadedBy + " or an administrator can remove this file.");
        data.deleteById(a.id);
        files.delete(a);
        dropFromCloud(a);
        return a;
    }

    private static String cut(String s, int n) { return s == null || s.isBlank() ? null : (s.trim().length() <= n ? s.trim() : s.trim().substring(0, n)); }
    private static String keepEnd(String s, int n) { return s.length() <= n ? s : s.substring(s.length() - n); }
}
