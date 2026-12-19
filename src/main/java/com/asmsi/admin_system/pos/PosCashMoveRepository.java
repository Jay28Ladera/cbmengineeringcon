package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosCashMoveRepository extends JpaRepository<PosCashMove, Long> { List<PosCashMove> findByShiftIdOrderByIdAsc(Long shiftId); }
