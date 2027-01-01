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
package ai.evacortex.nyravio.imagegen;

import ai.evacortex.nyravio.error.RateLimitException;
import java.sql.Timestamp;
import org.springframework.jdbc.core.ConnectionCallback;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ImageRateLimiter {
    private final JdbcTemplate jdbc;

    public ImageRateLimiter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // The tenant row serializes only the window checks and debit, never HTTP.
    @Transactional
    public String reserve(String tenant, String user, int count, ImageGenerationConfig config) {
        jdbc.queryForObject("select id from tenants where id=? for update", String.class, tenant);
        Instant now = jdbc.execute((ConnectionCallback<Instant>) connection -> {
            // PostgreSQL current_timestamp is frozen before the tenant lock wait.
            boolean postgres = "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName());
            try (var statement = connection.createStatement();
                 var result = statement.executeQuery(postgres ? "select clock_timestamp()" : "select current_timestamp")) {
                result.next();
                return result.getTimestamp(1).toInstant();
            }
        });
        check(tenant, null, count, config.dailyQuotaPerTenant(), now, Duration.ofDays(1));
        check(tenant, user, count, config.hourlyLimitPerUser(), now, Duration.ofHours(1));
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                insert into image_dispatch(id,tenant_id,user_id,dispatched_at,requested,charged,state,model_id)
                values (?,?,?,?,?,?,'UNKNOWN',?)
                """, id, tenant, user, Timestamp.from(now), count, count, config.modelId());
        return id;
    }

    private void check(String tenant, String user, int count, int limit, Instant now, Duration window) {
        if (limit == 0) return;
        if (count > limit) throw new ImageGenerationException("Requested image count exceeds the configured quota.");
        // The first row crossing the available allowance, counted newest first,
        // determines exactly when enough capacity becomes available.
        String sql = """
                select max(dispatched_at) from (
                    select dispatched_at, sum(charged) over(order by dispatched_at desc) as used
                    from image_dispatch where tenant_id=? and dispatched_at>? and charged>0
                """ + (user == null ? "" : " and user_id=?") + ") slots where used>?";
        var start = Timestamp.from(now.minus(window));
        Object[] parameters = user == null ? new Object[]{tenant, start, limit - count}
                : new Object[]{tenant, start, user, limit - count};
        Timestamp crossing = jdbc.queryForObject(sql, Timestamp.class, parameters);
        if (crossing != null) {
            var reset = crossing.toInstant().plus(window);
            throw new RateLimitException((user == null ? "Tenant daily" : "User hourly")
                    + " image limit reached. Retry at " + reset, Math.max(1, Duration.between(now, reset).toSeconds() + 1));
        }
    }

    void released(String tenant, String id) {
        jdbc.update("update image_dispatch set charged=0,state='REJECTED' where tenant_id=? and id=? and state='UNKNOWN'",
                tenant, id);
    }

    void received(String tenant, String id, ImageGenerationResult result) {
        // A provider may have billed even the entries that failed local raster validation.
        int count = result.images().size();
        jdbc.update("""
                update image_dispatch set charged=?,received=?,input_tokens=?,output_tokens=?,total_tokens=?,
                  state=case when requested=? then 'RECEIVED' else 'PARTIAL' end where tenant_id=? and id=?
                """, result.returnedCount(), count, result.inputTokens(), result.outputTokens(), result.totalTokens(), count, tenant, id);
    }
}
