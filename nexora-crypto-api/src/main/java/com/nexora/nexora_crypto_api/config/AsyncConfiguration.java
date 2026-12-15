package com.nexora.nexora_crypto_api.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Active @Async : les méthodes annotées s'exécutent dans le pool de threads
 * fourni par Spring Boot (applicationTaskExecutor).
 */
@Configuration
@EnableAsync
public class AsyncConfiguration {
}
