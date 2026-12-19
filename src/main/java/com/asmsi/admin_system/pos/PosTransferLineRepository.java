package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosTransferLineRepository extends JpaRepository<PosTransferLine, Long> { List<PosTransferLine> findByTransferIdInOrderByIdAsc(Collection<Long> ids); }
