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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

@Configuration
@ConditionalOnProperty(name = "nyravio.spa.enabled", havingValue = "true", matchIfMissing = false)
public class SpaWebConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(SpaWebConfig.class);
    private static final String FRONTEND_DIR = "file:/app/frontend/static/";

    public SpaWebConfig() {
        log.info("SPA mode enabled — serving frontend from {}", FRONTEND_DIR);
    }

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
                // CSRF protection is not applicable — this filter chain only matches
                // GET requests for static frontend assets (see securityMatcher at
                // line 51 which rejects non-GET methods). All state-changing requests
                // are routed to the main SecurityConfig chain and its CsrfValidationFilter.
                .csrf(csrf -> csrf.disable()) // lgtm[java/spring-disabled-csrf-protection]
                .headers(headers -> headers
                        .frameOptions(fo -> fo.deny())
                        .contentTypeOptions(Customizer.withDefaults())
                        .httpStrictTransportSecurity(hsts -> hsts
                                .includeSubDomains(true)
                                .maxAgeInSeconds(31_536_000))
                        .referrerPolicy(rp -> rp.policy(
                                ReferrerPolicyHeaderWriter.ReferrerPolicy
                                        .STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; "
                                + "script-src 'self' 'wasm-unsafe-eval'; "
                                + "style-src 'self' 'unsafe-inline'; "
                                + "img-src 'self' blob: data: https:; "
                                + "font-src 'self'; "
                                + "connect-src 'self'; "
                                + "worker-src 'self'; "
                                + "object-src 'none'; "
                                + "frame-ancestors 'none'; "
                                + "base-uri 'self'; "
                                + "form-action 'self'")))
                .build();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/_app/**")
                .addResourceLocations(FRONTEND_DIR + "_app/")
                .setCacheControl(CacheControl.maxAge(365, TimeUnit.DAYS));

        registry.addResourceHandler("/**")
                .addResourceLocations(FRONTEND_DIR)
                .resourceChain(true)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String resourcePath,
                                                   Resource location) throws IOException {
                        Resource resource = super.getResource(resourcePath, location);
                        if (resource != null && resource.isReadable()) {
                            return resource;
                        }
                        // SPA fallback: return index.html for client-side routes
                        // (paths without a file extension).
                        if (resourcePath != null && !hasFileExtension(resourcePath)) {
                            Resource fallback = location.createRelative("index.html");
                            if (fallback.isReadable()) {
                                return fallback;
                            }
                        }
                        return resource;
                    }

                    private boolean hasFileExtension(String path) {
                        int lastSlash = path.lastIndexOf('/');
                        int lastDot = path.lastIndexOf('.');
                        return lastDot > lastSlash && lastDot < path.length() - 1;
                    }
                });
    }
}
