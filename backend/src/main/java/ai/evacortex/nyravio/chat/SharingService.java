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
package ai.evacortex.nyravio.chat;

import ai.evacortex.nyravio.admin.AdminConfigEncryption;
import ai.evacortex.nyravio.audit.*;
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.error.ForbiddenOperationException;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public credentials never enter managed thread entities, event payloads or audit details. */
@Service
@Transactional
public class SharingService {
    public static final int MAX_HOURS = 365 * 24;
    private static final String CLEAR = "update chat_threads set share_id=null, publication_id=null,"
            + " share_ciphertext=null, share_expires_at=null, share_expired=false ";
    private final JdbcTemplate db;
    private final SharingAudit withdrawals;
    private final AuditService audit;
    private final java.time.Clock clock;
    private final AdminConfigEncryption encryption;
    private final ProjectAccessPolicy projects;
    private final ChatProperties settings;
    private final PublicationSnapshots snapshots;
    private final ai.evacortex.nyravio.tenant.TenantBinding binding;
    private final String sharedLock;

    SharingService(JdbcTemplate db, AuditService audit, SharingAudit withdrawals,
                   org.springframework.beans.factory.ObjectProvider<java.time.Clock> clocks, AdminConfigEncryption encryption,
                   ProjectAccessPolicy projects, ChatProperties settings, PublicationSnapshots snapshots,
                   ai.evacortex.nyravio.tenant.TenantBinding binding,
                   jakarta.persistence.EntityManagerFactory factory) {
        this.withdrawals = withdrawals;
        this.clock = clocks.getIfAvailable(java.time.Clock::systemUTC);
        this.binding = binding;
        var dialect = factory.unwrap(org.hibernate.engine.spi.SessionFactoryImplementor.class)
                .getJdbcServices().getDialect();
        this.sharedLock = dialect instanceof org.hibernate.dialect.PostgreSQLDialect ? " for share" : " for update";
        this.db = db;
        this.audit = audit;
        this.encryption = encryption;
        this.projects = projects;
        this.settings = settings;
        this.snapshots = snapshots;
    }

    public record Policy(boolean shareEnabled, int defaultHours, long revision, boolean operatorEnabled) {}
    public record State(Policy policy, String status, String publicationId, String shareId,
                        Instant expiresAt, Instant serverTime, String tenantHint, PublicationSnapshots.Info snapshot) {
        @Override public String toString() { return "Publication[" + status + "]"; }
    }
    public enum Action { CREATE, UPDATE, RENEW, REISSUE }
    private record Link(String tenant, String owner, String id, String project, String publication,
                        Instant expires, String cipher, boolean expired) {
        PublicationSnapshots.Scope scope() {
            return new PublicationSnapshots.Scope(tenant, id, owner, project);
        }
        @Override public String toString() { return "Publication[" + publication + "]"; }
    }

    private static void validate(int hours) {
        if (hours < 1 || hours > MAX_HOURS) throw new IllegalArgumentException("Expected 1 to 8760 whole hours");
    }

    public Policy policy(String tenant) {
        var result = db.query("select share_enabled, share_ttl_hours, share_revision from tenants "
                + "where id=? and status='ACTIVE'" + sharedLock, (r, i) -> new Policy(r.getBoolean(1),
                        r.getInt(2), r.getLong(3), settings.shareEnabled() && encryption.isEnabled()), tenant);
        if (result.size() != 1) throw new ThreadNotFoundException();
        var value = result.getFirst();
        if (value.defaultHours() < 1 || value.defaultHours() > MAX_HOURS) throw new ThreadNotFoundException();
        return value;
    }

    public Policy configure(String tenant, String actor, boolean enabled, int hours, long revision) {
        validate(hours);
        if (db.update("update tenants set share_enabled=?,share_ttl_hours=?,share_revision=share_revision+1 "
                + "where id=? and status='ACTIVE' and share_revision=?", enabled, hours, tenant, revision) != 1)
            throw new ConflictException("Sharing settings changed. Reload before saving.");
        if (!enabled) terminate(tenant, null, null, actor);
        var change = AuditEntry.builder(tenant, AuditAction.SHARING_POLICY_CHANGED, AuditResourceType.SETTING)
                .resourceId("sharing").actorId(actor).details("{\"enabled\":" + enabled + ",\"hours\":" + hours + "}").build();
        if (enabled) audit.recordRequired(change);
        else withdrawals.withdrawal(change);
        return policy(tenant);
    }

    @org.springframework.context.event.EventListener
    public void disabled(ai.evacortex.nyravio.identity.User.Disabled disabled) {
        // Flush the owner update before scanning so a concurrent create cannot escape revocation.
        terminate(disabled.tenant(), disabled.owner(), null, null);
    }

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    public void terminate(String tenant, String owner, String project, String actor) {
        entityManager.flush();
        String where = "where tenant_id=? and publication_id is not null"
                + (owner != null ? " and owner_id=?" : "") + (project != null ? " and project_id=?" : "");
        Object[] args = owner != null && project != null ? new Object[]{tenant, owner, project}
                : owner != null ? new Object[]{tenant, owner} : project != null
                ? new Object[]{tenant, project} : new Object[]{tenant};
        var links = links(where + " order by id for update", args);
        if (links.isEmpty()) return;

        for (var link : links) {
            if (active(link, clock.instant())) event(link, AuditAction.THREAD_SHARE_DISABLED, actor, null);
        }
        db.update("delete from chat_publications where thread_id in (select id from chat_threads " + where + ")", args);
        db.update(CLEAR + where, args);
    }

    private java.util.List<Link> links(String where, Object... args) {
        return db.query("select tenant_id,owner_id,id,project_id,publication_id,share_expires_at,"
                + "share_ciphertext,share_expired from chat_threads " + where, (r, i) -> {
            Timestamp time = r.getTimestamp(6);
            return new Link(r.getString(1), r.getString(2), r.getString(3), r.getString(4),
                    r.getString(5), time == null ? null : time.toInstant(), r.getString(7), r.getBoolean(8));
        }, args);
    }

    private Link owned(String tenant, String owner, String thread) {
        return links("where tenant_id=? and owner_id=? and id=? for update", tenant, owner, thread)
                .stream().findFirst().orElseThrow(ThreadNotFoundException::new);
    }

    private boolean ownerEnabled(String tenant, String owner) {
        return db.query("select enabled from users where tenant_id=? and id=?" + sharedLock,
                (r, i) -> r.getBoolean(1), tenant, owner).equals(java.util.List.of(true));
    }

    // Lock membership before checking access. Removal waits for publication, or wins and
    // makes the membership check fail. The cleanup follows the same order.
    private void lockMembership(Link link) {
        if (link.project() != null) db.query("select user_id from project_members where project_id=? and user_id=?"
                + sharedLock, (r, i) -> r.getString(1), link.project(), link.owner());
    }

    private boolean permitted(Policy policy, Link link) {
        return policy.operatorEnabled() && policy.shareEnabled() && (link.project() == null
                || projects.canAccess(link.tenant(), link.owner(), link.project()));
    }

    private boolean active(Link link, Instant now) {
        if (link.publication() == null || link.expired() || link.expires() == null) return false;
        if (now.isBefore(link.expires())) return true;
        if (db.update("update chat_threads set share_expired=true,share_ciphertext=null where id=? "
                + "and tenant_id=? and publication_id=? and share_expired=false and share_expires_at<=?",
                link.id(), link.tenant(), link.publication(), Timestamp.from(now)) == 1) {
            snapshots.remove(link.tenant(), link.id());
            event(link, AuditAction.THREAD_SHARE_EXPIRED, null, null);
        }
        return false;
    }

    private void event(Link link, AuditAction action, String actor, String address) {
        var entry = AuditEntry.builder(link.tenant(), action, AuditResourceType.THREAD)
                .resourceId(link.id()).actorId(actor).sourceAddress(address)
                .details("{\"publicationId\":\"" + UUID.fromString(link.publication()) + "\"}").build();
        switch (action) {
            case THREAD_SHARE_REVOKED, THREAD_SHARE_DISABLED, THREAD_SHARE_EXPIRED -> withdrawals.withdrawal(entry);
            default -> audit.recordRequired(entry);
        }
    }

    private String credential(Link link) {
        if (!encryption.isEncrypted(link.cipher())) throw new ThreadNotFoundException();
        return UUID.fromString(encryption.decrypt(link.cipher())).toString();
    }

    public State state(String tenant, String owner, String thread) {
        var policy = policy(tenant);
        if (!ownerEnabled(tenant, owner)) throw new ThreadNotFoundException();
        var link = owned(tenant, owner, thread);
        var now = clock.instant();
        boolean active = active(link, now);
        boolean allowed = permitted(policy, link);
        String status = !allowed ? "disabled" : link.publication() == null ? "none" : active ? "active" : "expired";
        String key = allowed && active ? credential(link) : null;
        return new State(policy, status, link.publication(), key, link.expires(), now, binding.singleTenant() ? null : tenant,
                active ? snapshots.info(tenant, thread) : null);
    }

    public State change(String tenant, String owner, String thread, Action action, Integer requested,
                        String expected, Long revision) {
        return change(tenant, owner, thread, action, requested, expected, revision, false);
    }

    public State change(String tenant, String owner, String thread, Action action, Integer requested,
                        String expected, Long revision, boolean includeCanvas) {
        return change(tenant, owner, thread, action, requested, expected, revision, includeCanvas, null);
    }

    private Link authorized(String tenant, String owner, String thread, Policy policy, Long revision) {
        if (!ownerEnabled(tenant, owner)) throw new ThreadNotFoundException();
        var candidate = links("where tenant_id=? and owner_id=? and id=?", tenant, owner, thread)
                .stream().findFirst().orElseThrow(ThreadNotFoundException::new);
        lockMembership(candidate);
        var old = owned(tenant, owner, thread);
        if (!java.util.Objects.equals(candidate.project(), old.project())) throw new ThreadNotFoundException();
        if (!permitted(policy, old)) throw new ForbiddenOperationException("Sharing is disabled");
        if (revision != null && policy.revision() != revision)
            throw new ConflictException("Sharing policy changed");
        return old;
    }

    public PublicationSnapshots.Review review(String tenant, String owner, String thread,
                                              String expected, long revision, boolean canvas) {
        return review(tenant, owner, thread, expected, revision, canvas, null);
    }

    public PublicationSnapshots.Review review(String tenant, String owner, String thread,
                                              String expected, long revision, boolean canvas, Integer hours) {
        boolean create = expected == null;
        if (hours != null) {
            if (!create) throw new IllegalArgumentException("Updates preserve the expiry");
            validate(hours);
        }
        var policy = policy(tenant);
        var link = authorized(tenant, owner, thread, policy, revision);
        boolean live = active(link, clock.instant());
        if (create ? live : !live || !link.publication().equals(expected))
            throw new ConflictException("Publication changed or expired");
        return review(link, create ? Action.CREATE : Action.UPDATE, policy, hours, canvas,
                snapshots.prepare(link.scope(), canvas));
    }

    private PublicationSnapshots.Review review(Link link, Action action, Policy policy, Integer hours,
                                               boolean canvas, PublicationSnapshots.Candidate candidate) {
        return snapshots.review(link.scope(), candidate, new PublicationSnapshots.ReviewTerms(
                action, link.publication(), policy, link.expires(), hours, canvas));
    }

    public State change(String tenant, String owner, String thread, Action action, Integer requested,
                        String expected, Long revision, boolean includeCanvas, String confirmation) {
        if (requested != null) validate(requested);
        var policy = policy(tenant);
        var old = authorized(tenant, owner, thread, policy, revision);
        if ((action == Action.UPDATE || action == Action.REISSUE) && requested != null
                || (action == Action.RENEW || action == Action.REISSUE) && includeCanvas
                || action != Action.UPDATE && action != Action.CREATE && confirmation != null || action == Action.CREATE && expected != null)
            throw new IllegalArgumentException("Incompatible publication parameters");
        var now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        boolean live = active(old, now);
        if (action == Action.CREATE ? live : !live || !old.publication().equals(expected))
            throw new ConflictException("Publication changed or expired");
        if (action == Action.CREATE || action == Action.UPDATE) {
            if (revision == null || confirmation == null || !confirmation.matches("[a-f0-9]{64}"))
                throw new ConflictException("Review the snapshot before publishing");
            var candidate = snapshots.prepare(old.scope(), includeCanvas);
            var reviewed = review(old, action, policy, requested, includeCanvas, candidate);
            if (!MessageDigest.isEqual(reviewed.confirmation().getBytes(StandardCharsets.US_ASCII),
                    confirmation.getBytes(StandardCharsets.US_ASCII))
                    || action == Action.UPDATE && !clock.instant().isBefore(old.expires()))
                throw new ConflictException("Publication changed. Review the snapshot again");
            // Consume creation approvals even if the link is subsequently revoked.
            if (action == Action.CREATE) {
                var modified = now.isAfter(candidate.modified()) ? now : candidate.modified().plusNanos(1000);
                db.update("update chat_threads set updated_at=? where tenant_id=? and id=?",
                        Timestamp.from(modified), tenant, thread);
            }
            snapshots.save(tenant, thread, includeCanvas, now, candidate);
            if (action == Action.UPDATE) {
                event(old, AuditAction.THREAD_SHARE_UPDATED, owner, null);
                return state(tenant, owner, thread);
            }
        }
        int hours = requested == null ? policy.defaultHours() : requested;
        boolean renew = action == Action.RENEW;
        Instant expires = action == Action.REISSUE ? old.expires()
                : (renew ? old.expires() : now).plus(Duration.ofHours(hours));
        if (expires.isAfter(now.plus(Duration.ofHours(MAX_HOURS))))
            throw new IllegalArgumentException("Remaining lifetime cannot exceed 365 days");
        String key = renew ? credential(old) : UUID.randomUUID().toString();
        String publication = renew ? old.publication() : UUID.randomUUID().toString();
        if (renew) {
            db.update("update chat_threads set share_expires_at=? where tenant_id=? and id=?",
                    Timestamp.from(expires), tenant, thread);
        } else db.update("update chat_threads set share_id=?,publication_id=?,share_ciphertext=?,"
                + "share_expires_at=?,share_expired=false where tenant_id=? and id=?",
                digest(key), publication, encryption.encrypt(key), Timestamp.from(expires), tenant, thread);
        if (action == Action.REISSUE) event(old, AuditAction.THREAD_SHARE_REVOKED, owner, null);
        var issued = new Link(tenant, owner, thread, old.project(), publication, expires, null, false);
        if (action == Action.REISSUE) {
            audit.recordRequired(AuditEntry.builder(tenant, AuditAction.THREAD_SHARE_REISSUED, AuditResourceType.THREAD)
                    .actorId(owner).resourceId(thread).details("{\"publicationId\":\"" + publication
                            + "\",\"previousPublicationId\":\"" + UUID.fromString(old.publication()) + "\"}").build());
        } else event(issued, switch (action) {
            case UPDATE -> throw new IllegalStateException();
            case CREATE -> AuditAction.THREAD_SHARED;
            case RENEW -> AuditAction.THREAD_SHARE_RENEWED;
            case REISSUE -> AuditAction.THREAD_SHARE_REISSUED;
        }, owner, null);
        return new State(policy, "active", publication, key, expires, now, binding.singleTenant() ? null : tenant,
                snapshots.info(tenant, thread));
    }

    public void revokeBatch(String tenant, String owner, java.util.List<String> ids) {
        if (ids.isEmpty()) return;
        var params = new java.util.ArrayList<Object>(java.util.List.of(tenant, owner));
        params.addAll(ids);
        String where = "where tenant_id=? and owner_id=? and id in ("
                + String.join(",", java.util.Collections.nCopies(ids.size(), "?")) + ") order by id for update";
        for (var link : links(where, params.toArray())) {
            if (active(link, clock.instant())) event(link, AuditAction.THREAD_SHARE_REVOKED, owner, null);
        }
    }

    public void revoke(String tenant, String owner, String thread) {
        var old = owned(tenant, owner, thread);
        if (old.publication() == null) return;
        if (active(old, clock.instant())) event(old, AuditAction.THREAD_SHARE_REVOKED, owner, null);
        snapshots.remove(tenant, thread);
        db.update(CLEAR + "where tenant_id=? and id=?", tenant, thread);
    }

    @Transactional(noRollbackFor = ThreadNotFoundException.class)
    <T> T read(String key, String address, java.util.function.Function<PublicationSnapshots.Published, T> projection) {
        if (key == null || !key.matches("[a-f0-9-]{36}")) throw new ThreadNotFoundException();
        var link = links("where share_id=?", digest(key)).stream().findFirst().orElseThrow(ThreadNotFoundException::new);
        String tenant = link.tenant();
        if (TenantContext.get() != null && !tenant.equals(TenantContext.get())) throw new ThreadNotFoundException();
        TenantContext.set(tenant);
        var policy = policy(tenant);
        lockMembership(link);
        if (!ownerEnabled(tenant, link.owner()) || !permitted(policy, link) || !active(link, clock.instant()))
            throw new ThreadNotFoundException();
        var current = links("where tenant_id=? and id=? and share_id=?" + sharedLock, tenant, link.id(), digest(key))
                .stream().findFirst().orElseThrow(ThreadNotFoundException::new);
        if (!java.util.Objects.equals(current.project(), link.project()) || current.expired()
                || !clock.instant().isBefore(current.expires())) throw new ThreadNotFoundException();
        var result = projection.apply(snapshots.load(current.scope(), current.expires()));
        if (!clock.instant().isBefore(current.expires())) throw new ThreadNotFoundException();
        event(current, AuditAction.THREAD_SHARE_READ, null, address);
        return result;
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
