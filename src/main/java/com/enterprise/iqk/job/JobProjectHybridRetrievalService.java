package com.enterprise.iqk.job;

import com.enterprise.iqk.config.properties.RagProperties;
import com.enterprise.iqk.llm.ModelRouter;
import com.enterprise.iqk.retrieval.QueryRewriteService;
import com.enterprise.iqk.retrieval.ScoredDocument;
import com.enterprise.iqk.service.TenantCostService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class JobProjectHybridRetrievalService {
    private static final int VECTOR_TOP_K = 10;
    private static final int KEYWORD_TOP_K = 10;
    private static final int RERANK_TOP_K = 10;

    private final VectorStore vectorStore;
    private final RagProperties ragProperties;
    private final JobProjectChunkStore chunkStore;
    private final QueryRewriteService queryRewriteService;
    private final ChatClient chatClient;
    private final ModelRouter modelRouter;
    private final TenantCostService tenantCostService;
    private final ObjectMapper objectMapper;

    public ProjectHybridRetrievalResult retrieve(String query,
                                                 String tenantId,
                                                 String chatId,
                                                 String modelProfile,
                                                 int projectTopN) {
        return retrieve(query, tenantId, chatId, modelProfile, projectTopN, null);
    }

    public ProjectHybridRetrievalResult retrieve(String query,
                                                 String tenantId,
                                                 String chatId,
                                                 String modelProfile,
                                                 int projectTopN,
                                                 String projectUrl) {
        String rewrittenQuery = queryRewriteService.rewrite(query, tenantId, chatId, modelProfile);
        List<ScoredDocument> vectorDocs = vectorSearch(rewrittenQuery, tenantId, projectUrl);
        List<ScoredDocument> keywordDocs = chunkStore.keywordSearch(tenantId, projectUrl, rewrittenQuery, KEYWORD_TOP_K);
        List<ScoredDocument> fused = deduplicate(vectorDocs, keywordDocs);
        List<ScoredDocument> reranked = llmRerankOrFallback(
                query, rewrittenQuery, tenantId, chatId, modelProfile, fused, RERANK_TOP_K);
        List<String> projectUrls = topProjectUrls(reranked, Math.max(1, projectTopN));
        return new ProjectHybridRetrievalResult(
                rewrittenQuery,
                vectorDocs,
                keywordDocs,
                reranked,
                projectUrls
        );
    }

    private List<ScoredDocument> vectorSearch(String query, String tenantId, String projectUrl) {
        if (!StringUtils.hasText(query)) {
            return List.of();
        }
        String filter = "tenant_id == '" + sanitizeFilterValue(tenantId)
                + "' && embedding_scope == 'job_project_document'";
        if (StringUtils.hasText(projectUrl)) {
            filter += " && project_url == '" + sanitizeFilterValue(projectUrl) + "'";
        }
        try {
            List<Document> docs = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(query)
                    .topK(VECTOR_TOP_K)
                    .similarityThreshold(Math.min(0.25, ragProperties.getSimilarityThreshold()))
                    .filterExpression(filter)
                    .build());
            List<ScoredDocument> result = new ArrayList<>();
            for (int i = 0; i < docs.size(); i++) {
                Document doc = docs.get(i);
                double rankScore = 1.0 / (i + 1);
                result.add(ScoredDocument.builder()
                        .docId(chunkId(doc, "vec-" + i))
                        .sourceType("vector")
                        .title(metaStr(doc, "file_name", "unknown"))
                        .url(metaStr(doc, "project_url", ""))
                        .chunkId(chunkId(doc, "vec-" + i))
                        .content(doc.getFormattedContent())
                        .retrievalScore(rankScore)
                        .finalScore(rankScore)
                        .metadata(doc.getMetadata())
                        .build());
            }
            return result;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private List<ScoredDocument> llmRerankOrFallback(String originalQuery,
                                                     String rewrittenQuery,
                                                     String tenantId,
                                                     String chatId,
                                                     String modelProfile,
                                                     List<ScoredDocument> docs,
                                                     int topK) {
        if (docs.isEmpty()) {
            return List.of();
        }
        try {
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("originalQuery", originalQuery);
            input.put("rewrittenQuery", rewrittenQuery);
            input.put("documents", docs.stream().map(this::rerankDoc).toList());
            String system = "You are a retrieval reranker. Return strict JSON only.";
            String user = """
                    Score each document for answering the user's project-related request.
                    Consider exact keyword match, semantic relevance, project fit, source diversity, and whether the chunk contains concrete implementation evidence.
                    Return JSON:
                    {
                      "rankings": [
                        {"chunkId": "string", "score": 0.0-1.0, "reason": "short reason"}
                      ]
                    }
                    Only use chunkId values from the input. Return at most %d rankings.
                    Input:
                    %s
                    """.formatted(topK, toJson(input));
            ModelRouter.ModelRouteDecision decision = modelRouter.resolve(
                    modelProfile, "job_project_hybrid_rerank", tenantId, chatId);
            long inputTokens = tenantCostService.estimateTokens(system + "\n" + user);
            tenantCostService.assertBudget(tenantId, decision.costTier(), decision.model(), inputTokens, 900);
            String raw = chatClient.prompt()
                    .options(ChatOptions.builder().model(decision.model()).build())
                    .system(system)
                    .user(user)
                    .call()
                    .content();
            long outputTokens = tenantCostService.estimateTokens(raw);
            tenantCostService.recordUsage(tenantId, decision.costTier(), decision.model(), inputTokens, outputTokens,
                    "job_project_hybrid_rerank");
            return applyLlmScores(docs, raw, topK);
        } catch (RuntimeException ex) {
            return fallbackRerank(docs, topK);
        }
    }

    private List<ScoredDocument> applyLlmScores(List<ScoredDocument> docs, String raw, int topK) {
        Map<String, ScoredDocument> byId = new LinkedHashMap<>();
        docs.forEach(doc -> byId.put(doc.getChunkId(), doc));
        Map<String, Object> parsed;
        try {
            parsed = objectMapper.readValue(extractJson(raw),
                    new TypeReference<Map<String, Object>>() {
                    });
        } catch (JsonProcessingException e) {
            return fallbackRerank(docs, topK);
        }
        List<ScoredDocument> result = new ArrayList<>();
        Object rankings = parsed.get("rankings");
        if (rankings instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> row)) {
                    continue;
                }
                Object rawChunkId = row.get("chunkId");
                String chunkId = rawChunkId == null ? "" : String.valueOf(rawChunkId);
                ScoredDocument doc = byId.remove(chunkId);
                if (doc == null) {
                    continue;
                }
                doc.setFinalScore(doubleValue(row.get("score"), doc.getFinalScore()));
                Map<String, Object> metadata = new LinkedHashMap<>(doc.getMetadata() == null ? Map.of() : doc.getMetadata());
                Object reason = row.get("reason");
                if (reason != null) {
                    metadata.put("rerank_reason", String.valueOf(reason));
                }
                doc.setMetadata(metadata);
                result.add(doc);
                if (result.size() >= topK) {
                    return result;
                }
            }
        }
        if (result.isEmpty()) {
            return fallbackRerank(docs, topK);
        }
        return result;
    }

    private List<ScoredDocument> fallbackRerank(List<ScoredDocument> docs, int topK) {
        docs.sort(Comparator.comparingDouble(ScoredDocument::getFinalScore).reversed());
        return docs.stream().limit(topK).toList();
    }

    private List<ScoredDocument> deduplicate(List<ScoredDocument> vectorDocs, List<ScoredDocument> keywordDocs) {
        Map<String, ScoredDocument> merged = new LinkedHashMap<>();
        addWithWeightedScore(merged, vectorDocs, 0.55);
        addWithWeightedScore(merged, keywordDocs, 0.45);
        return new ArrayList<>(merged.values());
    }

    private void addWithWeightedScore(Map<String, ScoredDocument> merged,
                                      List<ScoredDocument> docs,
                                      double sourceWeight) {
        for (int i = 0; i < docs.size(); i++) {
            ScoredDocument doc = docs.get(i);
            String key = StringUtils.hasText(doc.getChunkId()) ? doc.getChunkId() : fingerprint(doc);
            double rankScore = 1.0 / (i + 1);
            double weighted = sourceWeight * Math.max(doc.getRetrievalScore(), rankScore);
            ScoredDocument existing = merged.get(key);
            if (existing == null) {
                doc.setFinalScore(weighted);
                merged.put(key, doc);
                continue;
            }
            existing.setSourceType(sourceSet(existing.getSourceType(), doc.getSourceType()));
            existing.setFinalScore(existing.getFinalScore() + weighted);
            existing.setRetrievalScore(Math.max(existing.getRetrievalScore(), doc.getRetrievalScore()));
        }
    }

    private List<String> topProjectUrls(List<ScoredDocument> docs, int topN) {
        Map<String, Double> scores = new LinkedHashMap<>();
        for (ScoredDocument doc : docs) {
            String url = doc.getUrl();
            if (!StringUtils.hasText(url) && doc.getMetadata() != null) {
                Object raw = doc.getMetadata().get("project_url");
                url = raw == null ? "" : String.valueOf(raw);
            }
            if (StringUtils.hasText(url)) {
                scores.merge(url, doc.getFinalScore(), Math::max);
            }
        }
        return scores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(topN)
                .map(Map.Entry::getKey)
                .toList();
    }

    private Map<String, Object> rerankDoc(ScoredDocument doc) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("chunkId", doc.getChunkId());
        value.put("sourceType", doc.getSourceType());
        value.put("projectUrl", doc.getUrl());
        value.put("fileName", doc.getTitle());
        value.put("retrievalScore", doc.getRetrievalScore());
        value.put("content", abbreviate(doc.getContent(), 900));
        return value;
    }

    private String sourceSet(String left, String right) {
        Set<String> values = new LinkedHashSet<>();
        if (StringUtils.hasText(left)) {
            values.addAll(List.of(left.split("\\+")));
        }
        if (StringUtils.hasText(right)) {
            values.addAll(List.of(right.split("\\+")));
        }
        return String.join("+", values);
    }

    private String fingerprint(ScoredDocument doc) {
        String content = doc.getContent() == null ? "" : doc.getContent().replaceAll("\\s+", " ").trim();
        return content.length() <= 200 ? content : content.substring(0, 200);
    }

    private String chunkId(Document doc, String fallback) {
        Object value = doc.getMetadata().get("project_chunk_id");
        return value == null ? fallback : String.valueOf(value);
    }

    private String metaStr(Document doc, String key, String fallback) {
        Object value = doc.getMetadata().get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    private String extractJson(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new IllegalArgumentException("LLM rerank output is empty");
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("LLM rerank output is not JSON");
        }
        return raw.substring(start, end + 1);
    }

    private double doubleValue(Object value, double fallback) {
        if (value instanceof Number number) {
            return Math.max(0.0, Math.min(1.0, number.doubleValue()));
        }
        try {
            return Math.max(0.0, Math.min(1.0, Double.parseDouble(String.valueOf(value))));
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }

    private String abbreviate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String normalized = value.replaceAll("\\s+", " ").trim();
        return normalized.length() <= maxLength ? normalized : normalized.substring(0, maxLength) + "...";
    }

    private String sanitizeFilterValue(String value) {
        return (StringUtils.hasText(value) ? value.trim() : "public").replace("'", "");
    }

    public record ProjectHybridRetrievalResult(String rewrittenQuery,
                                               List<ScoredDocument> vectorTop10,
                                               List<ScoredDocument> keywordTop10,
                                               List<ScoredDocument> rerankedTop10,
                                               List<String> topProjectUrls) {
    }
}
