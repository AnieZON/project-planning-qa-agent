package com.enterprise.iqk.retrieval;

import com.enterprise.iqk.config.properties.VectorStoreProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeChunkStore {
    private static final String TABLE_NAME = "knowledge_document_chunks";

    @Qualifier("pgVectorJdbcTemplate")
    private final JdbcTemplate jdbcTemplate;
    private final VectorStoreProperties vectorStoreProperties;

    public String chunkId(String tenantId, String chatId, String sourceId, String fileName, int chunkIndex, String content) {
        return sha256(String.join("|",
                safe(tenantId),
                safe(chatId),
                safe(sourceId),
                safe(fileName),
                String.valueOf(chunkIndex),
                abbreviate(safe(content), 256)
        ));
    }

    public void replaceJobChunks(String tenantId, String chatId, String jobId, String sourceName, List<Document> chunks) {
        if (!isEnabled() || !StringUtils.hasText(jobId) || chunks == null) {
            return;
        }
        try {
            ensureSchema();
            jdbcTemplate.update(sql("DELETE FROM %s WHERE tenant_id = ? AND source_id = ?"),
                    normalizeTenant(tenantId), jobId);
            for (Document chunk : chunks) {
                Map<String, Object> metadata = chunk.getMetadata();
                int chunkIndex = intValue(metadata.get("chunk_index"));
                String fileName = String.valueOf(metadata.getOrDefault("file_name", sourceName));
                String chunkId = chunkId(tenantId, chatId, jobId, fileName, chunkIndex, chunk.getFormattedContent());
                metadata.put("knowledge_chunk_id", chunkId);
                jdbcTemplate.update(sql("""
                                INSERT INTO %s
                                (chunk_id, tenant_id, chat_id, source_id, source_type, file_name,
                                 chunk_index, content, metadata_json, updated_at)
                                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, now())
                                ON CONFLICT (chunk_id) DO UPDATE SET
                                  tenant_id = EXCLUDED.tenant_id,
                                  chat_id = EXCLUDED.chat_id,
                                  source_id = EXCLUDED.source_id,
                                  source_type = EXCLUDED.source_type,
                                  file_name = EXCLUDED.file_name,
                                  chunk_index = EXCLUDED.chunk_index,
                                  content = EXCLUDED.content,
                                  metadata_json = EXCLUDED.metadata_json,
                                  updated_at = now()
                                """),
                        chunkId,
                        normalizeTenant(tenantId),
                        chatId,
                        jobId,
                        String.valueOf(metadata.getOrDefault("source_type", "PDF")),
                        fileName,
                        chunkIndex,
                        chunk.getFormattedContent(),
                        toMetadataJson(metadata));
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to persist knowledge chunks to PostgreSQL keyword table: sourceId={}, reason={}",
                    jobId, ex.toString());
        }
    }

    public List<ScoredDocument> keywordSearch(String tenantId, String chatId, String query, int topK) {
        if (!isEnabled() || !StringUtils.hasText(query)) {
            return List.of();
        }
        try {
            ensureSchema();
            return jdbcTemplate.query(sql("""
                            SELECT chunk_id, tenant_id, chat_id, source_id, source_type, file_name,
                                   chunk_index, content, metadata_json,
                                   ts_rank_cd(search_vector, websearch_to_tsquery('simple', ?)) AS rank_score
                            FROM %s
                            WHERE tenant_id = ?
                              AND chat_id = ?
                              AND search_vector @@ websearch_to_tsquery('simple', ?)
                            ORDER BY rank_score DESC, updated_at DESC
                            LIMIT ?
                            """),
                    new Object[]{query, normalizeTenant(tenantId), chatId, query, Math.max(1, topK)},
                    (rs, rowNum) -> {
                        Map<String, Object> metadata = new LinkedHashMap<>();
                        metadata.put("tenant_id", rs.getString("tenant_id"));
                        metadata.put("chat_id", rs.getString("chat_id"));
                        metadata.put("source_id", rs.getString("source_id"));
                        metadata.put("source_type", rs.getString("source_type"));
                        metadata.put("file_name", rs.getString("file_name"));
                        metadata.put("chunk_index", rs.getInt("chunk_index"));
                        metadata.put("knowledge_chunk_id", rs.getString("chunk_id"));
                        double score = Math.max(0.0, Math.min(1.0, rs.getDouble("rank_score")));
                        return ScoredDocument.builder()
                                .docId(rs.getString("chunk_id"))
                                .sourceType("keyword")
                                .title(rs.getString("file_name"))
                                .chunkId(rs.getString("chunk_id"))
                                .content(rs.getString("content"))
                                .retrievalScore(score)
                                .finalScore(score)
                                .metadata(metadata)
                                .build();
                    });
        } catch (RuntimeException ex) {
            log.warn("Knowledge keyword retrieval failed, fallback may be used: reason={}", ex.toString());
            return List.of();
        }
    }

    private void ensureSchema() {
        jdbcTemplate.execute("CREATE SCHEMA IF NOT EXISTS " + quoteIdentifier(schemaName()));
        jdbcTemplate.execute(sql("""
                CREATE TABLE IF NOT EXISTS %s (
                  chunk_id VARCHAR(128) PRIMARY KEY,
                  tenant_id VARCHAR(128) NOT NULL,
                  chat_id VARCHAR(128) NOT NULL,
                  source_id VARCHAR(128) NOT NULL,
                  source_type VARCHAR(64) NOT NULL DEFAULT 'PDF',
                  file_name TEXT,
                  chunk_index INTEGER NOT NULL DEFAULT 0,
                  content TEXT NOT NULL,
                  metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                  search_vector tsvector GENERATED ALWAYS AS (
                    setweight(to_tsvector('simple', coalesce(file_name, '')), 'A') ||
                    setweight(to_tsvector('simple', coalesce(content, '')), 'B')
                  ) STORED,
                  updated_at TIMESTAMP NOT NULL DEFAULT now()
                )
                """));
        jdbcTemplate.execute(sql("CREATE INDEX IF NOT EXISTS idx_%s_tenant_chat ON %s (tenant_id, chat_id)"));
        jdbcTemplate.execute(sql("CREATE INDEX IF NOT EXISTS idx_%s_source ON %s (tenant_id, source_id)"));
        jdbcTemplate.execute(sql("CREATE INDEX IF NOT EXISTS idx_%s_search_vector ON %s USING GIN (search_vector)"));
    }

    private boolean isEnabled() {
        return "pgvector".equalsIgnoreCase(vectorStoreProperties.getBackend())
                && StringUtils.hasText(vectorStoreProperties.getPgvector().getUrl());
    }

    private String sql(String template) {
        String qualifiedTable = qualifiedTable();
        if (template.contains("idx_%s_")) {
            String indexPrefix = schemaName().replaceAll("[^A-Za-z0-9_]", "_") + "_" + TABLE_NAME;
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

    private int intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    private String toMetadataJson(Map<String, Object> metadata) {
        StringBuilder builder = new StringBuilder("{");
        int count = 0;
        for (Map.Entry<String, Object> entry : metadata.entrySet()) {
            if (count++ > 0) {
                builder.append(',');
            }
            builder.append('"').append(escapeJson(entry.getKey())).append('"')
                    .append(':')
                    .append('"').append(escapeJson(String.valueOf(entry.getValue()))).append('"');
        }
        return builder.append('}').toString();
    }

    private String escapeJson(String value) {
        return safe(value)
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String abbreviate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
