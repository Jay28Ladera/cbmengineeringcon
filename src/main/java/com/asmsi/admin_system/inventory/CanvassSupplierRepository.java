package com.asmsi.admin_system.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface CanvassSupplierRepository extends JpaRepository<CanvassSupplier, Long> {
    List<CanvassSupplier> findByCanvassIdOrderByIdAsc(Long canvassId);
    @Query("select s.canvassId, count(s) from CanvassSupplier s where s.canvassId in :ids group by s.canvassId")
    List<Object[]> countByCanvass(@org.springframework.data.repository.query.Param("ids") java.util.Collection<Long> ids);
    long countByCanvassId(Long canvassId);
    List<CanvassSupplier> findByCanvassIdInOrderByIdAsc(java.util.Collection<Long> canvassIds);
}
