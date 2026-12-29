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
final class PublicationSnapshots {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    PublicationSnapshots(JdbcTemplate db, ObjectMapper mapper) {
        this.db = db;
        this.mapper = mapper;
    }

    record Info(Instant capturedAt, boolean includeCanvas) {}
    record Payload(String title, Instant createdAt, List<SharedMessageResponse> messages) {}
    record Published(SharedThreadResponse thread, List<SharedMessageResponse> messages) {}

    Info info(String tenant, String thread) {
        return db.query("select captured_at,include_canvas from chat_publications where tenant_id=? and thread_id=?",
                (r, i) -> new Info(r.getTimestamp(1).toInstant(), r.getBoolean(2)), tenant, thread)
                .stream().findFirst().orElseThrow(ThreadNotFoundException::new);
    }

    Published load(String tenant, String thread, Instant expiry) {
        return db.query("select captured_at,payload from chat_publications where tenant_id=? and thread_id=?",
                (r, i) -> {
                    var payload = mapper.readValue(r.getString(2), Payload.class);
                    return new Published(new SharedThreadResponse(payload.title(), expiry, payload.createdAt(),
                            r.getTimestamp(1).toInstant()), payload.messages());
                }, tenant, thread).stream().findFirst().orElseThrow(ThreadNotFoundException::new);
    }

    void remove(String tenant, String thread) {
        db.update("delete from chat_publications where tenant_id=? and thread_id=?", tenant, thread);
    }

    private static final String CAPTURE = """
            with visible as (
                select id, role, content, created_at, finish_reason from chat_messages
                where thread_id=? and tenant_id=? and truncated=false and role in ('USER','ASSISTANT')
                order by created_at,id limit 501
            ), versions as (
                select a.message_id,a.title,a.content,a.version,
                       row_number() over(partition by a.artifact_id order by a.version desc) as ranking
                from artifacts a join visible m on m.id=a.message_id
                where a.thread_id=? and a.tenant_id=? and ?=true and m.role='ASSISTANT'
                and a.model_identifier<>concat('inline-',a.artifact_id)
            ), parts as (
                select 0 kind,id mid,role label,content body,created_at,finish_reason,0 ver from visible
                union all
                select 1,m.id,r.emoji,null,m.created_at,null,0 from message_reactions r
                    join visible m on m.id=r.message_id where r.tenant_id=?
                union all
                select 2,m.id,a.title,a.content,m.created_at,null,a.version from versions a
                    join visible m on m.id=a.message_id where a.ranking=1
                order by created_at,mid,kind,label limit 5501
            )
            select kind,label,created_at,finish_reason,ver,
                   case when sum(char_length(coalesce(body,''))) over() <= 2097152 then coalesce(body,'') end
            from parts order by created_at,mid,kind,label
            """;

    private static IllegalArgumentException tooLarge() {
        return new IllegalArgumentException("Publication exceeds snapshot limits");
    }

    void capture(String tenant, String thread, boolean canvas, Instant time) {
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
                        messages.add(new SharedMessageResponse(MessageRole.valueOf(label), body,
                                "partial".equals(rs.getString(4)) ? "partial" : null, rs.getTimestamp(3).toInstant(),
                                new ArrayList<>(), new ArrayList<>()));
                    }
                    case 1 -> messages.getLast().reactions().add(new SharedReactionResponse(label));
                    case 2 -> {
                        if (++canvases > 32) throw tooLarge();
                        messages.getLast().canvases().add(new SharedMessageResponse.Canvas(label, rs.getInt(5), body));
                    }
                    default -> throw new IllegalStateException();
                }
            }
            return null;
        }, thread, tenant, thread, tenant, canvas, tenant);
        messages.removeIf(m -> m.content().isBlank() && m.canvases().isEmpty());
        var payload = db.queryForObject("select title,created_at from chat_threads where tenant_id=? and id=?",
                (r, i) -> new Payload(SharedMessageResponse.publicText(r.getString(1)),
                        r.getTimestamp(2).toInstant(), messages), tenant, thread);
        String json = mapper.writeValueAsString(payload);
        if (json.getBytes(StandardCharsets.UTF_8).length > 2097152) throw tooLarge();
        remove(tenant, thread);
        db.update("insert into chat_publications(thread_id,tenant_id,captured_at,include_canvas,payload) values(?,?,?,?,?)",
                thread, tenant, Timestamp.from(time), canvas, json);
    }
}
