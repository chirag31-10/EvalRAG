package com.evalrag.common.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@Profile("!demo")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class LocalSecurityConfig {

    @Bean
    SecurityFilterChain localSecurity(HttpSecurity http) throws Exception {
        return http.securityMatcher(request -> false).build();
    }
}
