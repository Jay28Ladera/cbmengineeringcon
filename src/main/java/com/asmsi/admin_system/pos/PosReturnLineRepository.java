package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosReturnLineRepository extends JpaRepository<PosReturnLine, Long> { List<PosReturnLine> findByReturnIdIn(Collection<Long> ids); }
