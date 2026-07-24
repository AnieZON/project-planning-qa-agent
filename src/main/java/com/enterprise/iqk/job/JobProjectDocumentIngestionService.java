package com.enterprise.iqk.job;

import com.enterprise.iqk.config.properties.RagProperties;
import com.enterprise.iqk.config.properties.VectorStoreProperties;
import com.enterprise.iqk.job.github.GitHubProjectAnalyzer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.enterprise.iqk.security.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobProjectDocumentIngestionService {
    private final VectorStore vectorStore;
    private final RagProperties ragProperties;
    private final VectorStoreProperties vectorStoreProperties;
    private final JobProjectChunkStore chunkStore;
    private final ObjectMapper objectMapper;

    public int ingestAnalysis(String tenantId, GitHubProjectAnalyzer.ProjectAnalysis analysis) {
        if (analysis == null || analysis.getFiles() == null || analysis.getFiles().isEmpty()) {
            return 0;
        }
        List<Document> sourceDocs = new ArrayList<>();
        for (Map.Entry<String, String> entry : analysis.getFiles().entrySet()) {
            if (!StringUtils.hasText(entry.getValue())) {
                continue;
            }
            Map<String, Object> metadata = baseMetadata(tenantId, analysis, entry.getKey());
            sourceDocs.add(new Document(trimContent(entry.getValue()), metadata));
        }
        if (sourceDocs.isEmpty()) {
            return 0;
        }

        List<Document> chunks = split(sourceDocs, tenantId, analysis);
        if (chunks.isEmpty()) {
            return 0;
        }
        vectorStore.add(chunks);
        chunkStore.replaceProjectChunks(TenantContext.normalize(tenantId), analysis.getProjectUrl(),
                chunkRows(analysis, chunks));
        persistSimpleVectorStoreIfNeeded();
        return chunks.size();
    }

    private List<Document> split(List<Document> sourceDocs,
                                 String tenantId,
                                 GitHubProjectAnalyzer.ProjectAnalysis analysis) {
        TokenTextSplitter splitter = new TokenTextSplitter(
                ragProperties.getSplit().getChunkSize(),
                ragProperties.getSplit().getMinChunkSize(),
                5,
                ragProperties.getSplit().getMaxNumChunks(),
                true
        );
        List<Document> chunks = splitter.apply(sourceDocs);
        for (int i = 0; i < chunks.size(); i++) {
            Document chunk = chunks.get(i);
            Map<String, Object> metadata = new HashMap<>(chunk.getMetadata());
            metadata.put("tenant_id", TenantContext.normalize(tenantId));
            metadata.put("chat_id", projectChatId(analysis));
            metadata.put("project_url", analysis.getProjectUrl());
            metadata.put("project_name", analysis.getProjectName());
            metadata.put("github_owner", analysis.getOwner());
            metadata.put("github_repo", analysis.getRepo());
            metadata.put("source_type", "GITHUB_PROJECT");
            metadata.put("chunk_index", i);
            metadata.put("embedding_scope", "job_project_document");
            metadata.put("project_chunk_id", chunkStore.chunkId(
                    analysis.getProjectUrl(),
                    String.valueOf(metadata.getOrDefault("file_name", "")),
                    i,
                    chunk.getFormattedContent()));
            chunk.getMetadata().clear();
            chunk.getMetadata().putAll(metadata);
        }
        return chunks;
    }

    private List<JobProjectChunkStore.ProjectChunkRow> chunkRows(GitHubProjectAnalyzer.ProjectAnalysis analysis,
                                                                 List<Document> chunks) {
        List<JobProjectChunkStore.ProjectChunkRow> rows = new ArrayList<>();
        for (Document chunk : chunks) {
            Map<String, Object> metadata = chunk.getMetadata();
            rows.add(new JobProjectChunkStore.ProjectChunkRow(
                    String.valueOf(metadata.get("project_chunk_id")),
                    emptyToDefault(analysis.getProjectName(), analysis.getRepo()),
                    analysis.getOwner(),
                    analysis.getRepo(),
                    String.valueOf(metadata.getOrDefault("file_name", "")),
                    intValue(metadata.get("chunk_index")),
                    chunk.getFormattedContent(),
                    toJson(metadata)
            ));
        }
        return rows;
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

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }

    private Map<String, Object> baseMetadata(String tenantId,
                                             GitHubProjectAnalyzer.ProjectAnalysis analysis,
                                             String fileName) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("tenant_id", TenantContext.normalize(tenantId));
        metadata.put("chat_id", projectChatId(analysis));
        metadata.put("project_url", analysis.getProjectUrl());
        metadata.put("project_name", analysis.getProjectName());
        metadata.put("github_owner", analysis.getOwner());
        metadata.put("github_repo", analysis.getRepo());
        metadata.put("file_name", fileName);
        metadata.put("source_type", "GITHUB_PROJECT");
        metadata.put("embedding_scope", "job_project_document");
        return metadata;
    }

    private String projectChatId(GitHubProjectAnalyzer.ProjectAnalysis analysis) {
        return "job-project:" + emptyToDefault(analysis.getProjectUrl(), analysis.getProjectName());
    }

    private String trimContent(String content) {
        int maxChars = 80_000;
        return content.length() <= maxChars ? content : content.substring(0, maxChars);
    }

    private String emptyToDefault(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private void persistSimpleVectorStoreIfNeeded() {
        if (!(vectorStore instanceof SimpleVectorStore simpleVectorStore)) {
            return;
        }
        if (!"simple".equalsIgnoreCase(vectorStoreProperties.getBackend())) {
            return;
        }
        String storePath = vectorStoreProperties.getSimpleStorePath();
        if (!StringUtils.hasText(storePath)) {
            return;
        }
        try {
            Path path = Path.of(storePath);
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            simpleVectorStore.save(path.toFile());
        } catch (Exception e) {
            log.warn("Failed to persist SimpleVectorStore snapshot after project document ingestion", e);
        }
    }
}
