package com.asmsi.admin_system.website;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface JobApplicationRepository extends JpaRepository<JobApplication, Long> {
    long countByStatus(String status);
    @Query("select a from JobApplication a where (:st = '' or a.status = :st) and (lower(a.fullName) like :q or lower(a.position) like :q or a.phone like :q)")
    Page<JobApplication> search(@Param("st") String status, @Param("q") String q, Pageable page);
}
