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
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Configuration
@ConditionalOnProperty(name = "nyravio.spa.enabled", havingValue = "true", matchIfMissing = false)
public class SpaWebConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(SpaWebConfig.class);
    private static final String FRONTEND_DIR = "file:/app/frontend/static/";
    // Matches inline scripts with or without attributes (e.g. <script>, <script type="module">).
    // Excludes scripts with a src attribute — those are external and not hashed.
    private static final Pattern INLINE_SCRIPT = Pattern.compile(
            "<script(?:\\s+(?!src[=\\s])[^>]*)?>(.+?)</script>", Pattern.DOTALL);

    private final String cspDirectives;

    public SpaWebConfig() {
        log.info("SPA mode enabled — serving frontend from {}", FRONTEND_DIR);
        this.cspDirectives = buildCsp();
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
                // Stateless — no HTTP session needed for static file serving.
                // Spring's default CSRF is active but inert: this chain's
                // GET-only security matcher means CSRF validation (which
                // only applies to state-changing methods) is never triggered.
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers
                        .frameOptions(fo -> fo.deny())
                        .contentTypeOptions(Customizer.withDefaults())
                        .httpStrictTransportSecurity(hsts -> hsts
                                .includeSubDomains(true)
                                .maxAgeInSeconds(31_536_000))
                        .referrerPolicy(rp -> rp.policy(
                                ReferrerPolicyHeaderWriter.ReferrerPolicy
                                        .STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .contentSecurityPolicy(csp -> csp.policyDirectives(cspDirectives)))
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

    /**
     * Builds the CSP directive string. The script-src includes SHA-256 hashes
     * of all inline scripts found in the SvelteKit build's index.html. This
     * avoids 'unsafe-inline' while allowing the SvelteKit bootstrap script
     * to execute. Hashes are computed at startup so they automatically match
     * the deployed frontend build.
     */
    private String buildCsp() {
        List<String> scriptHashes = computeInlineScriptHashes();
        StringBuilder scriptSrc = new StringBuilder("'self' 'wasm-unsafe-eval'");
        for (String hash : scriptHashes) {
            scriptSrc.append(" 'sha256-").append(hash).append("'");
        }

        return "default-src 'self'; "
                + "script-src " + scriptSrc + "; "
                + "style-src 'self' 'unsafe-inline'; "
                + "img-src 'self' blob: data: https:; "
                + "font-src 'self'; "
                + "connect-src 'self'; "
                + "worker-src 'self'; "
                + "frame-src 'self' blob:; "
                + "object-src 'none'; "
                + "frame-ancestors 'none'; "
                + "base-uri 'self'; "
                + "form-action 'self'";
    }

    /**
     * Reads the SvelteKit-generated index.html, extracts inline {@code <script>}
     * blocks, and computes their SHA-256 hashes for inclusion in the CSP header.
     * Returns an empty list if the file is not found (e.g., during tests) or if
     * hash computation fails.
     */
    private static List<String> computeInlineScriptHashes() {
        Path indexHtml = Path.of("/app/frontend/static/index.html");
        if (!Files.isReadable(indexHtml)) {
            log.info("SPA index.html not found at {} — CSP will not include inline script hashes", indexHtml);
            return List.of();
        }
        try {
            String html = Files.readString(indexHtml, StandardCharsets.UTF_8);
            return computeScriptHashes(html);
        } catch (IOException e) {
            log.warn("Failed to compute inline script hashes for CSP: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * Extracts inline script content from an HTML string and computes
     * SHA-256 hashes. Scripts with {@code src} attributes are excluded
     * (external scripts are not hashed). Package-visible for testing.
     */
    static List<String> computeScriptHashes(String html) {
        try {
            Matcher matcher = INLINE_SCRIPT.matcher(html);
            List<String> hashes = new ArrayList<>();
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            while (matcher.find()) {
                String scriptContent = matcher.group(1);
                byte[] hash = digest.digest(scriptContent.getBytes(StandardCharsets.UTF_8));
                hashes.add(Base64.getEncoder().encodeToString(hash));
                digest.reset();
            }
            if (!hashes.isEmpty()) {
                log.info("Computed {} inline script hash(es) for CSP", hashes.size());
            }
            return hashes;
        } catch (NoSuchAlgorithmException e) {
            log.warn("SHA-256 not available: {}", e.getMessage());
            return List.of();
        }
    }
}
