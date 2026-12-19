package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosProductRepository extends JpaRepository<PosProduct, Long> {
    Optional<PosProduct> findByBarcode(String barcode);
}
