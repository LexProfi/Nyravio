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
import ai.evacortex.nyravio.identity.TokenService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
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

    public SecurityConfig(TokenService tokenService,
                          AuthenticationStateValidator authValidator,
                          ApiKeyService apiKeyService,
                          SecurityHeaderProperties headerProperties,
                          CsrfTokenService csrfTokenService) {
        this.tokenService = tokenService;
        this.authValidator = authValidator;
        this.apiKeyService = apiKeyService;
        this.headerProperties = headerProperties;
        this.csrfTokenService = csrfTokenService;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                // Spring's built-in CSRF is disabled because this filter chain is fully
                // stateless (no HTTP session). CSRF protection is provided by
                // CsrfValidationFilter (registered below) which validates either an
                // HMAC-based X-CSRF-Token header or the X-Requested-With custom header
                // on every state-changing authenticated request. Cookie-only endpoints
                // (refresh) are additionally protected by Origin validation and
                // SameSite=Lax cookies that block cross-site POST.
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
                                headerProperties.contentSecurityPolicy())))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) ->
                                response.sendError(HttpServletResponse.SC_UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/refresh", "/api/auth/mfa/verify").permitAll()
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
                        new CsrfValidationFilter(csrfTokenService),
                        ApiKeyAuthenticationFilter.class);
        return http.build();
    }
}
