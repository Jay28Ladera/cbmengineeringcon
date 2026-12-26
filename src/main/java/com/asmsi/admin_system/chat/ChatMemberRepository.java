package com.asmsi.admin_system.chat;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ChatMemberRepository extends JpaRepository<ChatMember, Long> {
    List<ChatMember> findByUserId(Long userId);
    List<ChatMember> findByGroupIdOrderByJoinedAtAscIdAsc(Long groupId);
    Optional<ChatMember> findByGroupIdAndUserId(Long groupId, Long userId);
    boolean existsByGroupIdAndUserId(Long groupId, Long userId);
    long countByGroupId(Long groupId);

    @Query("select c.groupId, count(c) from ChatMember c where c.groupId in :groups group by c.groupId")
    List<Object[]> countIn(@Param("groups") Collection<Long> groups);

    @Modifying
    @Query("update ChatMember c set c.lastReadId = :id where c.groupId = :g and c.userId = :u and c.lastReadId < :id")
    int markRead(@Param("g") Long groupId, @Param("u") Long userId, @Param("id") long id);
}
