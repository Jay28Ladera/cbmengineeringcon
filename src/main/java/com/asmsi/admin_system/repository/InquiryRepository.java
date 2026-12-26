package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.Inquiry;
import org.springframework.data.jpa.repository.JpaRepository;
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
}
