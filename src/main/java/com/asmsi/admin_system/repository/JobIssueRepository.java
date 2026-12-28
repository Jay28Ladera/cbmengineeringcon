package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.JobIssue;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Collection;
import java.util.List;

public interface JobIssueRepository extends JpaRepository<JobIssue, Long> {
    List<JobIssue> findByJobOrderIdOrderByIdDesc(Long jobOrderId);
    List<JobIssue> findAllByOrderByIdDesc();
    List<JobIssue> findByReportedByIdOrderByIdDesc(Long userId);
    List<JobIssue> findByCategoryOrderByIdDesc(String category);
    List<JobIssue> findByCategoryAndStatusOrderByIdDesc(String category, String status);

    /** Rows of [job order id, open problems]. */
    @Query("select i.jobOrderId, count(i) from JobIssue i where i.status = 'OPEN' and i.jobOrderId in :ids group by i.jobOrderId")
    List<Object[]> openByJob(@Param("ids") Collection<Long> ids);
}
