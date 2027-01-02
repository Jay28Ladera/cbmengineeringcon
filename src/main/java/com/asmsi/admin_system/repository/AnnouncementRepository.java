package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.Announcement;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AnnouncementRepository extends JpaRepository<Announcement, Long> {

    List<Announcement> findAllByOrderByCreatedAtDescIdDesc();

    List<Announcement> findByActiveTrueOrderByCreatedAtAscIdAsc();
}
