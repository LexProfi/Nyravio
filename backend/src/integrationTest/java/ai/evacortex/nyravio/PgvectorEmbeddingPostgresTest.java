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

import ai.evacortex.nyravio.chat.ChatMessage;
import jakarta.persistence.EntityManager;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verifies that the chat_messages.embedding column uses the native pgvector
 * {@code vector} type and that the cosine distance operator {@code <=>}
 * works correctly against real PostgreSQL + pgvector.
 */
class PgvectorEmbeddingPostgresTest extends PostgresIntegrationTestBase {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private EntityManager entities;

    @Test
    void embeddingColumnIsVectorType() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        String dataType = jdbc.queryForObject(
                "SELECT data_type FROM information_schema.columns "
                        + "WHERE table_name = 'chat_messages' AND column_name = 'embedding'",
                String.class);
        assertThat(dataType).isEqualTo("USER-DEFINED");

        String udtName = jdbc.queryForObject(
                "SELECT udt_name FROM information_schema.columns "
                        + "WHERE table_name = 'chat_messages' AND column_name = 'embedding'",
                String.class);
        assertThat(udtName).isEqualTo("vector");
    }

    @Test
    @Transactional
    void cosineDistanceAndHibernateBindingWorkWithNativeVectors() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        // Query the vector dimension from the column type modifier
        int dim = jdbc.queryForObject(
                "SELECT atttypmod FROM pg_attribute "
                        + "WHERE attrelid = 'chat_messages'::regclass "
                        + "AND attname = 'embedding'",
                Integer.class);

        // Build test vectors matching the column dimension
        String vecA = buildUnitVector(dim, 0);
        String vecB = buildUnitVector(dim, 1);

        // Create referencing tenant, user, thread and message
        jdbc.update("INSERT INTO tenants (id, display_name) VALUES ('pg-test', 'PG Test') "
                + "ON CONFLICT (id) DO NOTHING");
        jdbc.update("INSERT INTO users (id, tenant_id, email, display_name, password_hash, "
                + "role, enabled, mfa_enabled, security_epoch, created_at) "
                + "VALUES ('u1', 'pg-test', 'u1@test.com', 'User 1', "
                + "'$2a$04$dummy', 'USER', true, false, 0, NOW()) "
                + "ON CONFLICT (id) DO NOTHING");
        jdbc.update("INSERT INTO chat_threads (id, tenant_id, owner_id, title, created_at, updated_at) "
                + "VALUES ('t1', 'pg-test', 'u1', 'test', NOW(), NOW()) "
                + "ON CONFLICT (id) DO NOTHING");
        jdbc.update("INSERT INTO chat_messages "
                + "(id, thread_id, tenant_id, role, content, content_type, "
                + " active_generation, truncated, edited, edit_count, created_at, embedding) "
                + "VALUES ('m1', 't1', 'pg-test', 'USER', 'hello', 'text/plain', "
                + " false, false, false, 0, NOW(), '" + vecA + "')");

        // Verify cosine distance operator <=> works — orthogonal vectors have distance 1
        Double distance = jdbc.queryForObject(
                "SELECT embedding <=> '" + vecB + "'::vector "
                        + "FROM chat_messages WHERE id = 'm1'",
                Double.class);
        assertThat(distance).isNotNull().isGreaterThan(0.0);

        // Same vectors should have distance 0
        Double self = jdbc.queryForObject(
                "SELECT embedding <=> '" + vecA + "'::vector "
                        + "FROM chat_messages WHERE id = 'm1'",
                Double.class);
        assertThat(self).isNotNull().isEqualTo(0.0);

        ChatMessage message = entities.find(ChatMessage.class, "m1");
        message.setEmbedding(vecB);
        entities.flush();
        entities.refresh(message);
        assertThat(message.getEmbedding()).isEqualTo(vecB);

        message.setEmbedding(null);
        entities.flush();
        entities.refresh(message);
        assertThat(message.getEmbedding()).isNull();
    }

    /** Builds a vector string like {@code [0,0,...,1,...,0]} with 1 at {@code oneIndex}. */
    private static String buildUnitVector(int dim, int oneIndex) {
        StringBuilder sb = new StringBuilder(dim * 2 + 2);
        sb.append('[');
        for (int i = 0; i < dim; i++) {
            if (i > 0) sb.append(',');
            sb.append(i == oneIndex ? '1' : '0');
        }
        sb.append(']');
        return sb.toString();
    }
}
