package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.JobOrder;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface JobOrderRepository extends JpaRepository<JobOrder, Long> {
    String JO_MATCH = " where (:st is null or j.status = :st) and (:q is null or lower(concat(coalesce(j.jobOrderNumber,''),' ',coalesce(q.quotationNumber,''),' ',"
            + "coalesce(i.fullName,''),' ',coalesce(i.company,''),' ',coalesce(i.projectName,''),' ',coalesce(i.projectLocation,''))) like :q)";

    /** One page of job order ids for the list; q is a lower-case "%text%" or null. */
    @Query(value = "select j.id from JobOrder j left join j.quotation q left join q.inquiry i" + JO_MATCH,
           countQuery = "select count(j) from JobOrder j left join j.quotation q left join q.inquiry i" + JO_MATCH)
    org.springframework.data.domain.Page<Long> pageIds(@org.springframework.data.repository.query.Param("q") String q, @org.springframework.data.repository.query.Param("st") String status,
                                                       org.springframework.data.domain.Pageable page);

    @EntityGraph(attributePaths = {"quotation", "quotation.inquiry", "quotation.lineItems"})
    List<JobOrder> findByIdIn(java.util.Collection<Long> ids);

    /** Loads quotation, client and line items in the same query (the list shows totals). */
    @EntityGraph(attributePaths = {"quotation", "quotation.inquiry", "quotation.lineItems"})
    List<JobOrder> findAllByOrderByCreatedAtDesc();

    @EntityGraph(attributePaths = {"quotation", "quotation.inquiry", "quotation.lineItems"})
    Optional<JobOrder> findWithDetailsById(Long id);

    Optional<JobOrder> findByQuotationId(Long quotationId);

    /** The highest number with this prefix ("JO26-%"); null when there is none yet. */
    @Query("select max(j.jobOrderNumber) from JobOrder j where j.jobOrderNumber like :p")
    String lastNumber(@org.springframework.data.repository.query.Param("p") String like);

    /** Rows of [status, count]. */
    @Query("select j.status, count(j) from JobOrder j group by j.status")
    List<Object[]> countByStatusGrouped();
}
