package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosSupplierRepository extends JpaRepository<PosSupplier, Long> { List<PosSupplier> findAllByOrderByNameAsc(); }
