package com.asmsi.admin_system.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface MaterialRequestRepository extends JpaRepository<MaterialRequest, Long> {
    List<MaterialRequest> findAllByOrderByIdDesc();
    List<MaterialRequest> findByJobOrderIdOrderByIdDesc(Long jobOrderId);
}
