package com.enterprise.iqk.agent.harness;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class AgentToolRetryWorker {
    private static final int MAX_BATCH_SIZE = 20;

    private final AgentToolOperationMapper operationMapper;
    private final ObjectProvider<AgentHarnessService> harnessServiceProvider;
    private final ObjectMapper objectMapper;

    @Scheduled(fixedDelayString = "${app.agent-harness.retry-scan-delay-ms:5000}")
    public void retryDueOperations() {
        AgentHarnessService harnessService = harnessServiceProvider.getIfAvailable();
        if (harnessService == null) {
            return;
        }
        for (AgentToolOperationRecord record : operationMapper.findDueRetries(LocalDateTime.now(), MAX_BATCH_SIZE)) {
            try {
                harnessService.execute(toAction(record));
            } catch (RuntimeException ex) {
                log.warn("agent tool retry failed: operationId={}, action={}, reason={}",
                        record.getOperationId(), record.getToolName(), ex.getMessage());
            }
        }
    }

    private AgentAction toAction(AgentToolOperationRecord record) {
        return new AgentAction(
                record.getToolName(),
                parseMap(record.getActionInputJson()),
                record.getPrompt(),
                record.getTenantId(),
                record.getChatId(),
                record.getModelProfile(),
                record.getTaskId(),
                record.getStepId(),
                record.getOperationId(),
                record.getIdempotencyKey(),
                Boolean.TRUE.equals(record.getTrustedRuntimeAccess())
        );
    }

    private Map<String, Object> parseMap(String raw) {
        if (!StringUtils.hasText(raw)) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(raw, new TypeReference<Map<String, Object>>() {});
        } catch (Exception ex) {
            return Collections.emptyMap();
        }
    }
}
