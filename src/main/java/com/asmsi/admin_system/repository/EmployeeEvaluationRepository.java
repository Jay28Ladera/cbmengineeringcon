package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.EmployeeEvaluation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface EmployeeEvaluationRepository extends JpaRepository<EmployeeEvaluation, Long> {
    List<EmployeeEvaluation> findByEmployeeIdOrderByEvaluatedOnDescIdDesc(Long employeeId);
    List<EmployeeEvaluation> findAllByOrderByEvaluatedOnAscIdAsc();
    List<EmployeeEvaluation> findByAppraisalId(Long appraisalId);

    /** The latest evaluation of every employee. */
    default Map<Long, EmployeeEvaluation> latest() {
        Map<Long, EmployeeEvaluation> m = new HashMap<>();
        for (EmployeeEvaluation e : findAllByOrderByEvaluatedOnAscIdAsc()) m.put(e.employeeId, e);
        return m;
    }
}
