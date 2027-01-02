package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.AnnouncementAck;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface AnnouncementAckRepository extends JpaRepository<AnnouncementAck, Long> {

    boolean existsByAnnouncementIdAndUserIdAndRevision(Long announcementId, Long userId, int revision);

    List<AnnouncementAck> findByAnnouncementIdAndRevisionOrderByAckedAtAscIdAsc(Long announcementId, int revision);

    /** [announcementId, revision] pairs this person already pressed Okay on. */
    @Query("select a.announcementId, a.revision from AnnouncementAck a where a.userId = :userId and a.announcementId in :ids")
    List<Object[]> ackedPairs(@Param("userId") Long userId, @Param("ids") Collection<Long> ids);

    void deleteByAnnouncementId(Long announcementId);
}
