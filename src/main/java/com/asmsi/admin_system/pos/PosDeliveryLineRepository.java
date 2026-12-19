package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosDeliveryLineRepository extends JpaRepository<PosDeliveryLine, Long> { List<PosDeliveryLine> findByDeliveryIdOrderByIdAsc(Long deliveryId); }
