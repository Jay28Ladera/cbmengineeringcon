package com.asmsi.admin_system.pos;

import java.time.LocalDate;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosExpenseRepository extends JpaRepository<PosExpense, Long> { List<PosExpense> findBySpentOnBetweenOrderBySpentOnDescIdDesc(LocalDate from, LocalDate to); }
