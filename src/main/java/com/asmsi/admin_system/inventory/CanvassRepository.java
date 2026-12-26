package com.asmsi.admin_system.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface CanvassRepository extends JpaRepository<Canvass, Long> {
    List<Canvass> findAllByOrderByIdDesc();
    List<Canvass> findByJobOrderIdOrderByIdDesc(Long jobOrderId);
    List<Canvass> findByStatusInOrderByIdAsc(java.util.Collection<String> statuses);

    /** Canvasses that may be waiting for a signature: for approval, or noted and not yet processed. */
    @Query("select c from Canvass c where c.status = 'FOR_APPROVAL' or (c.status in ('APPROVED', 'ORDERED') and exists "
            + "(select 1 from CanvassSignoff s where s.canvassId = c.id and s.notedAt is not null and s.processedAt is null)) order by c.id")
    List<Canvass> findAwaitingSignature();
}
