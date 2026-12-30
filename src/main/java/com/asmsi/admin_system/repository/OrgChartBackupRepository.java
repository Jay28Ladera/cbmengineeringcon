package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.OrgChartBackup;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface OrgChartBackupRepository extends JpaRepository<OrgChartBackup, Long> {
    List<OrgChartBackup> findAllByOrderBySavedAtDescIdDesc();
}
