package com.asmsi.admin_system;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Starts the whole portal, so it needs a database of its own. Never the one in this PC's settings: that is the real one,
 * and on the office server starting the portal also syncs with the website. Skipped unless a TEST database is given:
 *   mvn test -Dportal.test.db=jdbc:postgresql://localhost:5432/portal_test -Dportal.test.password=...
 */
@EnabledIfSystemProperty(named = "portal.test.db", matches = "jdbc:postgresql:.+")
@SpringBootTest(properties = {
        "spring.datasource.url=${portal.test.db}",
        "spring.datasource.username=${portal.test.username:postgres}",
        "spring.datasource.password=${portal.test.password:}",
        "sync.enabled=false",
        "resend.api.key="
})
class AdminSystemApplicationTests {

    @Autowired
    private DataSource dataSource;

    @Test
    void contextLoads() {
        // This test ensures the Spring context loads successfully
    }

    @Test
    void testDatabaseConnection() {
        try (Connection connection = dataSource.getConnection()) {
            System.out.println("Database connection successful!");
        } catch (SQLException e) {
            System.err.println("Database connection failed: " + e.getMessage());
        }
    }
}