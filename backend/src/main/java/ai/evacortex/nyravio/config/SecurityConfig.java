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

import ai.evacortex.nyravio.identity.ApiKeyAuthenticationFilter;
import ai.evacortex.nyravio.identity.ApiKeyService;
import ai.evacortex.nyravio.identity.AuthenticationStateValidator;
import ai.evacortex.nyravio.identity.CsrfTokenService;
import ai.evacortex.nyravio.identity.CsrfValidationFilter;
import ai.evacortex.nyravio.identity.JwtAuthenticationFilter;
import ai.evacortex.nyravio.identity.OriginValidationService;
import ai.evacortex.nyravio.identity.TokenService;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final TokenService tokenService;
    private final AuthenticationStateValidator authValidator;
    private final ApiKeyService apiKeyService;
    private final SecurityHeaderProperties headerProperties;
    private final CsrfTokenService csrfTokenService;
    private final OriginValidationService originValidationService;

    public SecurityConfig(TokenService tokenService,
                          AuthenticationStateValidator authValidator,
                          ApiKeyService apiKeyService,
                          SecurityHeaderProperties headerProperties,
                          CsrfTokenService csrfTokenService,
                          OriginValidationService originValidationService) {
        this.tokenService = tokenService;
        this.authValidator = authValidator;
        this.apiKeyService = apiKeyService;
        this.headerProperties = headerProperties;
        this.csrfTokenService = csrfTokenService;
        this.originValidationService = originValidationService;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        var contexts = new RequestAttributeSecurityContextRepository();
        http
                .securityContext(config -> config.securityContextRepository(contexts))
                // Spring's built-in CSRF is disabled because this filter chain is
                // fully stateless (no HTTP session). All CSRF enforcement is handled
                // by CsrfValidationFilter (registered below), which provides:
                // 1. Origin/Referer validation on every state-changing request,
                // 2. HMAC X-CSRF-Token or X-Requested-With for authenticated requests,
                // 3. X-Requested-With for cookie-only requests (refresh, logout).
                .csrf(csrf -> csrf.disable())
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
                                headerProperties.contentSecurityPolicy())))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) ->
                                response.sendError(HttpServletResponse.SC_UNAUTHORIZED)))
                // Tomcat includes its error page under the original URI after a
                // committed SSE write fails. There is no second response to render.
                .addFilterBefore((request, response, chain) -> {
                    var dispatch = request.getDispatcherType();
                    if ((dispatch == DispatcherType.ERROR || dispatch == DispatcherType.INCLUDE)
                            && response.isCommitted()
                            && request instanceof HttpServletRequest httpRequest
                            && isStreamErrorInclude(httpRequest, response.getContentType())) {
                        return;
                    }
                    chain.doFilter(request, response);
                }, AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/refresh", "/api/auth/mfa/verify", "/api/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/password-reset/request", "/api/auth/password-reset/confirm").permitAll()
                        .requestMatchers("/api/auth/sso/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/mcp-oauth/callback").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/setup").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/setup/status").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/shared/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/health/**", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/prometheus").authenticated()
                        .requestMatchers(HttpMethod.GET, "/favicon.ico").permitAll()
                        .anyRequest().authenticated())
                .addFilterBefore(
                        new JwtAuthenticationFilter(tokenService, authValidator),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(
                        new ApiKeyAuthenticationFilter(apiKeyService),
                        JwtAuthenticationFilter.class)
                .addFilterAfter(
                        new CsrfValidationFilter(csrfTokenService, originValidationService),
                        ApiKeyAuthenticationFilter.class)
                // JWT and API-key filters run once. Retain the validated principal for
                // redispatches of this request only, without creating an HTTP session.
                .addFilterBefore((request, response, chain) -> {
                    if (request.getDispatcherType() == DispatcherType.REQUEST
                            && SecurityContextHolder.getContext().getAuthentication() != null) {
                        contexts.saveContext(SecurityContextHolder.getContext(),
                                (HttpServletRequest) request, (HttpServletResponse) response);
                    }
                    chain.doFilter(request, response);
                }, CsrfValidationFilter.class);
        return http.build();
    }

    private static boolean isStreamErrorInclude(HttpServletRequest request, String contentType) {
        if (contentType == null || !"text/event-stream".equalsIgnoreCase(contentType.split(";", 2)[0])
                || !(request.getContextPath() + "/error").equals(request.getAttribute(RequestDispatcher.INCLUDE_REQUEST_URI))
                || !request.getRequestURI().equals(request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI))) {
            return false;
        }
        return switch (request.getServletPath()) {
            case "/api/events/stream", "/api/chat/completions", "/api/v1/chat/completions",
                 "/chat/completions", "/v1/chat/completions" -> true;
            default -> false;
        };
    }
}
