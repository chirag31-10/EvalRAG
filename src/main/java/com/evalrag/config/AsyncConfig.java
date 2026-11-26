package com.evalrag.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.core.task.SimpleAsyncTaskExecutor;

@Configuration
@EnableAsync
public class AsyncConfig {

    @Bean
    public SimpleAsyncTaskExecutor taskExecutor() {
        var executor = new SimpleAsyncTaskExecutor("ingestion-");
        executor.setVirtualThreads(true);
        executor.setTaskTerminationTimeout(15_000);
        return executor;
    }
}
