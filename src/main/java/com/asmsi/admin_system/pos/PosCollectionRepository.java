package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosCollectionRepository extends JpaRepository<PosCollection, Long> { List<PosCollection> findTop200ByCustomerIdOrderByIdDesc(Long customerId); }
