package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.AppraisalRater;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface AppraisalRaterRepository extends JpaRepository<AppraisalRater, Long> {
    List<AppraisalRater> findByAppraisalIdOrderById(Long appraisalId);
    List<AppraisalRater> findByUserIdOrderByIdDesc(Long userId);
}
