package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.AppraisalMember;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface AppraisalMemberRepository extends JpaRepository<AppraisalMember, Long> {
    List<AppraisalMember> findByAppraisalIdOrderById(Long appraisalId);
}
