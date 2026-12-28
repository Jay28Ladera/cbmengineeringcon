package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.LoginDevice;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDateTime;
import java.util.List;

public interface LoginDeviceRepository extends JpaRepository<LoginDevice, Long> {
    List<LoginDevice> findByUserId(Long userId);
    void deleteByUserId(Long userId);
    void deleteByExpiresAtBefore(LocalDateTime when);
}
