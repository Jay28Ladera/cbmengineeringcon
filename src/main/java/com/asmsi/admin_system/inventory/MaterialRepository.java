package com.asmsi.admin_system.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface MaterialRepository extends JpaRepository<Material, Long> {
    List<Material> findAllByOrderByNameAsc();
    List<Material> findByActiveTrueOrderByNameAsc();
    boolean existsByCode(String code);
    long countByCategoryId(Long categoryId);
    /** id and name only: the material itself is read fresh when its stock is locked. */
    @Query("select m.id, m.name from Material m where m.id in ?1")
    List<Object[]> names(java.util.Collection<Long> ids);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Material m where m.id = ?1")
    Optional<Material> lockById(Long id);
}
