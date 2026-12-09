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

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import ai.evacortex.nyravio.common.MetadataDataSourceProvider;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Database-aware bulk token revocation. Uses {@code ON CONFLICT (jti) DO NOTHING}
 * on PostgreSQL for atomic idempotent inserts, and {@code MERGE INTO} on H2
 * which does not support {@code INSERT ... SELECT ... ON CONFLICT}.
 */
public class BulkRevocationOperationsImpl implements BulkRevocationOperations {

    private static final Logger log = LoggerFactory.getLogger(BulkRevocationOperationsImpl.class);

    @PersistenceContext
    private EntityManager em;

    private final boolean postgres;

    public BulkRevocationOperationsImpl(MetadataDataSourceProvider metadataDs) {
        try (var conn = metadataDs.get().getConnection()) {
            this.postgres = "PostgreSQL".equalsIgnoreCase(
                    conn.getMetaData().getDatabaseProductName());
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Cannot detect database type for bulk revocation SQL — "
                    + "refusing to guess; fix the datasource configuration", e);
        }
        log.info("Bulk revocation SQL dialect: {}", postgres ? "PostgreSQL" : "H2");
    }

    @Override
    public int bulkRevokeAccessTokens(String userId, String tenantId) {
        if (postgres) {
            return em.createNativeQuery(
                    "INSERT INTO token_revocations (jti, user_id, tenant_id, expires_at, created_at) "
                    + "SELECT s.access_token_jti, s.user_id, s.tenant_id, s.expires_at, NOW() "
                    + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
                    + "ON CONFLICT (jti) DO NOTHING")
                    .setParameter("userId", userId)
                    .setParameter("tenantId", tenantId)
                    .executeUpdate();
        }
        return em.createNativeQuery(
                "MERGE INTO token_revocations r USING ("
                + "SELECT s.access_token_jti AS jti, s.user_id, s.tenant_id, s.expires_at "
                + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId"
                + ") src ON r.jti = src.jti "
                + "WHEN NOT MATCHED THEN INSERT (jti, user_id, tenant_id, expires_at, created_at) "
                + "VALUES (src.jti, src.user_id, src.tenant_id, src.expires_at, NOW())")
                .setParameter("userId", userId)
                .setParameter("tenantId", tenantId)
                .executeUpdate();
    }

    @Override
    public int bulkRevokeRefreshTokens(String userId, String tenantId) {
        if (postgres) {
            return em.createNativeQuery(
                    "INSERT INTO token_revocations (jti, user_id, tenant_id, expires_at, created_at) "
                    + "SELECT s.refresh_token_jti, s.user_id, s.tenant_id, s.expires_at, NOW() "
                    + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
                    + "ON CONFLICT (jti) DO NOTHING")
                    .setParameter("userId", userId)
                    .setParameter("tenantId", tenantId)
                    .executeUpdate();
        }
        return em.createNativeQuery(
                "MERGE INTO token_revocations r USING ("
                + "SELECT s.refresh_token_jti AS jti, s.user_id, s.tenant_id, s.expires_at "
                + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId"
                + ") src ON r.jti = src.jti "
                + "WHEN NOT MATCHED THEN INSERT (jti, user_id, tenant_id, expires_at, created_at) "
                + "VALUES (src.jti, src.user_id, src.tenant_id, src.expires_at, NOW())")
                .setParameter("userId", userId)
                .setParameter("tenantId", tenantId)
                .executeUpdate();
    }

    @Override
    public int bulkRevokeAccessTokensExcluding(String userId, String tenantId, String excludeId) {
        if (postgres) {
            return em.createNativeQuery(
                    "INSERT INTO token_revocations (jti, user_id, tenant_id, expires_at, created_at) "
                    + "SELECT s.access_token_jti, s.user_id, s.tenant_id, s.expires_at, NOW() "
                    + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
                    + "AND s.id <> :excludeId "
                    + "ON CONFLICT (jti) DO NOTHING")
                    .setParameter("userId", userId)
                    .setParameter("tenantId", tenantId)
                    .setParameter("excludeId", excludeId)
                    .executeUpdate();
        }
        return em.createNativeQuery(
                "MERGE INTO token_revocations r USING ("
                + "SELECT s.access_token_jti AS jti, s.user_id, s.tenant_id, s.expires_at "
                + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
                + "AND s.id <> :excludeId"
                + ") src ON r.jti = src.jti "
                + "WHEN NOT MATCHED THEN INSERT (jti, user_id, tenant_id, expires_at, created_at) "
                + "VALUES (src.jti, src.user_id, src.tenant_id, src.expires_at, NOW())")
                .setParameter("userId", userId)
                .setParameter("tenantId", tenantId)
                .setParameter("excludeId", excludeId)
                .executeUpdate();
    }

    @Override
    public int bulkRevokeRefreshTokensExcluding(String userId, String tenantId, String excludeId) {
        if (postgres) {
            return em.createNativeQuery(
                    "INSERT INTO token_revocations (jti, user_id, tenant_id, expires_at, created_at) "
                    + "SELECT s.refresh_token_jti, s.user_id, s.tenant_id, s.expires_at, NOW() "
                    + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
                    + "AND s.id <> :excludeId "
                    + "ON CONFLICT (jti) DO NOTHING")
                    .setParameter("userId", userId)
                    .setParameter("tenantId", tenantId)
                    .setParameter("excludeId", excludeId)
                    .executeUpdate();
        }
        return em.createNativeQuery(
                "MERGE INTO token_revocations r USING ("
                + "SELECT s.refresh_token_jti AS jti, s.user_id, s.tenant_id, s.expires_at "
                + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
                + "AND s.id <> :excludeId"
                + ") src ON r.jti = src.jti "
                + "WHEN NOT MATCHED THEN INSERT (jti, user_id, tenant_id, expires_at, created_at) "
                + "VALUES (src.jti, src.user_id, src.tenant_id, src.expires_at, NOW())")
                .setParameter("userId", userId)
                .setParameter("tenantId", tenantId)
                .setParameter("excludeId", excludeId)
                .executeUpdate();
    }
}
