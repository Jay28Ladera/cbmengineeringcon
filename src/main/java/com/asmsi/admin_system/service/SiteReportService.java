package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.Attachment;
import com.asmsi.admin_system.entity.SiteReport;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.JobOrderRepository;
import com.asmsi.admin_system.repository.SiteReportRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** Daily site reports of job orders: what was done, with photos as proof. */
@Service("siteReports")
public class SiteReportService {

    public static final int MAX_PHOTOS = 15;
    static final AttachmentService.Owner OWNER = AttachmentService.Owner.SITE_REPORT;

    private final SiteReportRepository reports;
    private final JobOrderRepository jobOrders;
    private final AttachmentService attachments;

    public SiteReportService(SiteReportRepository reports, JobOrderRepository jobOrders, AttachmentService attachments) {
        this.reports = reports; this.jobOrders = jobOrders; this.attachments = attachments;
    }

    /** A report with its photos, ready to show. */
    public record Entry(SiteReport report, List<Attachment> photos) {
        public int getPhotoCount() { return photos.size(); }
    }

    /** Saves a report and its photos together: nothing is kept unless every photo is accepted. */
    @Transactional
    public SiteReport post(Long jobOrderId, LocalDate date, String workDone, Integer progress, Integer manpower, String issues, String nextPlan,
                           List<MultipartFile> photos, User by) throws IOException {
        if (by == null) throw new IllegalStateException("Sign in again to post a report.");
        if (!attachments.canOpen(by, OWNER)) throw new IllegalStateException("Your access does not include site reports.");
        var job = jobOrders.findById(jobOrderId).orElseThrow(() -> new IllegalArgumentException("That job order no longer exists."));
        if ("COMPLETED".equals(job.getStatus()) || "CANCELLED".equals(job.getStatus()))
            throw new IllegalArgumentException("This job order is " + job.getStatus().toLowerCase(Locale.ROOT) + ". Site reports are for jobs still being worked on.");
        String work = cut(workDone, 2000);
        if (work == null) throw new IllegalArgumentException("Write what was done on site.");
        List<MultipartFile> pics = photos == null ? List.of() : photos.stream().filter(f -> f != null && !f.isEmpty()).toList();
        if (pics.isEmpty()) throw new IllegalArgumentException("Add at least one photo from the site.");
        if (pics.size() > MAX_PHOTOS) throw new IllegalArgumentException("Up to " + MAX_PHOTOS + " photos per report. Post the rest in another report.");
        for (MultipartFile f : pics) {
            String ct = f.getContentType();
            String name = f.getOriginalFilename() == null ? "" : f.getOriginalFilename().toLowerCase(Locale.ROOT);
            boolean picture = (ct != null && ct.startsWith("image/")) || name.matches(".*\\.(jpe?g|png|webp|gif|heic)$");
            if (!picture) throw new IllegalArgumentException("\"" + f.getOriginalFilename() + "\" is not a photo. Site reports take pictures only (JPG, PNG, WEBP, HEIC).");
        }
        LocalDate today = LocalDate.now();
        if (date == null) date = today;
        if (date.isAfter(today)) throw new IllegalArgumentException("The report date can't be in the future.");
        if (date.isBefore(today.minusDays(30))) throw new IllegalArgumentException("The report date is more than 30 days ago.");
        if (progress != null && (progress < 0 || progress > 100)) throw new IllegalArgumentException("Progress is a percentage from 0 to 100.");
        if (manpower != null && (manpower < 0 || manpower > 2000)) throw new IllegalArgumentException("Check the number of workers on site.");

        SiteReport r = new SiteReport();
        r.jobOrderId = jobOrderId; r.reportDate = date; r.workDone = work; r.progressPct = progress; r.manpower = manpower;
        r.issues = cut(issues, 1000); r.nextPlan = cut(nextPlan, 1000);
        r.createdBy = by.getName(); r.createdById = by.getId(); r.createdAt = LocalDateTime.now();
        reports.save(r);
        attachments.add(OWNER, r.id, pics, "Site photo", null, by);
        return r;
    }

    /** The reporter or an administrator can delete a report, with its photos. */
    @Transactional
    public SiteReport delete(Long id, User by) {
        SiteReport r = reports.findById(id).orElseThrow(() -> new IllegalStateException("That report no longer exists."));
        if (by == null || (!by.getId().equals(r.createdById) && !AccessService.isAdminRole(by.getRole())))
            throw new IllegalStateException("Only " + r.createdBy + " or an administrator can delete this report.");
        attachments.removeAll(OWNER, r.id);
        reports.delete(r);
        return r;
    }

    /** The latest reports of one job order. */
    @Transactional(readOnly = true)
    public List<Entry> forJob(Long jobOrderId, int limit) {
        return withPhotos(reports.findByJobOrderIdOrderByReportDateDescIdDesc(jobOrderId, PageRequest.of(0, limit)));
    }

    public long countForJob(Long jobOrderId) { return reports.countByJobOrderId(jobOrderId); }

    @Transactional(readOnly = true)
    public List<Entry> feed(Long job, LocalDate from, LocalDate to, boolean issuesOnly, int limit) {
        return withPhotos(reports.feed(job, from, to, issuesOnly, PageRequest.of(0, limit)));
    }

    /** The last report date of each job order that has one. */
    public Map<Long, LocalDate> lastDates() {
        Map<Long, LocalDate> m = new HashMap<>();
        for (Object[] r : reports.lastDates()) m.put(((Number) r[0]).longValue(), (LocalDate) r[1]);
        return m;
    }

    private List<Entry> withPhotos(List<SiteReport> list) {
        Map<Long, List<Attachment>> photos = attachments.listMany(OWNER.name(), list.stream().map(r -> r.id).toList());
        List<Entry> out = new ArrayList<>();
        for (SiteReport r : list) out.add(new Entry(r, photos.getOrDefault(r.id, List.of())));
        return out;
    }

    private static String cut(String s, int n) { return s == null || s.isBlank() ? null : (s.trim().length() <= n ? s.trim() : s.trim().substring(0, n)); }
}
