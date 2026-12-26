package com.asmsi.admin_system.website;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ServiceOfferingRepository extends JpaRepository<ServiceOffering, Long> {
    List<ServiceOffering> findAllByOrderBySortOrderAscIdAsc();
    Optional<ServiceOffering> findByNameIgnoreCase(String name);
}
