package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.UserSignature;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserSignatureRepository extends JpaRepository<UserSignature, Long> {
    /** Who has a signature, without loading the pictures. */
    @org.springframework.data.jpa.repository.Query("select s.userId from UserSignature s")
    java.util.Set<Long> findIds();
}
