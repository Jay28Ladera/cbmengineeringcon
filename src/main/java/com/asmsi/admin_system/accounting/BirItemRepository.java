package com.asmsi.admin_system.accounting;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface BirItemRepository extends JpaRepository<BirItem, Long> {
    List<BirItem> findByYearAndQuarterOrderByDueDateAscIdAsc(int year, int quarter);
}
