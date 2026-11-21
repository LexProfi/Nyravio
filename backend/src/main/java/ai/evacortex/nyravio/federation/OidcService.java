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
package ai.evacortex.nyravio.federation;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.IdentityProperties;
import ai.evacortex.nyravio.identity.LoginResponse;
import ai.evacortex.nyravio.identity.SessionService;
import ai.evacortex.nyravio.identity.TokenPair;
import ai.evacortex.nyravio.identity.TokenService;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.JWSKeySelector;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import ai.evacortex.nyravio.net.BoundedBodyHandler;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

@Service
public class OidcService {

    private static final Logger log = LoggerFactory.getLogger(OidcService.class);
    private static final int CODE_VERIFIER_BYTES = 32;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);

    private final FederationProviderRepository providerRepository;
    private final SsoStateRepository stateRepository;
    private final OidcMetadataCache metadataCache;
    private final JitProvisioningService jitService;
    private final TokenService tokenService;
    private final SessionService sessionService;
    private final AuditService auditService;
    private final SecretResolutionService secretService;
    private final FederationProperties federationProperties;
    private final IdentityProperties identityProperties;
    private final tools.jackson.databind.ObjectMapper objectMapper;
    private final TransactionTemplate tx;
    private final RestClient restClient;
    private final SecureRandom secureRandom = new SecureRandom();

    public OidcService(FederationProviderRepository providerRepository,
                       SsoStateRepository stateRepository,
                       OidcMetadataCache metadataCache,
                       JitProvisioningService jitService,
                       TokenService tokenService,
                       SessionService sessionService,
                       AuditService auditService,
                       SecretResolutionService secretService,
                       FederationProperties federationProperties,
                       IdentityProperties identityProperties,
                       tools.jackson.databind.ObjectMapper objectMapper,
                       TransactionTemplate transactionTemplate) {
        this.providerRepository = providerRepository;
        this.stateRepository = stateRepository;
        this.metadataCache = metadataCache;
        this.jitService = jitService;
        this.tokenService = tokenService;
        this.sessionService = sessionService;
        this.auditService = auditService;
        this.secretService = secretService;
        this.federationProperties = federationProperties;
        this.identityProperties = identityProperties;
        this.objectMapper = objectMapper;
        this.tx = transactionTemplate;
        HttpClient httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    public OidcAuthorizeResponse authorize(String providerId, String tenantId, String redirectUri) {
        // Phase 1: read provider (short implicit tx via Spring Data)
        FederationProvider provider = providerRepository.findByIdAndTenantId(providerId, tenantId)
                .filter(FederationProvider::isEnabled)
                .filter(p -> p.getProtocol() == FederationProtocol.OIDC)
                .orElseThrow(FederationProviderNotFoundException::new);

        validateRedirectUri(redirectUri);

        // Phase 2: potential network I/O (discovery HTTP if cache miss) — no DB tx held
        OidcMetadataCache.OidcDiscovery discovery = metadataCache.getDiscovery(provider.getIssuerUrl());

        String codeVerifier = generateCodeVerifier();
        String codeChallenge = generateCodeChallenge(codeVerifier);
        String nonce = UUID.randomUUID().toString();

        Instant expiresAt = Instant.now().plusSeconds(federationProperties.ssoStateTtlSeconds());
        SsoState state = new SsoState(tenantId, providerId, FederationProtocol.OIDC,
                codeVerifier, nonce, redirectUri, expiresAt);

        // Phase 3: short write tx
        tx.executeWithoutResult(s -> stateRepository.save(state));

        String scopes = provider.getScopes() != null ? provider.getScopes() : "openid email profile";

        String authUrl = discovery.authorizationEndpoint()
                + "?response_type=code"
                + "&client_id=" + encode(provider.getClientId())
                + "&redirect_uri=" + encode(redirectUri)
                + "&scope=" + encode(scopes)
                + "&state=" + encode(state.getId())
                + "&nonce=" + encode(nonce)
                + "&code_challenge=" + encode(codeChallenge)
                + "&code_challenge_method=S256";

        log.info("OIDC authorize URL generated (provider={}, tenant={})",
                provider.getProviderName(), tenantId);
        return new OidcAuthorizeResponse(authUrl, state.getId());
    }

    public LoginResponse callback(String code, String stateId, String sourceAddress) {
        // Phase 1: read state + provider (short implicit read txs via Spring Data)
        SsoState state = stateRepository.findById(stateId)
                .orElseThrow(InvalidSsoStateException::new);

        if (state.isExpired()) {
            stateRepository.delete(state);
            throw new InvalidSsoStateException();
        }

        if (state.getProtocol() != FederationProtocol.OIDC) {
            throw new InvalidSsoStateException();
        }

        FederationProvider provider = providerRepository
                .findByIdAndTenantId(state.getProviderId(), state.getTenantId())
                .filter(FederationProvider::isEnabled)
                .orElseThrow(FederationProviderNotFoundException::new);

        // Phase 2: network I/O — no DB transaction held
        OidcMetadataCache.OidcDiscovery discovery = metadataCache.getDiscovery(provider.getIssuerUrl());
        String clientSecret = secretService.resolve(provider.getClientSecretRef());

        MultiValueMap<String, String> tokenParams = new LinkedMultiValueMap<>();
        tokenParams.add("grant_type", "authorization_code");
        tokenParams.add("code", code);
        tokenParams.add("redirect_uri", state.getRedirectUri());
        tokenParams.add("client_id", provider.getClientId());
        tokenParams.add("client_secret", clientSecret);
        tokenParams.add("code_verifier", state.getCodeVerifier());

        String tokenResponse;
        try (InputStream tokenIs = restClient.post()
                .uri(discovery.tokenEndpoint())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(tokenParams)
                .retrieve()
                .body(InputStream.class)) {
            tokenResponse = tokenIs == null ? null
                    : new String(BoundedBodyHandler.bounded(tokenIs, 524_288)
                            .readAllBytes(), StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new SsoAuthenticationException("Failed to read token response");
        }

        JWTClaimsSet claims = parseAndValidateIdToken(tokenResponse, provider, discovery, state.getNonce());

        // Phase 3: validated claims ready — short write tx for state consumption + user provisioning
        String email = extractClaim(claims, provider.getEmailAttribute());
        String displayName = extractClaim(claims, provider.getDisplayNameAttribute());

        if (email == null || email.isBlank()) {
            throw new SsoAuthenticationException("Email claim missing from ID token");
        }

        Boolean emailVerified = extractBooleanClaim(claims, "email_verified");
        if (!Boolean.TRUE.equals(emailVerified)) {
            log.warn("OIDC login rejected: email_verified is {} for email={}, provider={}",
                    emailVerified, email, provider.getProviderName());
            throw new SsoAuthenticationException("Email address not verified by identity provider");
        }

        return tx.execute(status -> {
            int consumed = stateRepository.consumeById(stateId);
            if (consumed == 0) {
                throw new InvalidSsoStateException();
            }

            User user = jitService.provisionOrMatch(email, displayName, state.getTenantId(), provider);

            TokenPair tokens = tokenService.issueTokens(user.getId(), user.getTenantId(), user.getRole());
            Instant sessionExpiry = Instant.now().plusSeconds(identityProperties.refreshTokenSeconds());
            sessionService.createSession(user.getId(), user.getTenantId(),
                    tokens.refreshJti(), tokens.accessJti(), null, sourceAddress, sessionExpiry);

            String oidcSessionId = extractClaim(claims, "sid");
            auditService.record(AuditEntry.builder(user.getTenantId(), AuditAction.SSO_LOGGED_IN,
                            AuditResourceType.USER)
                    .actorId(user.getId())
                    .resourceId(user.getId())
                    .sourceAddress(sourceAddress)
                    .details("{\"provider\":\"" + escapeJson(provider.getProviderName())
                            + "\",\"protocol\":\"OIDC\""
                            + ",\"idpIdentifier\":\"" + escapeJson(provider.getIssuerUrl()) + "\""
                            + (oidcSessionId != null ? ",\"sessionIndex\":\"" + escapeJson(oidcSessionId) + "\"" : "")
                            + "}")
                    .build());

            log.info("OIDC login successful (userId={}, provider={}, tenant={})",
                    user.getId(), provider.getProviderName(), user.getTenantId());

            String avatarUrl = user.getAvatarFileId() != null
                    ? "/api/files/" + user.getAvatarFileId() + "/content" : null;
            return new LoginResponse(tokens.accessToken(), tokens.refreshToken(), tokens.expiresIn(),
                    user.getId(), user.getDisplayName(), user.getRole().name(), avatarUrl);
        });
    }

    private JWTClaimsSet parseAndValidateIdToken(String tokenResponse,
                                                  FederationProvider provider,
                                                  OidcMetadataCache.OidcDiscovery discovery,
                                                  String expectedNonce) {
        try {
            var json = objectMapper.readTree(tokenResponse);
            String errorField = json.path("error").asString();
            if (errorField != null && !errorField.isBlank()) {
                log.debug("OIDC token endpoint returned error: {}", errorField);
                throw new SsoAuthenticationException("Token endpoint returned error");
            }
            String idToken = json.path("id_token").asString();
            if (idToken == null || idToken.isBlank()) {
                throw new SsoAuthenticationException("No id_token in token response");
            }

            JWKSet jwkSet = metadataCache.getJwks(discovery.jwksUri());

            DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
            Set<JWSAlgorithm> accepted = new HashSet<>();
            accepted.addAll(JWSAlgorithm.Family.RSA);
            accepted.addAll(JWSAlgorithm.Family.EC);
            JWSKeySelector<SecurityContext> keySelector = new JWSVerificationKeySelector<>(
                    accepted, new ImmutableJWKSet<>(jwkSet));
            processor.setJWSKeySelector(keySelector);

            Set<String> requiredClaims = new HashSet<>();
            requiredClaims.add("sub");
            requiredClaims.add("iss");
            requiredClaims.add("aud");
            requiredClaims.add("exp");
            JWTClaimsSet exactMatch = new JWTClaimsSet.Builder()
                    .issuer(discovery.issuer())
                    .audience(provider.getClientId())
                    .build();
            processor.setJWTClaimsSetVerifier(new DefaultJWTClaimsVerifier<>(exactMatch, requiredClaims));

            JWTClaimsSet claims = processor.process(idToken, null);

            String tokenNonce = claims.getStringClaim("nonce");
            if (expectedNonce == null || !expectedNonce.equals(tokenNonce)) {
                throw new SsoAuthenticationException("ID token nonce mismatch");
            }

            return claims;
        } catch (SsoAuthenticationException e) {
            throw e;
        } catch (Exception e) {
            log.debug("OIDC ID token validation failed: {}", e.getMessage());
            throw new SsoAuthenticationException("ID token validation failed");
        }
    }

    private String extractClaim(JWTClaimsSet claims, String attribute) {
        try {
            Object value = claims.getClaim(attribute);
            return value != null ? value.toString() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private Boolean extractBooleanClaim(JWTClaimsSet claims, String attribute) {
        try {
            return claims.getBooleanClaim(attribute);
        } catch (Exception e) {
            return null;
        }
    }

    private String generateCodeVerifier() {
        byte[] bytes = new byte[CODE_VERIFIER_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String generateCodeChallenge(String codeVerifier) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /**
     * Validate that the redirect URI is a safe, relative path on this server.
     * Only paths starting with "/" are accepted (same-origin navigation).
     * Absolute URIs, protocol-relative URIs, and special schemes are rejected
     * to prevent open redirect attacks.
     */
    private void validateRedirectUri(String redirectUri) {
        if (redirectUri == null || redirectUri.isBlank()) {
            throw new IllegalArgumentException("Redirect URI must not be empty");
        }
        // Block protocol-relative URIs (//evil.com) and absolute URIs
        if (redirectUri.startsWith("//")) {
            throw new IllegalArgumentException("Invalid redirect URI");
        }
        try {
            URI uri = URI.create(redirectUri);
            if (uri.getScheme() != null) {
                throw new IllegalArgumentException("Invalid redirect URI: absolute URIs are not allowed");
            }
        } catch (IllegalArgumentException e) {
            if (e.getMessage() != null && e.getMessage().startsWith("Invalid redirect URI")) {
                throw e;
            }
            throw new IllegalArgumentException("Invalid redirect URI");
        }
        if (!redirectUri.startsWith("/")) {
            throw new IllegalArgumentException("Invalid redirect URI: must be an absolute path");
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
