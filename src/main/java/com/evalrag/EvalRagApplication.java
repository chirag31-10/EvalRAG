package com.evalrag;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

/**
 * EvalRAG — Hybrid RAG Engine with Automated Evaluation Harness.
 *
 * <p>Virtual threads are enabled globally via {@code spring.threads.virtual.enabled=true}
 * in application.yml. No code change is needed here — Spring Boot configures the
 * Tomcat connector and the default task executor to use virtual threads automatically.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class EvalRagApplication {

    public static void main(String[] args) {
        SpringApplication.run(EvalRagApplication.class, args);
    }
}
