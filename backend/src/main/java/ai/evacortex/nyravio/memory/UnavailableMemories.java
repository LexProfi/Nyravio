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
package ai.evacortex.nyravio.memory;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.error.ForbiddenOperationException;
import ai.evacortex.nyravio.identity.IdentityProperties;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Review a private set without returning a stable handle for any fact or project. */
@Service
public class UnavailableMemories {
    public record Review(int count, String confirmation) {}

    private static final String SCOPE = """
            tenant_id = :tenant and user_id = :owner and not forgotten and project_id in (:projects)
            """;
    private final NamedParameterJdbcTemplate db;
    private final UserFactRepository facts;
    private final ProjectAccessPolicy access;
    private final AdvisoryLockService locks;
    private final MemoryOperationLedger ledger;
    private final MemoryOperationPolicy policy;
    private final AuditService audit;
    private final SecretKeySpec key;

    public UnavailableMemories(NamedParameterJdbcTemplate db, UserFactRepository facts, ProjectAccessPolicy access,
                               AdvisoryLockService locks, MemoryOperationLedger ledger, MemoryOperationPolicy policy,
                               AuditService audit, IdentityProperties properties, SecretResolutionService secrets) {
        this.db = db;
        this.facts = facts;
        this.access = access;
        this.locks = locks;
        this.ledger = ledger;
        this.policy = policy;
        this.audit = audit;
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secrets.resolve(properties.signingSecret())
                    .getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            key = new SecretKeySpec(mac.doFinal("nyravio/memory/forget-unavailable/v1"
                    .getBytes(StandardCharsets.UTF_8)), "HmacSHA256");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional(readOnly = true)
    public Review review(String tenant, String owner) {
        var ids = unavailable(tenant, owner, false);
        if (ids.isEmpty()) return new Review(0, null);
        var nonce = UUID.randomUUID();
        var header = ByteBuffer.allocate(24).putLong(Instant.now().plusSeconds(600).getEpochSecond())
                .putLong(nonce.getMostSignificantBits()).putLong(nonce.getLeastSignificantBits()).array();
        return sign(tenant, owner, ids, header, false);
    }

    @Transactional
    public int forget(String tenant, String owner, String token) {
        if (!policy.checkListView(tenant).allowed() || !policy.checkManualForget(tenant).allowed()) {
            throw new ForbiddenOperationException("Memory management unavailable");
        }
        byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(token);
        } catch (IllegalArgumentException ex) {
            throw changed();
        }
        if (bytes.length != 60) throw changed();
        locks.acquireLock("memory_mutation", tenant, owner);
        var data = ByteBuffer.wrap(bytes);
        long expiry = data.getLong();
        int count = data.getInt(24);
        if (count <= 0 || expiry <= Instant.now().getEpochSecond()) throw changed();
        // Only an identical, previously authenticated token can match this receipt.
        String operation = "group:" + MemoryOperationLedger.computePayloadHash(tenant, owner, token);
        if (ledger.findOutcome(operation, tenant, owner).isPresent()) return count;

        var ids = unavailable(tenant, owner, true);
        if (ids.isEmpty()) throw changed();
        var current = sign(tenant, owner, ids, java.util.Arrays.copyOf(bytes, 24), true);
        if (expiry <= Instant.now().getEpochSecond() || !MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8), current.confirmation().getBytes(StandardCharsets.UTF_8))) {
            throw changed();
        }
        var params = Map.of("tenant", tenant, "owner", owner, "projects", ids);
        db.update("delete from memory_fact_vectors where tenant_id = :tenant and fact_id in "
                + "(select id from user_facts where " + SCOPE + ")", params);
        int affected = db.update("""
                update user_facts set forgotten = true, forgotten_at = current_timestamp,
                    forgotten_by = 'USER', version = version + 1, updated_at = current_timestamp
                where
                """ + SCOPE, params);
        if (affected != count) throw changed();
        ledger.recordOutcome(operation, tenant, owner, MemoryOperationLedger.OutcomeType.FORGOTTEN, null, null);
        audit.recordRequired(AuditEntry.builder(tenant, AuditAction.FACT_BATCH_FORGOTTEN, AuditResourceType.USER_FACT)
                .actorId(owner).details("{\"forgotten\":" + count + "}").build());
        return count;
    }

    private List<String> unavailable(String tenant, String owner, boolean lock) {
        if (!access.isActiveOwner(tenant, owner)) {
            throw new ForbiddenOperationException("Memory management unavailable");
        }
        List<String> ids = facts.findDistinctProjectIds(tenant, owner);
        if (ids.isEmpty()) return List.of();
        if (lock) access.lockForAccessCheck(tenant, ids);
        var grants = ids.stream().map(id -> new ProjectAccessPolicy.ProjectGrant(id, owner)).toList();
        var visible = access.filterAccessible(tenant, grants);
        return grants.stream().filter(g -> !visible.contains(g)).map(ProjectAccessPolicy.ProjectGrant::projectId).toList();
    }

    private Review sign(String tenant, String owner, List<String> projects, byte[] header, boolean lock) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(header);
            field(mac, tenant);
            field(mac, owner);
            int count = db.query("select id, project_id, version from user_facts where " + SCOPE
                    + " order by id" + (lock ? " for update" : ""),
                    Map.of("tenant", tenant, "owner", owner, "projects", projects), rows -> {
                        int size = 0;
                        while (rows.next()) {
                            field(mac, rows.getString(1));
                            field(mac, rows.getString(2));
                            field(mac, rows.getString(3));
                            size++;
                        }
                        return size;
                    });
            var bytes = ByteBuffer.allocate(60).put(header).putInt(count);
            mac.update(bytes.array(), 24, 4);
            return new Review(count, Base64.getUrlEncoder().encodeToString(bytes.put(mac.doFinal()).array()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void field(Mac mac, String value) {
        mac.update(value.getBytes(StandardCharsets.UTF_8));
        mac.update((byte) 0);
    }

    private static ConflictException changed() {
        return new ConflictException("Review unavailable memories again before forgetting them");
    }
}
