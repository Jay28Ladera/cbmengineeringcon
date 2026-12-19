package com.asmsi.admin_system.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface MaterialRequestItemRepository extends JpaRepository<MaterialRequestItem, Long> {
    List<MaterialRequestItem> findByRequestIdOrderBySortOrderAscIdAsc(Long requestId);
}
