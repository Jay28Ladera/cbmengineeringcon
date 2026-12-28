package com.asmsi.admin_system.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Stops start-up with a clear message when the database settings are missing
 * (no secrets.properties on this PC and no environment variables), instead of a long driver error.
 */
public class SecretsCheck implements EnvironmentPostProcessor {
    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication app) {
        String url;
        try { url = env.getProperty("spring.datasource.url"); } catch (IllegalArgumentException e) { url = null; }
        if (url == null || url.isBlank() || url.contains("${")) {
            throw new IllegalStateException("""

                    ==========================================================================
                    The database settings are missing (DB_URL, DB_USERNAME, DB_PASSWORD).
                    On your PC: copy secrets.example.properties to secrets.properties in the
                    project folder (next to pom.xml), fill in the values, and run again from
                    that folder. Working folder now: %s
                    On Render: add them in the service's Environment tab.
                    ==========================================================================
                    """.formatted(System.getProperty("user.dir")));
        }
        if (!"true".equalsIgnoreCase(env.getProperty("sync.enabled", "false").trim())) return;
        for (String k : new String[]{"CLOUD_DB_URL", "CLOUD_DB_USERNAME", "CLOUD_DB_PASSWORD"})
            if (env.getProperty(k, "").isBlank()) throw new IllegalStateException("SYNC_ENABLED is true, but " + k
                    + " is missing. Add the website's database settings to secrets.properties (see secrets.example.properties).");
        if (database(url).equals(database(env.getProperty("CLOUD_DB_URL"))))
            throw new IllegalStateException("DB_URL and CLOUD_DB_URL are the same database. On the office server DB_URL is the PostgreSQL on"
                    + " this PC. On the website, remove SYNC_ENABLED.");
    }

    /** host/name of a database address, without options; Neon's pooled and direct addresses are the same database. */
    static String database(String url) { return url.trim().toLowerCase().replaceFirst("[?].*$", "").replaceFirst("-pooler[.]", ".").replace(":5432/", "/"); }
}
