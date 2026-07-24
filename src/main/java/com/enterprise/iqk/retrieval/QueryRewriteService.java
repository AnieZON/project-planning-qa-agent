package com.enterprise.iqk.retrieval;

import com.enterprise.iqk.llm.ModelRouter;
import com.enterprise.iqk.service.TenantCostService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class QueryRewriteService {
    private static final int MAX_REWRITTEN_QUERY_LENGTH = 500;

    private final ChatClient chatClient;
    private final ModelRouter modelRouter;
    private final TenantCostService tenantCostService;

    public String rewrite(String query, String tenantId, String chatId, String modelProfile) {
        if (!StringUtils.hasText(query)) {
            return "";
        }
        String trimmed = query.trim();
        try {
            ModelRouter.ModelRouteDecision decision =
                    modelRouter.resolve(modelProfile, "rag", tenantId, chatId);
            String system = """
                    你是检索查询改写器。把用户输入改写成独立、简洁、适合向量检索和关键词检索的问题。
                    只输出改写后的查询，不要解释，不要 Markdown，不要编造用户没有问到的约束。
                    如果原问题已经足够清楚，原样返回。
                    """;
            String user = "用户输入：\n" + trimmed;
            long inputTokens = tenantCostService.estimateTokens(system + "\n" + user);
            tenantCostService.assertBudget(tenantId, decision.costTier(), decision.model(), inputTokens, 200);
            String rewritten = chatClient.prompt()
                    .options(ChatOptions.builder().model(decision.model()).build())
                    .system(system)
                    .user(user)
                    .call()
                    .content();
            long outputTokens = tenantCostService.estimateTokens(rewritten);
            tenantCostService.recordUsage(tenantId, decision.costTier(), decision.model(), inputTokens, outputTokens, "query_rewrite");
            return sanitize(trimmed, rewritten);
        } catch (RuntimeException ex) {
            log.debug("query rewrite fallback to original query: {}", ex.toString());
            return trimmed;
        }
    }

    private String sanitize(String fallback, String rewritten) {
        if (!StringUtils.hasText(rewritten)) {
            return fallback;
        }
        String normalized = rewritten.trim()
                .replaceFirst("^```[a-zA-Z]*", "")
                .replaceFirst("```$", "")
                .trim();
        if (!StringUtils.hasText(normalized)) {
            return fallback;
        }
        if (normalized.length() > MAX_REWRITTEN_QUERY_LENGTH) {
            return normalized.substring(0, MAX_REWRITTEN_QUERY_LENGTH);
        }
        return normalized;
    }
}
