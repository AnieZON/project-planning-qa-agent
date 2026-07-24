package com.enterprise.iqk.job.agent;

import com.enterprise.iqk.llm.ModelRouter;
import com.enterprise.iqk.service.TenantCostService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Map;

@Service
@RequiredArgsConstructor
public class JobAgentLlmJsonService {
    private final ChatClient chatClient;
    private final ModelRouter modelRouter;
    private final TenantCostService tenantCostService;
    private final ObjectMapper objectMapper;

    public Map<String, Object> askJson(JobAgentContext context,
                                       String purpose,
                                       String system,
                                       String user,
                                       int maxOutputTokens) {
        ModelRouter.ModelRouteDecision decision = modelRouter.resolve(
                context.getRequest().getModelProfile(), purpose, context.getTenantId(), context.getTaskId());
        long inputTokens = tenantCostService.estimateTokens(system) + tenantCostService.estimateTokens(user);
        tenantCostService.assertBudget(context.getTenantId(), decision.costTier(), decision.model(), inputTokens, maxOutputTokens);
        String raw = chatClient.prompt()
                .options(ChatOptions.builder().model(decision.model()).build())
                .system(system)
                .user(user)
                .call()
                .content();
        long outputTokens = tenantCostService.estimateTokens(raw);
        tenantCostService.recordUsage(context.getTenantId(), decision.costTier(), decision.model(),
                inputTokens, outputTokens, purpose);
        String json = extractJson(raw);
        if (!StringUtils.hasText(json)) {
            throw new IllegalArgumentException("模型输出不是 JSON");
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("模型 JSON 解析失败");
        }
    }

    public String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }

    private String extractJson(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return "";
        }
        return raw.substring(start, end + 1);
    }
}
