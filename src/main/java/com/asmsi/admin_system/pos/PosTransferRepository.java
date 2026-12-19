package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosTransferRepository extends JpaRepository<PosTransfer, Long> { List<PosTransfer> findTop100ByOrderByIdDesc(); }
