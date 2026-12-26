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
        CANVASS("Canvass", AccessModule.PURCHASING, "/Purchasing/Canvasses/%d", "Supplier quotation", "Other"),
        PO("Purchase order", AccessModule.PURCHASING, "/Purchasing/Procurements/%d", "Supplier quotation", "Delivery receipt", "Invoice", "Other"),
        RECEIPT("Stock receiving", AccessModule.INVENTORY, "/Inventory/StockReceiving/%d", "Delivery receipt", "Invoice", "Photo", "Other"),
        BILLING("Client billing", AccessModule.ACCOUNTING, "/Accounting/Billing/%d", "Report to client", "Accomplishment report", "Signed copy", "Other"),
        VOUCHER("Payment voucher", AccessModule.ACCOUNTING, "/Accounting/Payments/%d", "Invoice", "Official receipt", "Signed 2307", "Other"),
        MRF("Material request", null, "/MaterialRequests/%d", "Signed form", "Drawing / plan", "Photo", "Other"),
        SITE_REPORT("Site report", AccessModule.IMPLEMENTATION, "/JobOrders/SiteReports", "Site photo"),
        BILL("Supplier bill", AccessModule.ACCOUNTING, "/Accounting/Payables/%d", "Invoice", "Official receipt", "Delivery receipt", "Other"),
        PETTY("Petty cash voucher", AccessModule.ACCOUNTING, "/Accounting/PettyCash", "Official receipt", "Cash receipt / acknowledgment", "Other"),
        ADVANCE("Cash advance", AccessModule.ACCOUNTING, "/Accounting/PettyCash/advance/%d", "Official receipt", "Liquidation form", "Other"),
        COLLECTION("Collection", AccessModule.ACCOUNTING, "/Accounting/Collections/%d", "Official receipt issued", "Deposit slip", "Cheque copy", "Signed 2307", "Other"),
        JOURNAL("Journal entry", AccessModule.ACCOUNTING, "/Accounting/Journal/%d", "Supporting document", "Official receipt", "Other"),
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

    private final AttachmentRepository files;
    private final AttachmentDataRepository data;
    private final AccessService access;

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
        return u != null && (o.getModule() == null || access.forUser(u).can(o.getModule()));
    }

    @Transactional
    public int add(Owner o, Long id, List<MultipartFile> uploads, String category, String note, User by) throws IOException {
        if (!canOpen(by, o)) throw new IllegalStateException("Your access does not include these files.");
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
            files.save(a);
            byte[] bytes = f.getBytes();
            AttachmentData d = new AttachmentData(a.id, bytes);
            d.thumb = Thumbs.of(bytes, type);
            data.save(d);
            n++;
        }
        if (n == 0) throw new IllegalArgumentException("Choose a file to attach.");
        return n;
    }

    public record Download(Attachment file, byte[] bytes, boolean inline) {}

    @Transactional(readOnly = true)
    public Optional<Download> open(Long id, User by) {
        return files.findById(id).filter(a -> canOpen(by, owner(a.ownerType)))
                .flatMap(a -> data.findById(a.id).map(d -> new Download(a, d.data, INLINE.contains(a.contentType))));
    }

    /** A small preview of a picture; the picture itself when no preview was made. */
    @Transactional(readOnly = true)
    public Optional<Preview> thumb(Long id, User by) {
        return files.findById(id).filter(a -> INLINE.contains(a.contentType) && isImage(a.contentType) && canOpen(by, owner(a.ownerType))).flatMap(a -> {
            byte[] t = data.thumbOf(a.id);
            if (t != null) return Optional.of(new Preview(t, "image/jpeg"));
            return data.findById(a.id).map(d -> new Preview(d.data, a.contentType));
        });
    }
    public record Preview(byte[] bytes, String contentType) {}

    /** Removes every file of a record (used when the record itself is deleted). */
    @Transactional
    public void removeAll(Owner o, Long id) {
        for (Attachment a : files.findByOwnerTypeAndOwnerIdOrderByIdDesc(o.name(), id)) { data.deleteById(a.id); files.delete(a); }
    }

    /** Whoever attached a file, or an administrator, can remove it. */
    @Transactional
    public Attachment remove(Long id, User by) {
        Attachment a = files.findById(id).filter(x -> canOpen(by, owner(x.ownerType))).orElseThrow(() -> new IllegalStateException("That file no longer exists."));
        if (!by.getId().equals(a.uploadedById) && !AccessService.isAdminRole(by.getRole()))
            throw new IllegalStateException("Only " + a.uploadedBy + " or an administrator can remove this file.");
        data.deleteById(a.id);
        files.delete(a);
        return a;
    }

    private static String cut(String s, int n) { return s == null || s.isBlank() ? null : (s.trim().length() <= n ? s.trim() : s.trim().substring(0, n)); }
    private static String keepEnd(String s, int n) { return s.length() <= n ? s : s.substring(s.length() - n); }
}
