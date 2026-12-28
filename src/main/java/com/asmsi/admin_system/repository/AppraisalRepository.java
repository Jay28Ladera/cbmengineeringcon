package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.Appraisal;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface AppraisalRepository extends JpaRepository<Appraisal, Long> {
    List<Appraisal> findAllByOrderByAppraisedOnDescIdDesc();
    List<Appraisal> findByStatusOrderByAppraisedOnDescIdDesc(String status);
}
