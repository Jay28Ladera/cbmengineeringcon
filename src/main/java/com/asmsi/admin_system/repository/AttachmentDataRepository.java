package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.AttachmentData;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AttachmentDataRepository extends JpaRepository<AttachmentData, Long> {
    /** Only the preview, so the full picture is not read from the database. */
    @Query("select d.thumb from AttachmentData d where d.attachmentId = :id")
    byte[] thumbOf(@Param("id") Long id);
}
