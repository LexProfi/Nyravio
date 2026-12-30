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
package ai.evacortex.nyravio.tool;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Narrow projections only. Branch switches update truncated and the active head together. */
@Repository
class WorkspaceReads {
    record Scope(String tenant, String user, String project, String chat) {}
    record Fragment(String messageId, String title, String date, String role, String text, int revision, @com.fasterxml.jackson.annotation.JsonIgnore String metadata) {}
    record Page(String identifier, String type, int version, int offset, int length, String text) {
        @com.fasterxml.jackson.annotation.JsonProperty("nextOffset")
        public Integer nextOffset() {
            int next = offset + text.codePointCount(0, text.length());
            return next < length ? next : null;
        }
    }

    private static final String VISIBLE = """
            from chat_messages m join chat_threads t on t.id = m.thread_id and m.tenant_id = t.tenant_id
            where t.tenant_id = :tenant and t.owner_id = :owner and t.archived = false
              and t.project_id is not distinct from :project and t.id <> :chat
              and m.truncated = false and m.active_generation = false and m.role in ('USER','ASSISTANT')
            """;

    private final NamedParameterJdbcTemplate jdbc;

    WorkspaceReads(JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    private static MapSqlParameterSource params(Scope s) {
        return new MapSqlParameterSource().addValue("tenant", s.tenant()).addValue("owner", s.user())
                .addValue("project", s.project(), java.sql.Types.VARCHAR).addValue("chat", s.chat());
    }

    record Anchor(String threadId, String messageId, int revision, String title) {}

    List<Anchor> anchors(Scope scope, List<String> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.query("select t.id, m.id, m.edit_count, substring(t.title,1,120) " + VISIBLE + " and m.id in (:ids)",
                params(scope).addValue("ids", ids),
                (rs, i) -> new Anchor(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4)));
    }

    List<Fragment> hits(Scope scope, List<String> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.query("""
                select m.id, substring(t.title,1,100), m.created_at, m.role, substring(m.content,1,300), m.edit_count, m.metadata
                """ + VISIBLE + " and m.id in (:ids)", params(scope).addValue("ids", ids),
                (rs, i) -> new Fragment(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant().toString(),
                        rs.getString(4), rs.getString(5), rs.getInt(6), rs.getString(7)));
    }

    List<Fragment> window(Scope scope, String anchor) {
        String query = "select m.id, m.thread_id, m.created_at " + VISIBLE + " and m.id = :anchor";
        String side = "select m.id, m.created_at " + VISIBLE + """
                and m.thread_id = (select thread_id from anchor)
                and (m.created_at, m.id) %s (select created_at, id from anchor)
                order by m.created_at %s, m.id %s limit %d
                """;
        return jdbc.query("with anchor as (" + query + "), near_hits as (("
                + side.formatted("<", "desc", "desc", 2) + ") union all ("
                + side.formatted(">=", "asc", "asc", 3) + ")) " + """
                select m.id, m.created_at, m.role, substring(m.content,1,700), m.edit_count
                from near_hits h join chat_messages m on m.id=h.id order by h.created_at, h.id
                """, params(scope).addValue("anchor", anchor),
                (rs, i) -> new Fragment(rs.getString(1), null, rs.getTimestamp(2).toInstant().toString(),
                        rs.getString(3), rs.getString(4), rs.getInt(5), null));
    }

    private static final String VISIBLE_ARTIFACTS = """
                from artifacts a join chat_messages m on m.id=a.message_id
                  and m.thread_id=a.thread_id and m.tenant_id=a.tenant_id
                join chat_threads t on t.id=m.thread_id and t.tenant_id=m.tenant_id
                where t.tenant_id=:tenant and t.owner_id=:owner and t.id=:chat and t.archived=false
                  and t.project_id is not distinct from :project and m.truncated=false
                  and a.model_identifier in (:ids) and lower(a.type)<>'image'
                  and (a.version=:revision or (:revision is null and not exists (select 1 from artifacts b join chat_messages n on n.id=b.message_id
                    and n.thread_id=b.thread_id and n.tenant_id=b.tenant_id
                    where b.tenant_id=a.tenant_id and b.thread_id=a.thread_id and n.truncated=false
                      and b.model_identifier=a.model_identifier and b.version>a.version)))
                """;

    private static MapSqlParameterSource artifactParams(Scope scope, List<String> identifiers, Integer historical) {
        return params(scope).addValue("revision", historical, java.sql.Types.INTEGER).addValue("ids", identifiers);
    }

    record Revision(String identifier, int version, String metadata) {}

    List<Revision> revisions(Scope scope, List<String> identifiers, Integer historical) {
        return jdbc.query("select a.model_identifier,a.version,m.metadata " + VISIBLE_ARTIFACTS,
                artifactParams(scope, identifiers, historical),
                (rs, i) -> new Revision(rs.getString(1), rs.getInt(2), rs.getString(3)));
    }

    List<Page> pages(Scope scope, List<String> identifiers, int offset) {
        return pages(scope, identifiers, offset, null);
    }

    List<Page> pages(Scope scope, List<String> identifiers, int offset, Integer historical) {
        return jdbc.query("""
                select a.model_identifier,a.type,a.version,char_length(a.content),
                       substring(a.content, :start, 4096)
                """ + VISIBLE_ARTIFACTS, artifactParams(scope, identifiers, historical).addValue("start", offset + 1),
                (rs, i) -> new Page(rs.getString(1), rs.getString(2), rs.getInt(3), offset,
                        rs.getInt(4), rs.getString(5)));
    }
}
