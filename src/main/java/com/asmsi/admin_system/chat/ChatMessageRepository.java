package com.asmsi.admin_system.chat;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    /** My latest one-to-one messages, newest first (for the list of people). */
    @Query("select m from ChatMessage m where m.groupId is null and (m.senderId = :me or m.toUserId = :me) order by m.id desc")
    List<ChatMessage> latestOf(@Param("me") Long me, Pageable page);

    /** Unread one-to-one messages, by sender. */
    @Query("select m.senderId, count(m) from ChatMessage m where m.toUserId = :me and m.seenAt is null group by m.senderId")
    List<Object[]> unreadBySender(@Param("me") Long me);

    long countByToUserIdAndSeenAtIsNull(Long me);

    /** A conversation, newest first, before a message id. */
    @Query("""
           select m from ChatMessage m where m.groupId is null and m.id < :before
             and ((m.senderId = :a and m.toUserId = :b) or (m.senderId = :b and m.toUserId = :a))
           order by m.id desc""")
    List<ChatMessage> conversation(@Param("a") Long a, @Param("b") Long b, @Param("before") Long before, Pageable page);

    @Modifying
    @Query("update ChatMessage m set m.seenAt = :at where m.toUserId = :me and m.senderId = :other and m.seenAt is null")
    int markRead(@Param("me") Long me, @Param("other") Long other, @Param("at") LocalDateTime at);

    @Query("select m from ChatMessage m where m.groupId = :g and m.id < :before order by m.id desc")
    List<ChatMessage> inGroup(@Param("g") Long groupId, @Param("before") Long before, Pageable page);

    /** The latest message of each of these groups. */
    @Query("select m from ChatMessage m where m.id in (select max(x.id) from ChatMessage x where x.groupId in :groups group by x.groupId)")
    List<ChatMessage> latestInGroups(@Param("groups") Collection<Long> groups);

    /** Unread group messages, by group (messages from others after the last one I read). */
    @Query("""
           select c.groupId, count(m) from ChatMember c, ChatMessage m
           where c.userId = :me and m.groupId = c.groupId and m.id > c.lastReadId and m.senderId <> :me
           group by c.groupId""")
    List<Object[]> unreadByGroup(@Param("me") Long me);

    @Query("select max(m.id) from ChatMessage m where m.groupId = :g")
    Long maxIdIn(@Param("g") Long groupId);
}
