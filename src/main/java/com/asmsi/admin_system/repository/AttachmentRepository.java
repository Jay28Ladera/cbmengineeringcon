package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.Attachment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface AttachmentRepository extends JpaRepository<Attachment, Long> {
    List<Attachment> findByOwnerTypeAndOwnerIdOrderByIdDesc(String ownerType, Long ownerId);
    List<Attachment> findByOwnerTypeAndOwnerIdInOrderByIdAsc(String ownerType, Collection<Long> ownerIds);

    @Query("select a.ownerId, count(a) from Attachment a where a.ownerType = :type and a.ownerId in :ids group by a.ownerId")
    List<Object[]> countByOwner(@Param("type") String type, @Param("ids") Collection<Long> ids);
}
