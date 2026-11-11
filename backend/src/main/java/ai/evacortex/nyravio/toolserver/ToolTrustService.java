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
package ai.evacortex.nyravio.toolserver;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves the effective trust level for a personal tool call,
 * combining persistent preferences (database) with session-scoped
 * approvals (in-memory, per-conversation).
 *
 * <p>Session trust tracks which tools have been approved in a given
 * conversation. A {@code SESSION}-level preference means the user
 * approves once per conversation; subsequent calls in the same
 * conversation skip the checkpoint. Session state is automatically
 * cleaned up after 24 hours of inactivity.
 */
@Service
public class ToolTrustService {

    private static final Logger log =
            LoggerFactory.getLogger(ToolTrustService.class);

    private static final long SESSION_TTL_MILLIS =
            24 * 60 * 60 * 1000L;

    private final ToolTrustPreferenceRepository repository;
    private final PersonalToolServerConfigService configService;

    /**
     * Session trust state: conversationId → set of qualified tool
     * names that have been approved during this conversation.
     */
    private final Map<String, SessionEntry> sessionTrust =
            new ConcurrentHashMap<>();

    public ToolTrustService(
            ToolTrustPreferenceRepository repository,
            PersonalToolServerConfigService configService) {
        this.repository = repository;
        this.configService = configService;
    }

    /**
     * Determines the effective trust level for a tool call.
     *
     * @return the level that should govern the approval decision:
     *         {@code ALWAYS} means auto-approve,
     *         {@code SESSION} means first-time-in-conversation,
     *         {@code ASK} means prompt user.
     */
    public TrustLevel getEffectiveTrust(
            String tenantId, String userId,
            String conversationId, String qualifiedToolName) {
        return getEffectiveTrust(tenantId, userId, conversationId,
                qualifiedToolName, null);
    }

    public TrustLevel getEffectiveTrust(
            String tenantId, String userId,
            String conversationId,
            String qualifiedToolName,
            String connectionFingerprint) {

        if (!configService.isTrustLevelsEnabled()) {
            return TrustLevel.ASK;
        }

        TrustLevel stored = loadStoredTrust(
                tenantId, userId, qualifiedToolName, connectionFingerprint);

        if (stored == TrustLevel.ALWAYS) {
            return TrustLevel.ALWAYS;
        }

        if (stored == TrustLevel.SESSION) {
            if (isSessionApproved(conversationId,
                    trustKey(qualifiedToolName, connectionFingerprint))) {
                return TrustLevel.ALWAYS;
            }
            return TrustLevel.SESSION;
        }

        return TrustLevel.ASK;
    }

    /**
     * Records that a tool was approved in a conversation,
     * so subsequent calls in the same conversation skip approval.
     */
    public void grantSessionTrust(String conversationId,
                                  String qualifiedToolName) {
        grantSessionTrust(conversationId, qualifiedToolName, null);
    }

    public void grantSessionTrust(String conversationId,
                                  String qualifiedToolName,
                                  String connectionFingerprint) {
        if (conversationId == null) {
            return;
        }
        sessionTrust
                .computeIfAbsent(conversationId,
                        k -> new SessionEntry())
                .tools().add(trustKey(qualifiedToolName, connectionFingerprint));
        log.debug("Session trust granted: conversation={}, tool={}",
                conversationId, qualifiedToolName);
    }

    /**
     * Persists a trust level for a tool. Upserts: if a preference
     * already exists, its level is updated.
     */
    @Transactional
    public void grantPersistentTrust(String tenantId, String userId,
                                     String qualifiedToolName,
                                     TrustLevel level) {
        grantPersistentTrust(tenantId, userId, qualifiedToolName, level, null);
    }

    @Transactional
    public void grantPersistentTrust(String tenantId, String userId,
                                     String qualifiedToolName,
                                     TrustLevel level,
                                     String connectionFingerprint) {
        ToolTrustPreference pref = repository
                .findByTenantIdAndUserIdAndQualifiedToolName(
                        tenantId, userId, qualifiedToolName)
                .orElse(null);

        if (pref != null) {
            pref.setTrustLevel(level);
            pref.setConnectionFingerprint(connectionFingerprint);
            repository.save(pref);
        } else {
            pref = new ToolTrustPreference(
                    tenantId, userId, qualifiedToolName, level,
                    connectionFingerprint);
            repository.save(pref);
        }

        log.info("Persistent trust set: tool={}, level={}, user={}",
                qualifiedToolName, level, userId);
    }

    /**
     * Revokes a single trust preference (resets to ASK).
     */
    @Transactional
    public void revokeTrust(String tenantId, String userId,
                            String qualifiedToolName) {
        repository.deleteByTenantIdAndUserIdAndQualifiedToolName(
                tenantId, userId, qualifiedToolName);
        log.info("Trust revoked: tool={}, user={}",
                qualifiedToolName, userId);
    }

    /**
     * Revokes all trust preferences for a user in a tenant.
     */
    @Transactional
    public void revokeAll(String tenantId, String userId) {
        repository.deleteAllByTenantIdAndUserId(tenantId, userId);
        log.info("All trust preferences revoked: user={}, tenant={}",
                userId, tenantId);
    }

    /**
     * Lists all stored trust preferences for a user.
     */
    @Transactional(readOnly = true)
    public List<ToolTrustPreference> listPreferences(
            String tenantId, String userId) {
        return repository.findAllByTenantIdAndUserId(
                tenantId, userId);
    }

    /**
     * Credential rotation and server replacement revoke all historical trust
     * for that personal server, including grants held in live conversations.
     */
    @Transactional
    public void invalidatePersonalServer(String tenantId, String userId,
                                         String serverDisplayName) {
        String prefix = PersonalToolRegistry.PERSONAL_PREFIX
                + "::" + serverDisplayName + "::";
        for (ToolTrustPreference preference : repository.findAllByTenantIdAndUserId(
                tenantId, userId)) {
            if (preference.getQualifiedToolName().startsWith(prefix)) {
                repository.deleteByTenantIdAndUserIdAndQualifiedToolName(
                        tenantId, userId, preference.getQualifiedToolName());
            }
        }
        // Session entries are conversation-keyed; remove the old capability
        // from every conversation to prevent a later name-based trust bypass.
        sessionTrust.values().forEach(entry ->
                entry.tools().removeIf(name -> name.startsWith(prefix)));
    }

    /**
     * Clears session trust for a conversation (e.g., on close).
     */
    public void clearSession(String conversationId) {
        sessionTrust.remove(conversationId);
    }

    /**
     * Scheduled cleanup: removes session entries older than 24 hours.
     */
    @Scheduled(fixedDelay = 3600_000)
    void cleanupStaleSessions() {
        long cutoff = System.currentTimeMillis() - SESSION_TTL_MILLIS;
        int removed = 0;
        var it = sessionTrust.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (entry.getValue().lastAccess < cutoff) {
                it.remove();
                removed++;
            }
        }
        if (removed > 0) {
            log.info("Cleaned up {} stale session trust entries",
                    removed);
        }
    }

    private TrustLevel loadStoredTrust(String tenantId,
                                       String userId,
                                       String qualifiedToolName,
                                       String connectionFingerprint) {
        return repository
                .findByTenantIdAndUserIdAndQualifiedToolName(
                        tenantId, userId, qualifiedToolName)
                .filter(pref -> connectionFingerprint == null
                        || connectionFingerprint.equals(pref.getConnectionFingerprint()))
                .map(ToolTrustPreference::getTrustLevel)
                .orElse(TrustLevel.ASK);
    }

    private static String trustKey(String qualifiedToolName,
                                   String connectionFingerprint) {
        return connectionFingerprint == null
                ? qualifiedToolName
                : qualifiedToolName + "\u0000" + connectionFingerprint;
    }

    private boolean isSessionApproved(String conversationId,
                                      String qualifiedToolName) {
        if (conversationId == null) {
            return false;
        }
        SessionEntry entry = sessionTrust.get(conversationId);
        if (entry == null) {
            return false;
        }
        entry.lastAccess = System.currentTimeMillis();
        return entry.tools().contains(qualifiedToolName);
    }

    private static class SessionEntry {
        volatile long lastAccess = System.currentTimeMillis();
        private final Set<String> tools =
                ConcurrentHashMap.newKeySet();

        Set<String> tools() { return tools; }
    }
}
