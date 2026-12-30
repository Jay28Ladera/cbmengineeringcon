package com.asmsi.admin_system.sync;

import com.asmsi.admin_system.admin.SettingsService;
import com.asmsi.admin_system.payroll.LeaveService;
import com.asmsi.admin_system.payroll.StatutoryService;
import com.asmsi.admin_system.service.AccessService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import javax.sql.DataSource;

/** The sync with the website's database. Only on the office server; without sync.enabled=true none of this exists. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "sync.enabled", havingValue = "true")
public class SyncConfig {

    /** Wrapped, so the rest of the portal can never pick up the website's database by mistake. */
    public static class CloudDatabase implements DisposableBean {
        final HikariDataSource pool;
        CloudDatabase(HikariDataSource pool) { this.pool = pool; }
        @Override public void destroy() { pool.close(); }
    }

    /** Small and lazy: connects only when needed, and gives up quickly when the internet is down. */
    @Bean
    CloudDatabase cloudDatabase(@Value("${cloud.datasource.url}") String url, @Value("${cloud.datasource.username}") String username,
                                @Value("${cloud.datasource.password}") String password) {
        HikariConfig c = new HikariConfig();
        c.setPoolName("cloud-pool");
        c.setDriverClassName("org.postgresql.Driver");
        c.setJdbcUrl(url);
        c.setUsername(username);
        c.setPassword(password);
        c.setMaximumPoolSize(2);
        c.setMinimumIdle(0);
        c.setConnectionTimeout(15_000); // Neon needs a moment to wake up
        c.setValidationTimeout(5_000);
        c.setIdleTimeout(120_000);
        c.setMaxLifetime(600_000);
        c.setInitializationFailTimeout(-1);
        // A dropped internet connection must not hang the sync (or the loading screen) forever.
        c.addDataSourceProperty("socketTimeout", "300");
        c.addDataSourceProperty("tcpKeepAlive", "true");
        return new CloudDatabase(new HikariDataSource(c));
    }

    @Bean
    SyncStatus syncStatus() { return new SyncStatus(); }

    @Bean
    SyncGateFilter syncGateFilter(SyncStatus status, ObjectMapper json) throws java.io.IOException { return new SyncGateFilter(status, json); }

    @Bean
    SyncEngine syncEngine(DataSource local, CloudDatabase cloud, ObjectMapper json, SyncStatus status, SettingsService settings,
                          LeaveService leave, StatutoryService statutory, AccessService access,
                          @Value("${sync.replace-office-server:false}") boolean replace) {
        return new SyncEngine(local, cloud.pool, cloud.pool.getJdbcUrl(), json, status, tables -> {
            // These are kept in memory; read them again when the website's changes arrive.
            if (tables.contains("acc_company") || tables.contains("sys_settings")) settings.evict();
            if (tables.contains("hr_leave_kind")) leave.loadKinds();
            if (tables.contains("hr_statutory_rates")) statutory.load();
            if (tables.contains("department_access") || tables.contains("accounts") || tables.contains("organization_node") || tables.contains("user_access")) access.changed();
        }, replace);
    }
}
