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
package ai.evacortex.nyravio.preferences;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Sensitive opt-in is deliberately excluded from portable settings and bulk preference imports. */
@Service
public class ConversationSearchConsent {
    private final JdbcTemplate jdbc;

    public ConversationSearchConsent(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean allowed(String tenant, String user) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from conversation_search_consents
                    where tenant_id = ? and user_id = ?)
                """, Boolean.class, tenant, user));
    }

    @Transactional
    public boolean update(String tenant, String user, boolean allowed) {
        if (allowed) {
            jdbc.update("""
                    insert into conversation_search_consents(tenant_id, user_id)
                    select tenant_id, id from users where tenant_id = ? and id = ?
                    on conflict do nothing
                    """, tenant, user);
        } else {
            jdbc.update("delete from conversation_search_consents where tenant_id = ? and user_id = ?",
                    tenant, user);
        }
        return allowed(tenant, user);
    }
}
