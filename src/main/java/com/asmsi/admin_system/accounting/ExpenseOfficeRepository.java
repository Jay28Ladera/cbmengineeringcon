package com.asmsi.admin_system.accounting;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface ExpenseOfficeRepository extends JpaRepository<ExpenseOffice, Long> {
    List<ExpenseOffice> findAllByOrderBySortOrderAscIdAsc();
    List<ExpenseOffice> findByActiveTrueOrderBySortOrderAscIdAsc();
    default Map<Long, ExpenseOffice> byId() { Map<Long, ExpenseOffice> m = new HashMap<>(); findAll().forEach(o -> m.put(o.id, o)); return m; }
}
