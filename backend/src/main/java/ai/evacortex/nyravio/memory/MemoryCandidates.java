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

import ai.evacortex.nyravio.embedding.VectorSerializer;
import ai.evacortex.nyravio.llm.PromptPipeline;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/** Exact scoped retrieval. Only identifiers, versions and scores leave the database before selection. */
@Component
public final class MemoryCandidates {
    private static final String SCOPE = """
            f.tenant_id=:tenant AND f.user_id=:owner AND NOT f.forgotten
            AND (f.project_id IS NULL OR f.project_id=:project)
            """;
    private static final String LEXICAL = """
            WITH scope AS MATERIALIZED (
                SELECT count(*) AS population FROM (SELECT 1 FROM user_facts f WHERE
            """ + SCOPE + """
                LIMIT 8) visible
            ), matches AS (
                SELECT f.id, f.version, word, count(*) OVER (PARTITION BY word) AS frequency
                FROM user_facts f CROSS JOIN LATERAL unnest(f.search_terms) word
                WHERE
            """ + SCOPE + """
                AND (SELECT population FROM scope)>0 AND f.search_terms && ARRAY[:terms]::text[]
                AND word IN (:terms)
            )
            SELECT scope.population, pg_typeof((SELECT embedding FROM memory_fact_vectors LIMIT 0))::text,
                   candidate.id, candidate.version, candidate.words, candidate.rarity
            FROM scope LEFT JOIN LATERAL (
            SELECT id, version, array_agg(word) AS words, count(*) AS coverage, sum(1.0 / frequency) AS rarity
            FROM matches GROUP BY id, version
            ORDER BY coverage DESC, rarity DESC, id LIMIT :cap
            ) candidate ON true
            """;

    // The primary key gives at most one vector per fact. A correlated projection
    // avoids repeated tenant-wide joins before ANALYZE catches up with an import.
    // CASE checks the encoder and shape before invoking the distance operator.
    // Both storage formats produce the same scoped score stream. TEXT is the
    // original vector literal and remains TEXT if an extension is installed later.
    private static final String NATIVE = " AND vector_dims(v.embedding)=:dimensions "
            + "THEN 1 - (v.embedding <=> cast(:query AS vector))";
    private static final String PORTABLE = """
            THEN (SELECT CASE WHEN count(*)=:dimensions AND count(x)=count(y)
                    THEN sum(x*y)/nullif(sqrt(sum(x*x)*sum(y*y)),0) END
                  FROM unnest(string_to_array(trim(both '[]' from v.embedding), ',')::float8[],
                              string_to_array(trim(both '[]' from cast(:query AS text)), ',')::float8[]) AS pair(x,y))
            """;
    private static final String DENSE = """
            WITH scores AS MATERIALIZED (
                SELECT f.id, f.version, coalesce(f.index_attempt_at,f.created_at) AS due,
                    (SELECT CASE WHEN v.tenant_id=f.tenant_id AND v.fact_version=f.version
                                      AND v.model_id=:space AND v.dimensions=:dimensions
                                      %s END
                     FROM memory_fact_vectors v WHERE v.fact_id=f.id) AS score
                FROM user_facts f
                WHERE
            """ + SCOPE + """
            )
            (SELECT id,version,score,count(*) OVER (),avg(score) OVER (),stddev_pop(score) OVER ()
             FROM scores WHERE score BETWEEN -1 AND 1 ORDER BY score DESC,id LIMIT :cap)
            UNION ALL
            (SELECT id,version,NULL,0,NULL,NULL FROM scores WHERE score IS NULL ORDER BY due,id LIMIT 5)
            """;

    private final NamedParameterJdbcTemplate sql;
    private final UserFactRepository facts;
    private final JdbcTemplate jdbc;

    MemoryCandidates(JdbcTemplate jdbc, UserFactRepository facts) {
        this.jdbc = jdbc;
        this.sql = new NamedParameterJdbcTemplate(jdbc);
        this.facts = facts;
    }

    boolean available() {
        // Driver-local information on the routed transaction connection.
        return Boolean.TRUE.equals(jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>)
                db -> "PostgreSQL".equals(db.getMetaData().getDatabaseProductName())));
    }

    private record Key(String id, int version) {
        boolean matches(UserFact fact) {
            return fact != null && fact.getVersion() == version;
        }
    }

    List<UserFact> retrieve(String tenant, String owner, String project, String query, Set<String> terms,
                            int topK, double threshold, MemoryVectorService vectors, String topic) {
        var args = new MapSqlParameterSource().addValue("tenant", tenant).addValue("owner", owner)
                .addValue("project", project, java.sql.Types.VARCHAR).addValue("terms", terms)
                .addValue("cap", Math.max(32, topK * 4));
        var lexical = new LinkedHashMap<Key, MemoryRecallRanker.Match>();
        String storage = sql.query(LEXICAL, args, rs -> {
            if (!rs.next() || rs.getInt(1) == 0) return null;
            String type = rs.getString(2);
            do {
                if (rs.getString(3) != null) {
                    var words = (String[]) rs.getArray(5).getArray();
                    lexical.put(new Key(rs.getString(3), rs.getInt(4)),
                            new MemoryRecallRanker.Match(Set.of(words), rs.getDouble(6), rs.getInt(1)));
                }
            } while (rs.next());
            return type;
        });
        if (storage == null) return List.of();
        var semantic = new LinkedHashMap<Key, Double>();
        var repairs = new ArrayList<Key>();
        PromptPipeline.checkInterrupted();
        var embedding = vectors.encodeQuery(tenant, MemoryTerms.bounded(query), threshold == 0);
        if (embedding != null) {
            args.addValue("dimensions", embedding.values().length).addValue("space", embedding.space())
                    .addValue("query", VectorSerializer.toPgvectorLiteral(embedding.values()));
            String distance = switch (storage) {
                case "vector" -> NATIVE;
                case "text" -> PORTABLE;
                default -> throw new IllegalStateException("Unsupported memory embedding storage");
            };
            sql.query(DENSE.formatted(distance), args, rs -> {
                double score = rs.getDouble(3);
                if (rs.wasNull()) {
                    repairs.add(new Key(rs.getString(1), rs.getInt(2)));
                } else if (MemoryRecallRanker.admit(score, threshold, rs.getInt(4), rs.getDouble(5),
                        rs.getDouble(6), embedding.background())) {
                    semantic.put(new Key(rs.getString(1), rs.getInt(2)), score);
                }
            });
        }
        PromptPipeline.checkInterrupted();
        var keys = new java.util.LinkedHashSet<>(lexical.keySet());
        keys.addAll(semantic.keySet());
        var ranked = Set.copyOf(keys);
        keys.addAll(repairs);
        if (keys.isEmpty()) return List.of();
        var current = new LinkedHashMap<String, UserFact>();
        for (var fact : facts.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
                keys.stream().map(Key::id).distinct().toList(), tenant, owner)) {
            if (fact.getProjectId() == null || fact.getProjectId().equals(project))
                current.put(fact.getId(), fact);
        }
        vectors.schedule(repairs.stream().filter(k -> k.matches(current.get(k.id())))
                .map(k -> current.get(k.id())).toList());
        Map<String, Double> scores = new LinkedHashMap<>();
        semantic.forEach((key, score) -> {
            if (key.matches(current.get(key.id()))) scores.put(key.id(), score);
        });
        var evidence = new LinkedHashMap<String, MemoryRecallRanker.Match>();
        lexical.forEach((key, match) -> {
            if (key.matches(current.get(key.id()))) evidence.put(key.id(), match);
        });
        var selected = new ArrayList<UserFact>();
        for (var key : keys) {
            var fact = current.get(key.id());
            if (key.matches(fact) && ranked.contains(key)) selected.add(fact);
        }
        return MemoryRecallRanker.fuse(MemoryConflictResolver.uniqueCandidates(selected, project),
                MemoryTerms.query(query), MemoryTerms.bounded(query), scores, evidence, topK, topic);
    }
}
