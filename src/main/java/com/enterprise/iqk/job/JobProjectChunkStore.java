package com.enterprise.iqk.job;

import com.enterprise.iqk.config.properties.VectorStoreProperties;
import com.enterprise.iqk.retrieval.ScoredDocument;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobProjectChunkStore {
    private static final String TABLE_NAME = "job_project_document_chunks";

    @Qualifier("pgVectorJdbcTemplate")
    private final JdbcTemplate jdbcTemplate;
    private final VectorStoreProperties vectorStoreProperties;

    public String chunkId(String projectUrl, String fileName, int chunkIndex, String content) {
        return sha256(String.join("|",
                safe(projectUrl),
                safe(fileName),
                String.valueOf(chunkIndex),
                safe(content).substring(0, Math.min(256, safe(content).length()))
        ));
    }

    public void replaceProjectChunks(String tenantId, String projectUrl, List<ProjectChunkRow> chunks) {
        if (!isEnabled() || !StringUtils.hasText(projectUrl) || chunks == null) {
            return;
        }
        try {
            ensureSchema();
            jdbcTemplate.update(sql("DELETE FROM %s WHERE tenant_id = ? AND project_url = ?"),
                    normalizeTenant(tenantId), projectUrl);
            for (ProjectChunkRow chunk : chunks) {
                jdbcTemplate.update(sql("""
                                INSERT INTO %s
                                (chunk_id, tenant_id, project_url, project_name, github_owner, github_repo,
                                 file_name, chunk_index, content, metadata_json, updated_at)
                                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, now())
                                ON CONFLICT (chunk_id) DO UPDATE SET
                                  tenant_id = EXCLUDED.tenant_id,
                                  project_url = EXCLUDED.project_url,
                                  project_name = EXCLUDED.project_name,
                                  github_owner = EXCLUDED.github_owner,
                                  github_repo = EXCLUDED.github_repo,
                                  file_name = EXCLUDED.file_name,
                                  chunk_index = EXCLUDED.chunk_index,
                                  content = EXCLUDED.content,
                                  metadata_json = EXCLUDED.metadata_json,
                                  updated_at = now()
                                """),
                        chunk.chunkId(),
                        normalizeTenant(tenantId),
                        projectUrl,
                        chunk.projectName(),
                        chunk.githubOwner(),
                        chunk.githubRepo(),
                        chunk.fileName(),
                        chunk.chunkIndex(),
                        chunk.content(),
                        chunk.metadataJson());
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to persist project chunks to PostgreSQL keyword table: projectUrl={}, reason={}",
                    projectUrl, ex.toString());
        }
    }

    public List<ScoredDocument> keywordSearch(String tenantId, String query, int topK) {
        return keywordSearch(tenantId, null, query, topK);
    }

    public List<ScoredDocument> keywordSearch(String tenantId, String projectUrl, String query, int topK) {
        if (!isEnabled() || !StringUtils.hasText(query)) {
            return List.of();
        }
        try {
            ensureSchema();
            String projectClause = StringUtils.hasText(projectUrl) ? " AND project_url = ?" : "";
            Object[] args = StringUtils.hasText(projectUrl)
                    ? new Object[]{query, normalizeTenant(tenantId), projectUrl, query, Math.max(1, topK)}
                    : new Object[]{query, normalizeTenant(tenantId), query, Math.max(1, topK)};
            return jdbcTemplate.query(sql("""
                            SELECT chunk_id, project_url, project_name, file_name, chunk_index, content,
                                   github_owner, github_repo, metadata_json,
                                   ts_rank_cd(search_vector, websearch_to_tsquery('simple', ?)) AS rank_score
                            FROM %s
                            WHERE tenant_id = ?%s
                              AND search_vector @@ websearch_to_tsquery('simple', ?)
                            ORDER BY rank_score DESC, updated_at DESC
                            LIMIT ?
                            """.formatted("%s", projectClause)),
                    args,
                    (rs, rowNum) -> {
                        Map<String, Object> metadata = new LinkedHashMap<>();
                        metadata.put("tenant_id", normalizeTenant(tenantId));
                        metadata.put("project_url", rs.getString("project_url"));
                        metadata.put("project_name", rs.getString("project_name"));
                        metadata.put("github_owner", rs.getString("github_owner"));
                        metadata.put("github_repo", rs.getString("github_repo"));
                        metadata.put("file_name", rs.getString("file_name"));
                        metadata.put("chunk_index", rs.getInt("chunk_index"));
                        metadata.put("source_type", "GITHUB_PROJECT");
                        metadata.put("embedding_scope", "job_project_document");
                        double score = Math.max(0.0, Math.min(1.0, rs.getDouble("rank_score")));
                        return ScoredDocument.builder()
                                .docId(rs.getString("chunk_id"))
                                .sourceType("bm25")
                                .title(rs.getString("file_name"))
                                .url(rs.getString("project_url"))
                                .chunkId(rs.getString("chunk_id"))
                                .content(rs.getString("content"))
                                .retrievalScore(score)
                                .finalScore(score)
                                .metadata(metadata)
                                .build();
                    });
        } catch (RuntimeException ex) {
            log.warn("Project BM25 keyword retrieval failed: reason={}", ex.toString());
            return List.of();
        }
    }

    private void ensureSchema() {
        jdbcTemplate.execute("CREATE SCHEMA IF NOT EXISTS " + quoteIdentifier(schemaName()));
        jdbcTemplate.execute(sql("""
                CREATE TABLE IF NOT EXISTS %s (
                  chunk_id VARCHAR(128) PRIMARY KEY,
                  tenant_id VARCHAR(128) NOT NULL,
                  project_url TEXT NOT NULL,
                  project_name TEXT,
                  github_owner TEXT,
                  github_repo TEXT,
                  file_name TEXT,
                  chunk_index INTEGER NOT NULL DEFAULT 0,
                  content TEXT NOT NULL,
                  metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                  search_vector tsvector GENERATED ALWAYS AS (
                    setweight(to_tsvector('simple', coalesce(project_name, '')), 'A') ||
                    setweight(to_tsvector('simple', coalesce(file_name, '')), 'A') ||
                    setweight(to_tsvector('simple', coalesce(content, '')), 'B')
                  ) STORED,
                  updated_at TIMESTAMP NOT NULL DEFAULT now()
                )
                """));
        jdbcTemplate.execute(sql("CREATE INDEX IF NOT EXISTS idx_%s_tenant_project ON %s (tenant_id, project_url)"));
        jdbcTemplate.execute(sql("CREATE INDEX IF NOT EXISTS idx_%s_search_vector ON %s USING GIN (search_vector)"));
    }

    private boolean isEnabled() {
        return "pgvector".equalsIgnoreCase(vectorStoreProperties.getBackend())
                && StringUtils.hasText(vectorStoreProperties.getPgvector().getUrl());
    }

    private String sql(String template) {
        String qualifiedTable = qualifiedTable();
        if (template.contains("idx_%s_")) {
            String indexPrefix = vectorStoreProperties.getPgvector().getSchema().replaceAll("[^A-Za-z0-9_]", "_")
                    + "_" + TABLE_NAME;
            return template.formatted(indexPrefix, qualifiedTable);
        }
        return template.formatted(qualifiedTable);
    }

    private String qualifiedTable() {
        return quoteIdentifier(schemaName()) + "." + quoteIdentifier(TABLE_NAME);
    }

    private String schemaName() {
        String schema = vectorStoreProperties.getPgvector().getSchema();
        return StringUtils.hasText(schema) ? schema : "public";
    }

    private String quoteIdentifier(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private String normalizeTenant(String tenantId) {
        return StringUtils.hasText(tenantId) ? tenantId.trim() : "public";
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    public record ProjectChunkRow(String chunkId,
                                  String projectName,
                                  String githubOwner,
                                  String githubRepo,
                                  String fileName,
                                  int chunkIndex,
                                  String content,
                                  String metadataJson) {
    }
}
