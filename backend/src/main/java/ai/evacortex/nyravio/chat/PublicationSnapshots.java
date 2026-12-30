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

import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.identity.IdentityProperties;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** One replaceable, bounded public projection per thread. Capture the branch, reactions
 * and anchored Canvas versions in one statement so they share one database snapshot. */
@Component
public final class PublicationSnapshots {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    private final PublicationAccess documents;
    private final SecretKeySpec signingKey;

    PublicationSnapshots(JdbcTemplate db, ObjectMapper mapper, PublicationAccess documents,
                         IdentityProperties properties, SecretResolutionService secrets) {
        this.documents = documents;
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secrets.resolve(properties.signingSecret())
                    .getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            signingKey = new SecretKeySpec(mac.doFinal("nyravio/publication-review/v1"
                    .getBytes(StandardCharsets.UTF_8)), "HmacSHA256");
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
        this.db = db;
        this.mapper = mapper;
    }

    public record Info(Instant capturedAt, boolean includeCanvas) {}
    record Scope(String tenant, String thread, String owner, String project) {}
    record Payload(String title, Instant createdAt, List<SharedMessageResponse> messages,
                   List<String> ids, List<Integer> edits, List<String> versions,
                   List<PublicationAccess.Document> documents, String project, String snapshotRevision) {
        Payload published() {
            return new Payload(title, createdAt, messages, ids, edits, versions, documents, project,
                    java.util.UUID.randomUUID().toString());
        }
    }
    record Candidate(Payload data, String head, Instant modified) {}
    record ReviewTerms(SharingService.Action action, String publication, SharingService.Policy policy,
                       Instant expires, Integer hours, boolean canvas) {}
    public record Change(String status, SharedMessageResponse before, SharedMessageResponse after) {}
    public record Review(String confirmation, String previousTitle, String title, List<Change> changes) {
        @Override public String toString() { return "Snapshot review"; }
    }
    record Published(SharedThreadResponse thread, List<SharedMessageResponse> messages) {}

    Info info(String tenant, String thread) {
        return db.query("select captured_at,include_canvas from chat_publications where tenant_id=? and thread_id=?",
                (r, i) -> new Info(r.getTimestamp(1).toInstant(), r.getBoolean(2)), tenant, thread)
                .stream().findFirst().orElseThrow(ThreadNotFoundException::new);
    }

    private Payload stored(Scope scope) {
        var data = db.query("select payload from chat_publications where tenant_id=? and thread_id=?",
                (r, i) -> mapper.readValue(r.getString(1), Payload.class), scope.tenant(), scope.thread())
                .stream().findFirst().orElseThrow(ThreadNotFoundException::new);
        if (data.ids() == null || !Objects.equals(scope.project(), data.project())
                || !present(scope, "chat_messages", data.ids()) || !present(scope, "artifacts", data.versions()))
            throw new ThreadNotFoundException();
        checkDocuments(scope, data.documents());
        return data;
    }

    private boolean present(Scope scope, String table, List<String> ids) {
        if (ids.isEmpty()) return true;
        var params = new ArrayList<>(List.of(scope.tenant(), scope.thread()));
        params.addAll(ids);
        String markers = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        return db.queryForObject("select count(*) from " + table
                + " where tenant_id=? and thread_id=? and id in (" + markers + ")",
                Integer.class, params.toArray()) == ids.size();
    }

    private void checkDocuments(Scope scope, List<PublicationAccess.Document> refs) {
        if (!refs.isEmpty() && !documents.permitted(scope.tenant(), scope.owner(), scope.project(), refs))
            throw new ThreadNotFoundException();
    }

    Published load(Scope scope, Instant expiry) {
        var data = stored(scope);
        var info = info(scope.tenant(), scope.thread());
        var messages = data.messages().stream().map(SharedMessageResponse::filtered)
                .filter(m -> !m.content().isBlank() || !m.canvases().isEmpty()).toList();
        return new Published(new SharedThreadResponse(SharedMessageResponse.publicText(data.title()), expiry,
                data.createdAt(), info.capturedAt(),
                Objects.requireNonNullElse(data.snapshotRevision(), "legacy")), messages);
    }

    Review review(Scope scope, Candidate candidate, ReviewTerms terms) {
        var prior = terms.action() == SharingService.Action.UPDATE ? stored(scope) : null;
        var proposed = candidate.data();
        var old = new LinkedHashMap<String, SharedMessageResponse>();
        if (prior != null) {
            for (int i = 0; i < prior.ids().size(); i++)
                old.put(prior.ids().get(i), prior.messages().get(i).filtered());
        }
        var changes = new ArrayList<Change>();
        for (int i = 0; i < proposed.ids().size(); i++) {
            var before = old.remove(proposed.ids().get(i));
            var after = proposed.messages().get(i);
            changes.add(new Change(before == null ? "Added" : before.equals(after) ? "Unchanged" : "Changed",
                    before, after));
        }
        old.values().forEach(m -> changes.add(new Change("Removed", m, null)));
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(signingKey);
            mac.update(mapper.writeValueAsBytes(List.of(scope, terms)));
            if (prior != null) mac.update(mapper.writeValueAsBytes(prior));
            String signature = HexFormat.of().formatHex(mac.doFinal(mapper.writeValueAsBytes(candidate)));
            return new Review(signature, prior == null ? null : SharedMessageResponse.publicText(prior.title()),
                    proposed.title(), changes);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    void remove(String tenant, String thread) {
        db.update("delete from chat_publications where tenant_id=? and thread_id=?", tenant, thread);
    }

    private static final String CAPTURE = """
            with visible as (
                select id, role, content, created_at, finish_reason, edit_count, metadata from chat_messages
                where thread_id=? and tenant_id=? and truncated=false and role in ('USER','ASSISTANT')
                order by created_at,id limit 501
            ), versions as (
                select a.id,a.message_id,a.title,a.content,a.version,
                       row_number() over(partition by a.artifact_id order by a.version desc) as ranking
                from artifacts a join visible m on m.id=a.message_id
                where a.thread_id=? and a.tenant_id=? and ?=true and m.role='ASSISTANT'
                and a.model_identifier<>concat('inline-',a.artifact_id)
            ), parts as (
                select 0 kind,id mid,role label,content body,created_at,finish_reason,edit_count ver,id ref,metadata from visible
                union all
                select 1,m.id,r.emoji,null,m.created_at,null,0,null,null from message_reactions r
                    join visible m on m.id=r.message_id where r.tenant_id=?
                union all
                select 2,m.id,a.title,a.content,m.created_at,null,a.version,a.id,null from versions a
                    join visible m on m.id=a.message_id where a.ranking=1
                order by created_at,mid,kind,label limit 5501
            )
            select kind,label,created_at,finish_reason,ver,
                   case when sum(char_length(coalesce(body,''))) over() <= 2097152 then coalesce(body,'') end,mid,ref,
                   case when metadata like '%"privateReferences"%' then metadata end
            from parts order by created_at,mid,kind,label
            """;

    private static IllegalArgumentException tooLarge() {
        return new IllegalArgumentException("Publication exceeds snapshot limits");
    }

    Candidate prepare(Scope scope, boolean canvas) {
        String tenant = scope.tenant();
        String thread = scope.thread();
        if (Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from chat_turn_requests where tenant_id=? and thread_id=? and status='IN_PROGRESS')
                or exists(select 1 from agent_tasks where tenant_id=? and thread_id=?
                    and state in ('QUEUED','RUNNING','WAITING_FOR_APPROVAL'))
                or exists(select 1 from chat_messages where tenant_id=? and thread_id=? and active_generation=true)
                """, Boolean.class, tenant, thread, tenant, thread, tenant, thread)))
            throw new ConflictException("Wait for generation to finish before sharing");
        var ids = new ArrayList<String>();
        var edits = new ArrayList<Integer>();
        var versions = new ArrayList<String>();
        var sources = new ArrayList<PublicationAccess.Document>();
        var messages = new ArrayList<SharedMessageResponse>();
        db.query(CAPTURE, rs -> {
            int rows = 0;
            int canvases = 0;
            while (rs.next()) {
                String body = SharedMessageResponse.publicText(rs.getString(6));
                if (++rows > 5500 || body == null) throw tooLarge();
                String label = SharedMessageResponse.publicText(rs.getString(2));
                switch (rs.getInt(1)) {
                    case 0 -> {
                        if (messages.size() >= 500) throw tooLarge();
                        ids.add(rs.getString(7));
                        edits.add(rs.getInt(5));
                        if (rs.getString(9) != null) {
                            sources.addAll(documents.dependencies(rs.getString(9), scope.project()));
                            if (sources.size() > 500) throw tooLarge();
                        }
                        messages.add(new SharedMessageResponse(MessageRole.valueOf(label), body,
                                "partial".equals(rs.getString(4)) ? "partial" : null, rs.getTimestamp(3).toInstant(),
                                new ArrayList<>(), new ArrayList<>()));
                    }
                    case 1 -> messages.getLast().reactions().add(new SharedReactionResponse(label));
                    case 2 -> {
                        versions.add(rs.getString(8));
                        if (++canvases > 32) throw tooLarge();
                        messages.getLast().canvases().add(new SharedMessageResponse.Canvas(label, rs.getInt(5), body));
                    }
                    default -> throw new IllegalStateException();
                }
            }
            return null;
        }, thread, tenant, thread, tenant, canvas, tenant);
        for (int i = messages.size() - 1; i >= 0; i--) {
            var message = messages.get(i);
            if (message.content().isBlank() && message.canvases().isEmpty()) {
                messages.remove(i);
                ids.remove(i);
                edits.remove(i);
            }
        }
        checkDocuments(scope, sources);
        var candidate = db.queryForObject("select title,created_at,active_head_message_id,updated_at "
                + "from chat_threads where tenant_id=? and id=?",
                (r, i) -> new Candidate(new Payload(SharedMessageResponse.publicText(r.getString(1)),
                        r.getTimestamp(2).toInstant(), messages, ids, edits, versions, sources, scope.project(), null),
                        r.getString(3), r.getTimestamp(4).toInstant()), tenant, thread);
        // Reserve enough room for the revision assigned only on successful publication.
        if (mapper.writeValueAsBytes(candidate.data().published()).length > 2097152) throw tooLarge();
        return candidate;
    }

    void save(String tenant, String thread, boolean canvas, Instant time, Candidate candidate) {
        remove(tenant, thread);
        db.update("insert into chat_publications(thread_id,tenant_id,captured_at,include_canvas,payload) values(?,?,?,?,?)",
                thread, tenant, Timestamp.from(time), canvas, mapper.writeValueAsString(candidate.data().published()));
    }
}
