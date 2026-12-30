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
package ai.evacortex.nyravio.audit;

import java.sql.Timestamp;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Losing audit availability must not roll back an access withdrawal. */
@Service
public class SharingAudit {
    private static final String COLUMNS = "id,tenant_id,actor_id,action,resource_type,resource_id,details,"
            + "source_address,content_hash,created_at";
    private final JdbcTemplate db;

    public SharingAudit(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void withdrawal(AuditEntry entry) {
        Object[] args = {entry.getId(), entry.getTenantId(), entry.getActorId(), entry.getAction().name(),
                entry.getResourceType().name(), entry.getResourceId(), entry.getDetails(), entry.getSourceAddress(),
                AuditService.computeHash(entry), Timestamp.from(entry.getCreatedAt())};
        String values = " (" + COLUMNS + ") values (?,?,?,?,?,?,?,?,?,?)";
        db.execute((ConnectionCallback<Void>) connection -> {
            var point = connection.setSavepoint();
            try {
                db.update("insert into audit_log" + values, args);
            } catch (org.springframework.dao.DataAccessException unavailable) {
                connection.rollback(point);
                db.update("insert into sharing_audit_pending" + values, args);
            } finally {
                connection.releaseSavepoint(point);
            }
            return null;
        });
    }

    @Transactional
    public void recover(String tenant) {
        var ids = db.queryForList("select id from sharing_audit_pending where tenant_id=? "
                + "order by created_at,id limit 100 for update", java.util.UUID.class, tenant);
        if (ids.isEmpty()) return;
        var params = new java.util.ArrayList<Object>();
        params.add(tenant);
        params.addAll(ids);
        String selection = " where tenant_id=? and id in ("
                + String.join(",", java.util.Collections.nCopies(ids.size(), "?")) + ")";
        db.update("insert into audit_log (" + COLUMNS + ") select " + COLUMNS
                + " from sharing_audit_pending" + selection, params.toArray());
        db.update("delete from sharing_audit_pending" + selection, params.toArray());
    }
}
