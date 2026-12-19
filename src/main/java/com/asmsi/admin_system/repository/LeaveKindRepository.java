package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.LeaveKind;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface LeaveKindRepository extends JpaRepository<LeaveKind, String> {
    List<LeaveKind> findAllByOrderBySortOrderAscLabelAsc();
}
