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
package ai.evacortex.nyravio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verifies token revocation idempotency via INSERT ... ON CONFLICT (jti) DO NOTHING
 * and atomic security epoch increments against real PostgreSQL.
 */
class SessionRevocationPostgresTest extends PostgresIntegrationTestBase {

    @Autowired
    private DataSource dataSource;

    @Test
    @Transactional
    void duplicateRevocationIsIdempotent() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Instant expires = Instant.now().plusSeconds(3600);

        // Ensure referencing tenant exists
        jdbc.update("INSERT INTO tenants (id, display_name) VALUES ('rev-test', 'Rev Test') "
                + "ON CONFLICT (id) DO NOTHING");

        // First insert
        jdbc.update("INSERT INTO token_revocations (jti, user_id, tenant_id, expires_at) "
                + "VALUES (?, ?, ?, ?) ON CONFLICT (jti) DO NOTHING",
                "jti-dup-1", "user1", "rev-test", java.sql.Timestamp.from(expires));

        // Duplicate insert — should NOT throw
        assertThatCode(() -> jdbc.update(
                "INSERT INTO token_revocations (jti, user_id, tenant_id, expires_at) "
                        + "VALUES (?, ?, ?, ?) ON CONFLICT (jti) DO NOTHING",
                "jti-dup-1", "user1", "rev-test", java.sql.Timestamp.from(expires)))
                .doesNotThrowAnyException();

        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM token_revocations WHERE jti = ?",
                Integer.class, "jti-dup-1");
        assertThat(count).isEqualTo(1);
    }

    @Test
    @Transactional
    void securityEpochIncrementIsAtomic() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        // Create tenant and test user with epoch 0
        jdbc.update("INSERT INTO tenants (id, display_name) VALUES ('epoch-test', 'Epoch') "
                + "ON CONFLICT (id) DO NOTHING");
        jdbc.update("INSERT INTO users (id, tenant_id, email, display_name, password_hash, "
                + "role, enabled, mfa_enabled, security_epoch, created_at) "
                + "VALUES ('u-epoch', 'epoch-test', 'epoch@test.com', 'Epoch', "
                + "'$2a$04$dummy', 'USER', true, false, 0, NOW())");

        // Increment epoch
        int rows = jdbc.update(
                "UPDATE users SET security_epoch = security_epoch + 1 WHERE id = ?", "u-epoch");
        assertThat(rows).isEqualTo(1);

        Long epoch = jdbc.queryForObject(
                "SELECT security_epoch FROM users WHERE id = ?", Long.class, "u-epoch");
        assertThat(epoch).isEqualTo(1L);

        // Increment again
        jdbc.update("UPDATE users SET security_epoch = security_epoch + 1 WHERE id = ?", "u-epoch");
        epoch = jdbc.queryForObject(
                "SELECT security_epoch FROM users WHERE id = ?", Long.class, "u-epoch");
        assertThat(epoch).isEqualTo(2L);
    }
}
