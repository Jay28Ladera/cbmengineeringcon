package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.SiteReport;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface SiteReportRepository extends JpaRepository<SiteReport, Long> {
    List<SiteReport> findByJobOrderIdOrderByReportDateDescIdDesc(Long jobOrderId, Pageable page);
    /** Progress of the job on its reports that give it, latest first. */
    @Query("select r.progressPct from SiteReport r where r.jobOrderId = :job and r.progressPct is not null order by r.reportDate desc, r.id desc")
    List<Integer> latestProgress(@Param("job") Long job, Pageable page);
    long countByJobOrderId(Long jobOrderId);

    @Query("select r from SiteReport r where (:job is null or r.jobOrderId = :job) and r.reportDate >= :from and r.reportDate <= :to"
            + " and (:issues = false or (r.issues is not null and r.issues <> '')) order by r.reportDate desc, r.id desc")
    List<SiteReport> feed(@Param("job") Long job, @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("issues") boolean issues, Pageable page);

    /** The last report date of each job order that has any. */
    @Query("select r.jobOrderId, max(r.reportDate) from SiteReport r group by r.jobOrderId")
    List<Object[]> lastDates();
}
