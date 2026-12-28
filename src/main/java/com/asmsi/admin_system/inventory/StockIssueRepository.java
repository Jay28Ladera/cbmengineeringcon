package com.asmsi.admin_system.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface StockIssueRepository extends JpaRepository<StockIssue, Long> {
    @org.springframework.data.jpa.repository.Query("select i.jobOrderId, sum(i.markupAmount) from StockIssue i where i.jobOrderId is not null and i.voided = false and i.markupAmount is not null group by i.jobOrderId")
    java.util.List<Object[]> markupByJob();
    java.util.List<StockIssue> findByIssuedOnBetweenAndVoidedFalseOrderByIssuedOnAscIdAsc(java.time.LocalDate from, java.time.LocalDate to);
    List<StockIssue> findAllByOrderByIdDesc();
    List<StockIssue> findByJobOrderIdOrderByIdDesc(Long jobOrderId);
}
