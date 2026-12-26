package com.asmsi.admin_system.chat;

import org.springframework.boot.task.ThreadPoolTaskExecutorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Spring Boot makes its own background worker only when the app has no other one; the chat's message
 * channels are such workers, so it would stop making it. Without it Hibernate is no longer built in the
 * background at start-up and Render waits longer, so it is declared here as Boot would.
 */
@Configuration
public class AppTaskExecutorConfig {

    @Bean(name = {"applicationTaskExecutor", "taskExecutor"})
    public ThreadPoolTaskExecutor applicationTaskExecutor(ThreadPoolTaskExecutorBuilder builder) {
        return builder.build();
    }
}
