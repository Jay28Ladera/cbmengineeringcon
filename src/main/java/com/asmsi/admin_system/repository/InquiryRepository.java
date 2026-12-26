package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.Inquiry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface InquiryRepository extends JpaRepository<Inquiry, Long> {
    List<Inquiry> findAllByOrderByCreatedAtDesc();
    List<Inquiry> findTop5ByOrderByCreatedAtDesc();
    long countByStatus(String status);
    boolean existsByEmailIgnoreCaseAndProjectNameIgnoreCase(String email, String projectName);

    /** Not archived: the Clients list and the dashboard. */
    List<Inquiry> findByArchivedAtIsNullOrderByCreatedAtDesc();
    List<Inquiry> findTop5ByArchivedAtIsNullOrderByCreatedAtDesc();
    long countByStatusAndArchivedAtIsNull(String status);

    /** Archived, latest archived first. */
    List<Inquiry> findByArchivedAtIsNotNullOrderByArchivedAtDesc();
    long countByArchivedAtIsNotNull();

    String MATCH = " and (:q is null or lower(concat(coalesce(i.fullName,''),' ',coalesce(i.company,''),' ',coalesce(i.email,''),' ',coalesce(i.phone,''),' ',"
            + "coalesce(i.projectName,''),' ',coalesce(i.projectLocation,''),' ',coalesce(i.servicesNeeded,''),' ',coalesce(i.status,''))) like :q)";

    /** One page of the Clients list; q is a lower-case "%text%" or null. */
    @Query(value = "select i from Inquiry i where i.archivedAt is null" + MATCH, countQuery = "select count(i) from Inquiry i where i.archivedAt is null" + MATCH)
    Page<Inquiry> pageActive(@Param("q") String q, Pageable page);

    @Query(value = "select i from Inquiry i where i.archivedAt is not null" + MATCH, countQuery = "select count(i) from Inquiry i where i.archivedAt is not null" + MATCH)
    Page<Inquiry> pageArchived(@Param("q") String q, Pageable page);
}
