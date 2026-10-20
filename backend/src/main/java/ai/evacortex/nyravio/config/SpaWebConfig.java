/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;

@Configuration
@ConditionalOnProperty(name = "nyravio.frontend.serve-static", havingValue = "true", matchIfMissing = false)
public class SpaWebConfig implements WebMvcConfigurer {

    private static final String FRONTEND_DIR = "file:/app/frontend/static/";

    @Bean
    @Order(0)
    SecurityFilterChain spaSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .securityMatcher(request ->
                        "GET".equals(request.getMethod())
                                && !request.getServletPath().startsWith("/api/")
                                && !request.getServletPath().startsWith("/health/")
                                && !request.getServletPath().startsWith("/actuator/"))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .csrf(csrf -> csrf.disable())
                .headers(headers -> headers.frameOptions(fo -> fo.deny()))
                .build();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**")
                .addResourceLocations(FRONTEND_DIR)
                .resourceChain(true)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String resourcePath, Resource location)
                            throws IOException {
                        Resource resolved = super.getResource(resourcePath, location);
                        if (resolved != null) {
                            return resolved;
                        }
                        Resource fallback = super.getResource("index.html", location);
                        return fallback;
                    }
                });
    }
}
