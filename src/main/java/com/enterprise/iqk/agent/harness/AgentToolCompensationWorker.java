package com.enterprise.iqk.agent.harness;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class AgentToolCompensationWorker {
    private static final int MAX_BATCH_SIZE = 20;

    private final AgentToolOperationMapper operationMapper;
    private final ObjectProvider<AgentHarnessService> harnessServiceProvider;
    private final ObjectMapper objectMapper;

    @Scheduled(fixedDelayString = "${app.agent-harness.compensation-scan-delay-ms:10000}")
    public void compensatePendingOperations() {
        AgentHarnessService harnessService = harnessServiceProvider.getIfAvailable();
        if (harnessService == null) {
            return;
        }
        for (AgentToolOperationRecord record : operationMapper.findCompensating(MAX_BATCH_SIZE)) {
            if (!StringUtils.hasText(record.getCompensationAction())) {
                operationMapper.markTerminal(record.getOperationId(), AgentToolOperationStatus.DEAD_LETTER.name(),
                        "{\"message\":\"missing compensation action\"}");
                continue;
            }
            try {
                AgentObservation observation = harnessService.execute(toCompensationAction(record));
                if (observation.successful()) {
                    operationMapper.markTerminal(record.getOperationId(), AgentToolOperationStatus.ROLLED_BACK.name(),
                            toJson(observation));
                } else {
                    operationMapper.markTerminal(record.getOperationId(), AgentToolOperationStatus.DEAD_LETTER.name(),
                            toJson(observation));
                }
            } catch (RuntimeException ex) {
                log.warn("agent tool compensation failed: operationId={}, compensationAction={}, reason={}",
                        record.getOperationId(), record.getCompensationAction(), ex.getMessage());
                operationMapper.markTerminal(record.getOperationId(), AgentToolOperationStatus.DEAD_LETTER.name(),
                        toJson(Map.of("message", ex.getMessage())));
            }
        }
    }

    private AgentAction toCompensationAction(AgentToolOperationRecord record) {
        return new AgentAction(
                record.getCompensationAction(),
                parseMap(record.getCompensationInputJson()),
                "compensate operation " + record.getOperationId(),
                record.getTenantId(),
                record.getChatId(),
                record.getModelProfile(),
                record.getTaskId(),
                record.getStepId(),
                "comp-" + record.getOperationId(),
                "comp_" + record.getIdempotencyKey(),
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

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "{}";
        }
    }
}
