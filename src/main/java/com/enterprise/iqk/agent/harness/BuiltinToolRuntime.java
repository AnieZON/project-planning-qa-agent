package com.enterprise.iqk.agent.harness;

import com.enterprise.iqk.rag.RagAnswerService;
import com.enterprise.iqk.util.ConversationIdHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
public class BuiltinToolRuntime implements AgentRuntime {
    private static final Set<String> SUPPORTED_ACTIONS = Set.of(
            "rag_search"
    );

    private final RagAnswerService ragAnswerService;

    @Override
    public String source() {
        return "builtin";
    }

    @Override
    public boolean supports(String action) {
        return SUPPORTED_ACTIONS.contains(action);
    }

    @Override
    public AgentObservation execute(AgentAction action) {
        long startedNs = System.nanoTime();
        Object payload = switch (action.action()) {
            case "rag_search" -> executeRagSearch(action);
            default -> Map.of("status", "error", "message", "unsupported action: " + action.action());
        };
        if (payload instanceof Map<?, ?> mapPayload && "error".equals(mapPayload.get("status"))) {
            Object message = mapPayload.get("message");
            return AgentObservation.error(source(), message == null ? "action failed" : String.valueOf(message),
                    elapsedMs(startedNs));
        }
        return AgentObservation.success(source(), payload, elapsedMs(startedNs));
    }

    private Map<String, Object> executeRagSearch(AgentAction action) {
        String query = stringVal(action.actionInput(), "query", action.prompt());
        String conversationId = ConversationIdHelper.build("react", action.chatId());
        RagAnswerService.RagResult result = ragAnswerService.answer(
                query,
                action.tenantId(),
                sanitizeChatId(action.chatId()),
                conversationId,
                action.modelProfile()
        );
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("query", query);
        payload.put("answer", result.getAnswer());
        payload.put("citations", result.getCitations());
        payload.put("evidence", result.getEvidence());
        return payload;
    }

    private String sanitizeChatId(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        return value.replace("'", "");
    }

    private String stringVal(Map<String, Object> input, String key, String fallback) {
        Object raw = input.get(key);
        if (raw == null) {
            return fallback;
        }
        String value = String.valueOf(raw).trim();
        return StringUtils.hasText(value) ? value : fallback;
    }

    private long elapsedMs(long startedNs) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs);
    }
}
