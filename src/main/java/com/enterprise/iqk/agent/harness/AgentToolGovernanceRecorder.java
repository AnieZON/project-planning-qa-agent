package com.enterprise.iqk.agent.harness;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AgentToolGovernanceRecorder {
    private final AgentToolInvocationLogMapper invocationLogMapper;

    public void record(AgentAction action, ActionSchema schema, String runtime, AgentObservation observation) {
        try {
            invocationLogMapper.insertInvocation(
                    action == null ? "" : action.tenantId(),
                    action == null ? "" : action.taskId(),
                    action == null ? "" : action.stepId(),
                    action == null ? "unknown" : action.action(),
                    runtime,
                    schema == null ? "unknown" : schema.version(),
                    observation.status(),
                    schema == null ? "unknown" : schema.riskLevel(),
                    schema == null ? "unknown" : schema.costLevel(),
                    observation.errorType(),
                    observation.errorCode(),
                    observation.retryable(),
                    observation.latencyMs()
            );
        } catch (RuntimeException ex) {
            log.debug("Failed to record agent tool invocation: {}", ex.getMessage());
        }
    }
}
