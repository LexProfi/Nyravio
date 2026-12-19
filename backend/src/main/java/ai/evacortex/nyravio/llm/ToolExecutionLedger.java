/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.llm;

import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Database-backed at-most-once dispatch ledger. The unique primary key
 * coordinates concurrent replicas and survives restart and SSE replay.
 *
 * A network action that has entered STARTED is never automatically retried,
 * because a timeout cannot prove that the remote side effect did not occur.
 * No user arguments or secrets are persisted: only a SHA-256 fingerprint.
 */
@Service
public class ToolExecutionLedger {
    private static final Logger log = LoggerFactory.getLogger(ToolExecutionLedger.class);
    private static final ObjectMapper FINGERPRINT_MAPPER = new ObjectMapper();

    public enum State {
        RESERVED, STARTED, SUCCEEDED, FAILED, DENIED, CANCELLED, UNKNOWN
    }

    public record Reservation(String id, boolean created, State state) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private TenantRepository tenants;

    @Autowired
    public ToolExecutionLedger(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Autowired
    void configureTenants(TenantRepository tenants) {
        this.tenants = tenants;
    }

    public Reservation reserve(ToolDispatchContext context, AccumulatedToolCall call) {
        Objects.requireNonNull(context);
        Objects.requireNonNull(call);
        String executionId = context.executionId();
        if (executionId == null || executionId.isBlank()
                || context.userId() == null || context.userId().isBlank()
                || call.toolCallId() == null || call.toolCallId().isBlank()) {
            throw new IllegalArgumentException("Verified execution, user and tool-call IDs required");
        }
        String id = sha256(context.tenantId(), context.userId(),
                executionId, call.toolCallId());
        String payloadHash = sha256(call.name(), canonicalArgs(call.arguments()));
        try {
            transactions.executeWithoutResult(status -> {
                Instant now = Instant.now();
                jdbc.update("INSERT INTO tool_execution_ledger "
                        + "(id, tenant_id, actor_id, execution_id, tool_call_id, "
                        + "tool_name, payload_hash, state, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, 'RESERVED', ?, ?)",
                        id, context.tenantId(), context.userId(),
                        executionId, call.toolCallId(), call.name(),
                        payloadHash, Timestamp.from(now), Timestamp.from(now));
                recordEvent(context, call, id, State.RESERVED, "RESERVED");
            });
            return new Reservation(id, true, State.RESERVED);
        } catch (DataIntegrityViolationException collision) {
            // A duplicate may reuse the original tool-call ID OR issue a new
            // ID with identical command arguments (common after ambiguous
            // timeouts). Reject both without dispatching another side effect.
            List<String[]> existing = jdbc.query(
                    "SELECT id, payload_hash, state, tool_name FROM tool_execution_ledger "
                            + "WHERE tenant_id = ? AND actor_id = ? "
                            + "AND (id = ? OR (execution_id = ? AND tool_name = ? "
                            + "AND payload_hash = ?))",
                    (rs, row) -> new String[] {
                            rs.getString(1), rs.getString(2),
                            rs.getString(3), rs.getString(4)
                    }, context.tenantId(), context.userId(), id,
                    executionId, call.name(), payloadHash);
            if (existing.size() != 1) {
                throw new IllegalStateException("Tool execution reservation collision", collision);
            }
            String[] row = existing.getFirst();
            if (!payloadHash.equals(row[1]) || !call.name().equals(row[3])) {
                throw new SecurityException("Tool execution ID reused with different payload");
            }
            // Never invoke the remote tool again even if the first attempt
            // completed. Only callers with an explicit reconciliation flow
            // may deal with UNKNOWN.
            return new Reservation(row[0], false, State.valueOf(row[2]));
        }
    }

    public boolean markStarted(ToolDispatchContext context, AccumulatedToolCall call,
                               Reservation reservation) {
        return transition(context, call, reservation.id(), State.STARTED, "DISPATCH",
                State.RESERVED);
    }

    /**
     * Returns true only if the durable STARTED -> SUCCEEDED CAS committed.
     * A cancellation can transition the same row to UNKNOWN first; callers
     * must never emit a tool success when this transition loses that race.
     */
    public boolean markSucceeded(ToolDispatchContext context, AccumulatedToolCall call,
                                 Reservation reservation) {
        return transition(context, call, reservation.id(), State.SUCCEEDED, "RESULT",
                State.STARTED);
    }

    public void markFailed(ToolDispatchContext context, AccumulatedToolCall call,
                           Reservation reservation) {
        // A server returned an explicit protocol-level error. If the caller
        // cannot establish whether it executed the side effect, use UNKNOWN.
        transition(context, call, reservation.id(), State.FAILED, "REMOTE_ERROR",
                State.STARTED);
    }

    public boolean markUnknown(ToolDispatchContext context, AccumulatedToolCall call,
                               Reservation reservation) {
        return transition(context, call, reservation.id(), State.UNKNOWN, "UNDETERMINED",
                State.STARTED);
    }

    public void markCancelledBeforeDispatch(ToolDispatchContext context,
                                             AccumulatedToolCall call,
                                             Reservation reservation) {
        transition(context, call, reservation.id(), State.CANCELLED,
                "CANCELLED_BEFORE_DISPATCH", State.RESERVED);
    }

    public boolean markDeniedBeforeDispatch(ToolDispatchContext context,
                                            AccumulatedToolCall call,
                                            Reservation reservation) {
        return transition(context, call, reservation.id(), State.DENIED,
                "DENIED_BEFORE_DISPATCH", State.RESERVED);
    }

    public boolean markDenied(ToolDispatchContext context,
                              AccumulatedToolCall call,
                              Reservation reservation) {
        return transition(context, call, reservation.id(), State.DENIED,
                "AUTHORIZATION_DENIED", State.STARTED);
    }

    public boolean markFailedBeforeDispatch(ToolDispatchContext context,
                                            AccumulatedToolCall call,
                                            Reservation reservation) {
        return transition(context, call, reservation.id(), State.FAILED,
                "FAILED_BEFORE_DISPATCH", State.RESERVED);
    }

    public void recordDenied(ToolDispatchContext context, AccumulatedToolCall call,
                             String reasonCode) {
        transactions.executeWithoutResult(status -> recordEvent(context, call,
                null, State.DENIED, reasonCode));
    }

    /**
     * Append-only audit for every dispatch outcome, including policy denials,
     * non-mutating tool calls and approval checkpoints. No raw arguments,
     * secrets, URLs or provider diagnostics are stored.
     */
    public void recordOutcome(ToolDispatchContext context,
                              AccumulatedToolCall call,
                              State outcome, String reasonCode) {
        if (outcome == null || reasonCode == null
                || !reasonCode.matches("[A-Z_]{1,48}")) {
            throw new IllegalArgumentException("Invalid tool audit outcome");
        }
        transactions.executeWithoutResult(status -> recordEvent(context, call,
                null, outcome, reasonCode));
    }

    public void recordApproval(ToolDispatchContext context, AccumulatedToolCall call,
                               String decision) {
        transactions.executeWithoutResult(status -> recordEvent(context, call,
                null, State.RESERVED, decision));
    }

    public State currentState(String executionId) {
        return State.valueOf(jdbc.queryForObject(
                "SELECT state FROM tool_execution_ledger WHERE id = ?",
                String.class, executionId));
    }

    /**
     * Read the confirmed reservation state with tenant and user identity
     * verification. Returns empty when the reservation does not exist or
     * does not belong to the given tenant/user pair.
     */
    public java.util.Optional<State> confirmedState(
            String id, ToolDispatchContext context) {
        List<String> rows = jdbc.query(
                "SELECT state FROM tool_execution_ledger "
                        + "WHERE id = ? AND tenant_id = ? AND actor_id = ?",
                (rs, row) -> rs.getString(1),
                id, context.tenantId(), context.userId());
        if (rows.size() != 1) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(State.valueOf(rows.getFirst()));
    }

    private boolean transition(ToolDispatchContext context, AccumulatedToolCall call,
                               String id, State next, String event, State prior) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            Instant now = Instant.now();
            int changed = jdbc.update(
                    "UPDATE tool_execution_ledger SET state = ?, updated_at = ?, "
                            + "started_at = CASE WHEN ? = 'STARTED' THEN ? ELSE started_at END, "
                            + "finished_at = CASE WHEN ? IN ('STARTED','RESERVED') "
                            + "THEN finished_at ELSE ? END "
                            + "WHERE id = ? AND tenant_id = ? AND actor_id = ? AND state = ?",
                    next.name(), Timestamp.from(now), next.name(), Timestamp.from(now),
                    next.name(), Timestamp.from(now), id, context.tenantId(),
                    context.userId(), prior.name());
            if (changed == 1) {
                recordEvent(context, call, id, next, event);
            }
            return changed == 1;
        }));
    }

    private void recordEvent(ToolDispatchContext context, AccumulatedToolCall call,
                             String executionId, State outcome, String eventType) {
        jdbc.update("INSERT INTO tool_execution_events "
                        + "(id, tenant_id, actor_id, execution_id, tool_call_id, "
                        + "tool_name, outcome, event_type, recorded_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), context.tenantId(), context.userId(),
                executionId, call.toolCallId(), call.name(),
                outcome.name(), eventType, Timestamp.from(Instant.now()));
    }

    /**
     * JSON object ordering and insignificant whitespace must not turn one
     * tool action into multiple fingerprint identities. Array order remains
     * significant; malformed JSON stays stable as an exact raw string.
     */
    static String canonicalArgs(String raw) {
        if (raw == null || raw.isBlank()) return "{}";
        try {
            JsonNode value = FINGERPRINT_MAPPER.readTree(raw);
            if (value == null) return raw;
            return canonicalNode(value);
        } catch (RuntimeException notJson) {
            return raw;
        }
    }

    private static String canonicalNode(JsonNode value) {
        if (value.isObject()) {
            Map<String, String> sorted = new TreeMap<>();
            for (var entry : value.properties()) {
                sorted.put(entry.getKey(), canonicalNode(entry.getValue()));
            }
            StringBuilder builder = new StringBuilder("{");
            for (var entry : sorted.entrySet()) {
                if (builder.length() > 1) builder.append(',');
                builder.append(FINGERPRINT_MAPPER.writeValueAsString(entry.getKey()))
                        .append(':').append(entry.getValue());
            }
            return builder.append('}').toString();
        }
        if (value.isArray()) {
            StringBuilder builder = new StringBuilder("[");
            for (JsonNode item : value) {
                if (builder.length() > 1) builder.append(',');
                builder.append(canonicalNode(item));
            }
            return builder.append(']').toString();
        }
        return value.toString();
    }

    /**
     * Computes the deterministic reservation identity for a tool dispatch.
     * Callers that need to correlate domain-level operations with the
     * ledger entry can use this to derive the same identity.
     */
    public static String computeReservationId(String tenantId, String userId,
                                               String executionId, String toolCallId) {
        return sha256(tenantId, userId, executionId, toolCallId);
    }

    static String sha256(String... values) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String value : values) {
                digest.update((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @Scheduled(fixedDelay = 60_000)
    public void reconcileOrphanedExecutions() {
        if (tenants == null) {
            reconcileCurrentTenant();
            return;
        }
        for (String tenantId : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
            TenantContext.set(tenantId);
            try {
                reconcileCurrentTenant();
            } finally {
                TenantContext.clear();
            }
        }
    }

    private void reconcileCurrentTenant() {
        // STARTED actions remain UNKNOWN, never retryable. RESERVED actions
        // never crossed the start checkpoint and may safely be cancelled.
        Instant cutoff = Instant.now().minusSeconds(600);
        for (String[] row : jdbc.query(
                "SELECT id, state, tenant_id, actor_id, tool_call_id, tool_name "
                        + "FROM tool_execution_ledger WHERE updated_at < ? "
                        + "AND state IN ('RESERVED','STARTED') LIMIT 500",
                (rs, i) -> new String[] {rs.getString(1), rs.getString(2),
                        rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6)}, Timestamp.from(cutoff))) {
            try {
                transactions.executeWithoutResult(status -> {
                    String next = "STARTED".equals(row[1]) ? "UNKNOWN" : "CANCELLED";
                    int changed = jdbc.update(
                            "UPDATE tool_execution_ledger SET state = ?, updated_at = ?, "
                                    + "finished_at = ? WHERE id = ? AND state = ?",
                            next, Timestamp.from(Instant.now()), Timestamp.from(Instant.now()),
                            row[0], row[1]);
                    if (changed == 1) {
                        jdbc.update("INSERT INTO tool_execution_events "
                                        + "(id, tenant_id, actor_id, execution_id, "
                                        + "tool_call_id, tool_name, outcome, event_type, recorded_at) "
                                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                                UUID.randomUUID().toString(), row[2], row[3],
                                row[0], row[4], row[5], next,
                                "RECOVERY", Timestamp.from(Instant.now()));
                    }
                });
            } catch (RuntimeException problem) {
                log.error("MCP orphaned execution reconciliation failed");
            }
        }
    }
}
