/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Collection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable approval CAS and append-only decision journal, shared across replicas. */
@Service
public class DurableToolApprovals {
    public record Row(String id, String tenant, String user, String conversation,
                      String tool, boolean personal, String state, Instant expires,
                      String connectionFingerprint) {
        ApprovalDecision decision() {
            return switch (state) {
                case "APPROVED" -> ApprovalDecision.APPROVED;
                case "REJECTED" -> ApprovalDecision.REJECTED;
                case "EXPIRED" -> ApprovalDecision.EXPIRED;
                case "CANCELLED" -> ApprovalDecision.CANCELLED;
                default -> null;
            };
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public DurableToolApprovals(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void create(String id, ApprovalRequest req, Instant deadline) {
        tx.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO tool_approval_requests "
                            + "(id, tenant_id, user_id, conversation_id, tool_name, personal, "
                            + "status, expires_at, created_at, connection_fingerprint) "
                            + "VALUES (?,?,?,?,?,?,'PENDING',?,?,?)",
                    id, req.tenantId(), req.userId(), req.conversationId(),
                    req.qualifiedToolName(), req.personal(),
                    Timestamp.from(deadline), Timestamp.from(Instant.now()),
                    req.connectionFingerprint());
            event(id, req.tenantId(), req.userId(), "PENDING");
        });
    }

    public Row decide(String id, String tenant, String user, ApprovalDecision decision) {
        Objects.requireNonNull(tenant, "Tenant must not be null");
        if (decision == null || decision == ApprovalDecision.EXPIRED) {
            throw new IllegalArgumentException("Invalid approval decision");
        }
        return tx.execute(status -> {
            Row row = get(id, true);
            if (row == null) throw new IllegalArgumentException("Approval not found");
            if (!row.user().equals(user) || !row.tenant().equals(tenant)) {
                throw new IllegalStateException("Caller does not own approval");
            }
            if (decision == ApprovalDecision.CANCELLED && "CANCELLED".equals(row.state())) {
                return row;
            }
            if (!"PENDING".equals(row.state())) {
                throw new IllegalArgumentException("Approval already resolved");
            }
            int count = jdbc.update("UPDATE tool_approval_requests "
                            + "SET status=?, decided_at=? WHERE id=? AND status='PENDING' "
                            + "AND expires_at>?",
                    decision.name(), Timestamp.from(Instant.now()), id,
                    Timestamp.from(Instant.now()));
            if (count != 1) throw new IllegalArgumentException("Approval expired or resolved");
            event(id, row.tenant(), row.user(), decision.name());
            return row;
        });
    }

    public void cancel(String id) {
        tx.executeWithoutResult(status -> {
            Row row = get(id);
            if (row == null) return;
            int count = jdbc.update("UPDATE tool_approval_requests SET "
                            + "status='CANCELLED', decided_at=? "
                            + "WHERE id=? AND status='PENDING'",
                    Timestamp.from(Instant.now()), id);
            if (count == 1) event(id, row.tenant(), row.user(), "CANCELLED");
        });
    }

    public Row get(String id) {
        return get(id, false);
    }

    private Row get(String id, boolean lock) {
        List<Row> rows = jdbc.query(
                "SELECT id,tenant_id,user_id,conversation_id,tool_name,personal,status,"
                        + "expires_at,connection_fingerprint "
                        + "FROM tool_approval_requests WHERE id=?" + (lock ? " FOR UPDATE" : ""),
                (rs, i) -> {
                    java.sql.Timestamp ts = rs.getTimestamp(8);
                    return new Row(rs.getString(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getBoolean(6),
                            rs.getString(7), ts != null ? ts.toInstant() : Instant.EPOCH,
                            rs.getString(9));
                }, id);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /**
     * One bounded database query per batch instead of one query per
     * pending approval every polling tick on each application replica.
     */
    public Map<String, ApprovalDecision> resolved(Collection<String> approvalIds) {
        if (approvalIds == null || approvalIds.isEmpty()) {
            return Map.of();
        }
        List<String> ids = new ArrayList<>(approvalIds);
        Map<String, ApprovalDecision> resolved = new HashMap<>();
        for (int offset = 0; offset < ids.size(); offset += 250) {
            List<String> batch = ids.subList(offset, Math.min(offset + 250, ids.size()));
            String placeholders = String.join(",", Collections.nCopies(batch.size(), "?"));
            jdbc.query("SELECT id, status FROM tool_approval_requests "
                            + "WHERE id IN (" + placeholders + ") AND status <> 'PENDING'",
                    rs -> {
                        String state = rs.getString(2);
                        ApprovalDecision value = switch (state) {
                            case "APPROVED" -> ApprovalDecision.APPROVED;
                            case "REJECTED" -> ApprovalDecision.REJECTED;
                            case "EXPIRED" -> ApprovalDecision.EXPIRED;
                            default -> ApprovalDecision.CANCELLED;
                        };
                        resolved.put(rs.getString(1), value);
                    }, batch.toArray());
        }
        return resolved;
    }

    /** Returns all pending approval rows (for startup rebuild). */
    public List<Row> findAllPending() {
        return jdbc.query(
                "SELECT id,tenant_id,user_id,conversation_id,tool_name,personal,status,"
                        + "expires_at,connection_fingerprint "
                        + "FROM tool_approval_requests WHERE status='PENDING' "
                        + "AND expires_at>?",
                (rs, i) -> {
                    java.sql.Timestamp ts = rs.getTimestamp(8);
                    return new Row(rs.getString(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getBoolean(6),
                            rs.getString(7), ts != null ? ts.toInstant() : Instant.EPOCH,
                            rs.getString(9));
                }, Timestamp.from(Instant.now()));
    }

    public List<String> pendingForConversation(String conversationId) {
        return jdbc.queryForList("SELECT id FROM tool_approval_requests "
                        + "WHERE conversation_id=? AND status='PENDING'",
                String.class, conversationId);
    }

    public void expire() {
        tx.executeWithoutResult(status -> {
            List<String> expired = jdbc.queryForList(
                    "SELECT id FROM tool_approval_requests WHERE status='PENDING' "
                            + "AND expires_at<=?",
                    String.class, Timestamp.from(Instant.now()));
            for (String id : expired) {
                Row row = get(id);
                if (row == null) continue;
                int count = jdbc.update("UPDATE tool_approval_requests "
                                + "SET status='EXPIRED', decided_at=? "
                                + "WHERE id=? AND status='PENDING'",
                        Timestamp.from(Instant.now()), id);
                if (count == 1) event(id, row.tenant(), row.user(), "EXPIRED");
            }
        });
    }

    private void event(String id, String tenant, String user, String state) {
        jdbc.update("INSERT INTO tool_approval_events "
                        + "(id, approval_id, tenant_id, user_id, state, recorded_at) "
                        + "VALUES (?,?,?,?,?,?)",
                UUID.randomUUID().toString(), id, tenant, user, state,
                Timestamp.from(Instant.now()));
    }
}
