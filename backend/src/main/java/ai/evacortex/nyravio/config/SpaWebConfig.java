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

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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

@Configuration
@ConditionalOnProperty(name = "nyravio.spa.enabled", havingValue = "true", matchIfMissing = false)
public class SpaWebConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(SpaWebConfig.class);
    private static final String DEFAULT_FRONTEND_DIR = "/app/frontend/static";

    // CSP for the sandbox runtime document (/_sandbox/runtime.html).
    //
    // Security layers:
    // 1. CSP sandbox directive: even when navigated to directly (outside an
    //    iframe), the browser treats this document as sandboxed — opaque origin,
    //    no cookie/storage/DOM access to any real origin.
    // 2. The parent's iframe sandbox="allow-scripts" attribute provides a second
    //    enforcement layer (intersection of CSP sandbox + attribute sandbox).
    // 3. connect-src 'none' blocks all network exfiltration (fetch, XHR, WS).
    // 4. frame-ancestors 'self' restricts embedding to the same origin, preventing
    //    third-party sites from framing the runtime endpoint.
    //
    // 'unsafe-inline' is required for user-authored inline scripts/styles.
    // 'unsafe-eval' is required for runtime-compiled frameworks (React JSX via
    // Babel, Vue templates, new Function()-based code playgrounds).
    static final String SANDBOX_CSP =
            "sandbox allow-scripts; "
                    + "default-src 'none'; "
                    + "script-src 'unsafe-inline' 'unsafe-eval' blob: data:; "
                    + "style-src 'unsafe-inline' data:; "
                    + "img-src data: blob:; "
                    + "font-src data: blob:; "
                    + "media-src data: blob:; "
                    + "connect-src 'none'; "
                    + "form-action 'none'; "
                    + "object-src 'none'; "
                    + "frame-src 'none'; "
                    + "frame-ancestors 'self'; "
                    + "base-uri 'none'";

    private final String cspDirectives;
    private final String frontendDir;
    private final Resource shell;

    public SpaWebConfig(
            @Value("${nyravio.spa.frontend-dir:" + DEFAULT_FRONTEND_DIR + "}") String frontendDir) {
        this.frontendDir = frontendDir.endsWith("/") ? frontendDir : frontendDir + "/";
        String resourceLocation = "file:" + this.frontendDir;
        log.info("SPA mode enabled — serving frontend from {}", resourceLocation);
        // Boot HTML and its CSP are one immutable deployment unit. Never serve
        // replacement bytes under the hashes calculated for a previous build.
        byte[] index = readShell(this.frontendDir);
        this.shell = new org.springframework.core.io.ByteArrayResource(index) {
            @Override public String getFilename() { return "index.html"; }
            @Override public long lastModified() { return 0L; }
        };
        this.cspDirectives = buildCsp(new String(index, StandardCharsets.UTF_8));
    }

    // Exact path for the sandbox runtime — no wildcards. Other resources
    // under /_sandbox/ fall through to the SPA chain (which has stricter CSP).
    private static final String SANDBOX_RUNTIME_PATH = "/_sandbox/runtime.html";

    private static String lookupPath(jakarta.servlet.http.HttpServletRequest request) {
        // getServletPath() returns empty with the default "/" mapping in some
        // servlet containers and MockMvc; getRequestURI() is always populated.
        String path = request.getServletPath();
        return (path != null && !path.isEmpty()) ? path : request.getRequestURI();
    }

    @Bean
    @Order(-1)
    SecurityFilterChain sandboxSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .securityMatcher(request ->
                        "GET".equals(request.getMethod())
                                && SANDBOX_RUNTIME_PATH.equals(lookupPath(request)))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers
                        .frameOptions(fo -> fo.sameOrigin())
                        .contentTypeOptions(Customizer.withDefaults())
                        .contentSecurityPolicy(csp -> csp.policyDirectives(SANDBOX_CSP)))
                .build();
    }

    @Bean
    @Order(0)
    SecurityFilterChain spaSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .securityMatcher(request -> {
                        String path = lookupPath(request);
                        return "GET".equals(request.getMethod())
                                && !path.startsWith("/api/")
                                && !path.startsWith("/health/")
                                && !path.startsWith("/actuator/")
                                && !SANDBOX_RUNTIME_PATH.equals(path);
                })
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
        String resourceLocation = "file:" + frontendDir;
        registry.addResourceHandler("/_app/immutable/**")
                .addResourceLocations(resourceLocation + "_app/immutable/")
                .setCacheControl(CacheControl.maxAge(365, TimeUnit.DAYS));

        registry.addResourceHandler("/**")
                .addResourceLocations(resourceLocation)
                .setCacheControl(CacheControl.noStore())
                .resourceChain(true)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String resourcePath,
                                                   Resource location) throws IOException {
                        if ("index.html".equals(resourcePath) || "".equals(resourcePath)) return shell;
                        Resource resource = super.getResource(resourcePath, location);
                        if (resource != null && "index.html".equals(resource.getFilename())) return shell;
                        if (resource != null && resource.isReadable()) {
                            return resource;
                        }
                        // SPA fallback: return index.html for client-side routes
                        // (paths without a file extension).
                        if (resourcePath != null && !hasFileExtension(resourcePath)) {
                            return shell;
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
    private String buildCsp(String html) {
        List<String> scriptHashes = computeScriptHashes(html);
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
                + "frame-src 'self'; "
                + "object-src 'none'; "
                + "frame-ancestors 'none'; "
                + "base-uri 'self'; "
                + "form-action 'self'";
    }

    /**
     * Reads the SvelteKit shell once for both delivery and CSP generation.
     *
     * <p>This class is only active when {@code nyravio.spa.enabled=true}
     * (see {@link ConditionalOnProperty} on the class). In that mode, the
     * production index.html is mandatory — startup fails fast if it is
     * missing or unreadable, rather than silently serving a broken CSP.
     * Backend-only deployments ({@code spa.enabled=false}) never load this
     * class. Tests that do not enable SPA mode are unaffected.</p>
     */
    private static byte[] readShell(String dir) {
        Path indexHtml = Path.of(dir, "index.html");
        if (!Files.isReadable(indexHtml)) {
            throw new IllegalStateException(
                    "SPA mode is enabled but the production index.html was not found at "
                            + indexHtml + ". Ensure the frontend is built and deployed, "
                            + "or set nyravio.spa.enabled=false for backend-only deployment.");
        }
        try {
            return Files.readAllBytes(indexHtml);
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Failed to read index.html for CSP hash computation: " + e.getMessage(), e);
        }
    }

    /**
     * Uses Jsoup to parse the HTML and extract inline {@code <script>} elements
     * (those without a {@code src} attribute). External scripts are excluded.
     * Returns SHA-256 hashes of each inline script's text content.
     * Package-visible for testing.
     */
    static List<String> computeScriptHashes(String html) {
        try {
            Document doc = Jsoup.parse(html);
            Elements scripts = doc.select("script:not([src])");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            List<String> hashes = new ArrayList<>();
            for (Element script : scripts) {
                String content = script.data();
                if (content.isEmpty()) {
                    continue;
                }
                byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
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
