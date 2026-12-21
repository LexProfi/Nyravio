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
package ai.evacortex.nyravio.identity;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TrustedDeviceService {

    private static final Logger log = LoggerFactory.getLogger(TrustedDeviceService.class);
    private static final int TOKEN_BYTES = 32;

    private final TrustedDeviceRepository trustedDeviceRepository;
    private final AuditService audit;
    private final IdentityProperties properties;
    private final SecureRandom secureRandom = new SecureRandom();

    public TrustedDeviceService(TrustedDeviceRepository trustedDeviceRepository,
                                IdentityProperties properties, AuditService audit) {
        this.audit = audit;
        this.trustedDeviceRepository = trustedDeviceRepository;
        this.properties = properties;
    }

    @Transactional
    public String createTrustedDevice(String userId, String tenantId,
                                      String deviceName, String userAgent, String ipAddress) {
        byte[] tokenBytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(tokenBytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        String tokenHash = MfaService.sha256(rawToken);

        Instant expiresAt = Instant.now().plus(Duration.ofDays(properties.trustedDeviceTtlDays()));
        TrustedDevice device = new TrustedDevice(
                userId, tenantId, tokenHash, deviceName, userAgent, ipAddress, expiresAt);
        trustedDeviceRepository.save(device);

        log.info("Trusted device created (userId={}, deviceId={})", userId, device.getId());
        return rawToken;
    }

    public boolean verifyTrustedDevice(String rawToken, String userId, String tenantId) {
        String tokenHash = MfaService.sha256(rawToken);
        var deviceOpt = trustedDeviceRepository.findByTokenHash(tokenHash);

        if (deviceOpt.isEmpty()) {
            return false;
        }

        TrustedDevice device = deviceOpt.get();
        if (!device.getUserId().equals(userId) || !device.getTenantId().equals(tenantId)
                || device.isExpired()) {
            return false;
        }

        if (!MessageDigest.isEqual(
                tokenHash.getBytes(StandardCharsets.UTF_8),
                device.getTokenHash().getBytes(StandardCharsets.UTF_8))) {
            return false;
        }

        device.setLastUsedAt(Instant.now());
        trustedDeviceRepository.save(device);
        return true;
    }

    public List<TrustedDeviceResponse> listDevices(String userId, String tenantId) {
        return trustedDeviceRepository.findAllByUserIdAndTenantId(userId, tenantId).stream()
                .filter(d -> !d.isExpired())
                .map(d -> new TrustedDeviceResponse(
                        d.getId(), d.getDeviceName(), d.getUserAgent(),
                        d.getIpAddress(), d.getCreatedAt(), d.getLastUsedAt(), d.getExpiresAt()))
                .toList();
    }

    @Transactional
    public void revokeDevice(String deviceId, TokenClaims claims, String address) {
        trustedDeviceRepository.deleteByIdAndUserIdAndTenantId(deviceId, claims.subject(), claims.tenantId());
        audit.record(AuditEntry.builder(claims.tenantId(), AuditAction.DEVICE_REVOKED, AuditResourceType.USER)
                .actorId(claims.subject()).resourceId(deviceId).sourceAddress(address).build());
        log.info("Trusted device revoked (deviceId={}, userId={})", deviceId, claims.subject());
    }

    @Transactional
    public void revokeAllDevices(TokenClaims claims, String address) {
        trustedDeviceRepository.deleteAllByUserIdAndTenantId(claims.subject(), claims.tenantId());
        audit.record(AuditEntry.builder(claims.tenantId(), AuditAction.DEVICE_REVOKED, AuditResourceType.USER)
                .actorId(claims.subject()).sourceAddress(address).details("{\"scope\":\"all\"}").build());
        log.info("All trusted devices revoked (userId={})", claims.subject());
    }

    @Transactional
    public int purgeExpired() {
        return trustedDeviceRepository.deleteExpiredBefore(Instant.now());
    }
}
