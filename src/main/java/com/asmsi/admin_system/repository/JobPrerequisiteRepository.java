package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.JobPrerequisite;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface JobPrerequisiteRepository extends JpaRepository<JobPrerequisite, Long> {
    List<JobPrerequisite> findByJobOrderIdOrderByIdAsc(Long jobOrderId);
}
