package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.Attachment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AttachmentRepository extends JpaRepository<Attachment, Long> {
    List<Attachment> findByOwnerTypeAndOwnerIdOrderByIdDesc(String ownerType, Long ownerId);
}
