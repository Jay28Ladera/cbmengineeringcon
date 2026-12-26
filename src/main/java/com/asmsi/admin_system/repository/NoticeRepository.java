package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.Notice;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface NoticeRepository extends JpaRepository<Notice, Long> {
    List<Notice> findTop12ByUserIdOrderByCreatedAtDescIdDesc(Long userId);
    Page<Notice> findByUserId(Long userId, Pageable page);
    long countByUserIdAndReadAtIsNull(Long userId);

    @Modifying
    @Query("update Notice n set n.readAt = :at where n.userId = :user and n.readAt is null")
    int readAll(@Param("user") Long userId, @Param("at") LocalDateTime at);

    @Modifying
    @Query("delete from Notice n where n.createdAt < :before")
    int deleteOlderThan(@Param("before") LocalDateTime before);
}
