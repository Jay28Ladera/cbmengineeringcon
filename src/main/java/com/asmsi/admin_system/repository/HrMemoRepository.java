package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.HrMemo;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;

public interface HrMemoRepository extends JpaRepository<HrMemo, Long> {
    List<HrMemo> findAllByOrderByIdDesc();
}
