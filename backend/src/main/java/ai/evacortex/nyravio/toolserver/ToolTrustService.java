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

import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.time.Instant;
import java.sql.Timestamp;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Discretionary approval only. A grant never changes the stored preference. */
@Service
public class ToolTrustService {

    private static final Logger log =
            LoggerFactory.getLogger(ToolTrustService.class);

    private static final long SESSION_TTL_MILLIS =
            24 * 60 * 60 * 1000L;
    private static final int MAX_SESSION_ENTRIES = 10_000;

    private final ToolTrustPreferenceRepository repository;
    private final PersonalToolServerConfigService configService;
    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;

    /**
     * Session trust state: conversationId → set of qualified tool
     * names that have been approved during this conversation.
     */
    private final Map<String, SessionEntry> sessionTrust =
            new ConcurrentHashMap<>();

    @Autowired
    public ToolTrustService(
            ToolTrustPreferenceRepository repository,
            PersonalToolServerConfigService configService,
            JdbcTemplate jdbc,
            TenantRepository tenants) {
        this.repository = repository;
        this.configService = configService;
        this.jdbc = jdbc;
        this.tenants = tenants;
    }

    public ToolTrustService(
            ToolTrustPreferenceRepository repository,
            PersonalToolServerConfigService configService,
            JdbcTemplate jdbc) {
        this(repository, configService, jdbc, null);
    }

    // Existing unit tests construct this component without a database.
    public ToolTrustService(
            ToolTrustPreferenceRepository repository,
            PersonalToolServerConfigService configService) {
        this(repository, configService, null);
    }

    public TrustLevel ceiling() {
        if (!configService.isEnabled() || !configService.isTrustLevelsEnabled() || configService.isBlanketApprovalRequired()) {
            return TrustLevel.ASK;
        }
        return configService.isPersistentTrustDisabled() ? TrustLevel.SESSION : TrustLevel.ALWAYS;
    }

    public boolean permits(TrustLevel grant) {
        TrustLevel limit = ceiling();
        return limit == TrustLevel.ALWAYS || limit == TrustLevel.SESSION && grant == TrustLevel.SESSION;
    }

    /** ALWAYS here means that this invocation can skip a discretionary prompt. */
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

        TrustLevel limit = ceiling();
        if (limit == TrustLevel.ASK || jdbc != null && connectionFingerprint == null) return TrustLevel.ASK;
        if (limit == TrustLevel.ALWAYS && loadStoredTrust(tenantId, userId, qualifiedToolName,
                connectionFingerprint) == TrustLevel.ALWAYS) return TrustLevel.ALWAYS;

        boolean granted = jdbc != null
                ? isDurableSessionApproved(tenantId, userId, conversationId, qualifiedToolName, connectionFingerprint)
                : isSessionApproved(conversationId, trustKey(qualifiedToolName, connectionFingerprint));
        return granted ? TrustLevel.ALWAYS : TrustLevel.ASK;
    }

    public record TemporaryTool(String name, Instant expiresAt) {}

    public List<TemporaryTool> temporaryTools(String tenant, String owner) {
        // A tool stays visible until its last conversation grant expires.
        return jdbc.query("SELECT tool_name, MAX(expires_at) FROM tool_trust_session_grants "
                + "WHERE tenant_id=? AND user_id=? AND explicit_session AND expires_at>? "
                + "GROUP BY tool_name ORDER BY tool_name LIMIT 500",
                (rs, row) -> new TemporaryTool(rs.getString(1), rs.getTimestamp(2).toInstant()),
                tenant, owner, Timestamp.from(Instant.now()));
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
        grantSessionTrust(null, null, conversationId,
                qualifiedToolName, connectionFingerprint);
    }

    /**
     * A SESSION approval is durable and scoped to tenant, owner, conversation,
     * tool and immutable connection identity. It cannot transfer to another
     * user or a reconfigured connector.
     */
    @Transactional
    public void grantSessionTrust(String tenantId, String userId,
                                  String conversationId,
                                  String qualifiedToolName,
                                  String connectionFingerprint) {
        if (conversationId == null || qualifiedToolName == null) return;
        if (jdbc != null && connectionFingerprint != null) {
            if (tenantId == null || userId == null) {
                throw new IllegalArgumentException(
                        "Durable session grant requires verified tenant and user");
            }
            String id = sessionId(tenantId, userId, conversationId,
                    qualifiedToolName, connectionFingerprint);
            Timestamp expiry = Timestamp.from(
                    Instant.now().plusMillis(SESSION_TTL_MILLIS));
            // PostgreSQL and H2 PostgreSQL mode both support DO NOTHING.
            // An exception-based upsert would leave a PostgreSQL transaction
            // aborted after a concurrent unique-key violation.
            jdbc.update("INSERT INTO tool_trust_session_grants "
                            + "(id, tenant_id, user_id, conversation_id, "
                            + "tool_name, connection_fingerprint, expires_at, explicit_session) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, TRUE) ON CONFLICT DO NOTHING",
                    id, tenantId, userId, conversationId,
                    qualifiedToolName, connectionFingerprint, expiry);
            jdbc.update("UPDATE tool_trust_session_grants "
                    + "SET expires_at = ?, explicit_session = TRUE WHERE id = ?", expiry, id);
        } else {
            // Compatibility path for legacy tests. Never considered
            // authoritative when the production fingerprint and DB exist.
            sessionTrust
                    .computeIfAbsent(conversationId, k -> new SessionEntry())
                    .tools().add(trustKey(qualifiedToolName,
                            connectionFingerprint));
        }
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
        if (level != TrustLevel.ALWAYS || !permits(level)) {
            throw new IllegalArgumentException("Persistent trust is not permitted");
        }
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
        if (jdbc != null) {
            jdbc.update("DELETE FROM tool_trust_session_grants "
                            + "WHERE tenant_id=? AND user_id=? AND tool_name=?",
                    tenantId, userId, qualifiedToolName);
        }
        sessionTrust.values().forEach(entry -> entry.tools().removeIf(
                item -> item.equals(qualifiedToolName)
                        || item.startsWith(qualifiedToolName + "\u0000")));
        log.info("Trust revoked: tool={}, user={}",
                qualifiedToolName, userId);
    }

    /**
     * Revokes all trust preferences for a user in a tenant.
     */
    @Transactional
    public void revokeAll(String tenantId, String userId) {
        repository.deleteAllByTenantIdAndUserId(tenantId, userId);
        if (jdbc != null) {
            jdbc.update("DELETE FROM tool_trust_session_grants "
                    + "WHERE tenant_id=? AND user_id=?", tenantId, userId);
        }
        // Legacy process-local grants have no tenant identity; flush all
        // rather than risking their reuse after an explicit global revoke.
        sessionTrust.clear();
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
        if (jdbc != null) {
            // Avoid SQL LIKE wildcard interpretation of arbitrary display names.
            for (String[] entry : jdbc.query(
                    "SELECT id, tool_name FROM tool_trust_session_grants "
                            + "WHERE tenant_id=? AND user_id=?",
                    (rs, i) -> new String[]{rs.getString(1), rs.getString(2)},
                    tenantId, userId)) {
                if (entry[1].startsWith(prefix)) {
                    jdbc.update("DELETE FROM tool_trust_session_grants WHERE id=?", entry[0]);
                }
            }
        }
        sessionTrust.values().forEach(entry ->
                entry.tools().removeIf(name -> name.startsWith(prefix)));
    }

    /**
     * Clears session trust for a conversation (e.g., on close).
     */
    public void clearSession(String conversationId) {
        sessionTrust.remove(conversationId);
        if (jdbc != null && conversationId != null) {
            jdbc.update("DELETE FROM tool_trust_session_grants "
                    + "WHERE conversation_id=?", conversationId);
        }
    }

    /**
     * Scheduled cleanup: removes session entries older than 24 hours.
     */
    @Scheduled(fixedDelay = 3600_000)
    void cleanupStaleSessions() {
        if (jdbc != null && tenants != null) {
            for (String tenantId : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
                TenantContext.set(tenantId);
                try {
                    jdbc.update("DELETE FROM tool_trust_session_grants WHERE expires_at<=?",
                            Timestamp.from(Instant.now()));
                } catch (Exception e) {
                    log.warn("Failed to purge stale tool trust DB entries for tenant {}", tenantId, e);
                } finally {
                    TenantContext.clear();
                }
            }
        }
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
        if (sessionTrust.size() > MAX_SESSION_ENTRIES) {
            sessionTrust.entrySet().stream()
                    .sorted((a, b) -> Long.compare(
                            a.getValue().lastAccess, b.getValue().lastAccess))
                    .limit(Math.max(1,
                            sessionTrust.size() - MAX_SESSION_ENTRIES + 1))
                    .map(Map.Entry::getKey)
                    .toList()
                    .forEach(sessionTrust::remove);
        }
    }

    private boolean isDurableSessionApproved(
            String tenantId, String userId, String conversationId,
            String qualifiedToolName, String connectionFingerprint) {
        if (tenantId == null || userId == null || conversationId == null) {
            return false;
        }
        String id = sessionId(tenantId, userId, conversationId,
                qualifiedToolName, connectionFingerprint);
        Integer found = jdbc.queryForObject(
                "SELECT count(*) FROM tool_trust_session_grants "
                        + "WHERE id=? AND tenant_id=? AND user_id=? "
                        + "AND connection_fingerprint=? AND explicit_session AND expires_at>?",
                Integer.class, id, tenantId, userId, connectionFingerprint,
                Timestamp.from(Instant.now()));
        return found != null && found > 0;
    }

    private static String sessionId(String tenantId, String userId,
                                    String conversationId, String toolName,
                                    String fingerprint) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String item : new String[]{
                    tenantId, userId, conversationId, toolName, fingerprint}) {
                digest.update(item.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("SHA-256 unavailable", missing);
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
