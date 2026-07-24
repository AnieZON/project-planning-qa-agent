package com.enterprise.iqk.agent.harness;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class AgentHarnessService {
    private final List<AgentRuntime> runtimes;
    private final ActionPolicyGuard policyGuard;
    private final HarnessEventRecorder eventRecorder;
    private final HarnessPayloadSanitizer payloadSanitizer;
    private final MeterRegistry meterRegistry;
    private final AgentToolGovernanceRecorder governanceRecorder;
    private final AgentToolOperationService operationService;

    public AgentObservation execute(AgentAction action) {
        long startedNs = System.nanoTime();
        ActionPolicyDecision decision = policyGuard.evaluate(action);
        if (!decision.allowed()) {
            AgentObservation observation = AgentObservation.error(
                    "policy",
                    "policy",
                    decision.code(),
                    decision.message(),
                    false,
                    elapsedMs(startedNs)
            );
            eventRecorder.completed(action, observation);
            recordMetrics(action, decision.schema(), "policy", observation, startedNs);
            governanceRecorder.record(action, decision.schema(), "policy", observation);
            return observation;
        }

        AgentToolOperationService.OperationDecision operationDecision =
                operationService.prepare(action, decision.schema());
        if (operationDecision.type() == AgentToolOperationService.OperationDecisionType.REPLAY
                || operationDecision.type() == AgentToolOperationService.OperationDecisionType.BLOCKED) {
            AgentObservation observation = payloadSanitizer.limitObservation(operationDecision.observation());
            eventRecorder.completed(action, observation);
            recordMetrics(action, decision.schema(), "idempotency", observation, startedNs);
            governanceRecorder.record(action, decision.schema(), "idempotency", observation);
            return observation;
        }
        AgentAction executableAction = operationDecision.action();

        AgentRuntime runtime = runtimes.stream()
                .filter(candidate -> candidate.supports(executableAction.action()))
                .findFirst()
                .orElse(null);
        if (runtime == null) {
            AgentObservation observation = AgentObservation.error(
                    "runtime",
                    "runtime",
                    "runtime_not_found",
                    "no runtime for action: " + executableAction.action(),
                    false,
                    elapsedMs(startedNs)
            );
            eventRecorder.completed(executableAction, observation);
            recordMetrics(action, decision.schema(), "runtime", observation, startedNs);
            governanceRecorder.record(executableAction, decision.schema(), "runtime", observation);
            operationService.failOrRetry(operationDecision.operationId(), decision.schema(), observation);
            return observation;
        }

        eventRecorder.started(executableAction, runtime.source());
        AgentObservation observation;
        try {
            observation = runtime.execute(executableAction);
        } catch (RuntimeException ex) {
            observation = AgentObservation.error(runtime.source(), "runtime", "action_exception",
                    "action failed: " + ex.getMessage(), false, elapsedMs(startedNs));
        }
        observation = payloadSanitizer.limitObservation(observation);
        if (observation.successful()) {
            operationService.complete(operationDecision.operationId(), observation);
        } else {
            operationService.failOrRetry(operationDecision.operationId(), decision.schema(), observation);
        }
        eventRecorder.completed(executableAction, observation);
        recordMetrics(executableAction, decision.schema(), runtime.source(), observation, startedNs);
        governanceRecorder.record(executableAction, decision.schema(), runtime.source(), observation);
        return observation;
    }

    private long elapsedMs(long startedNs) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs);
    }

    private void recordMetrics(AgentAction action,
                               ActionSchema schema,
                               String runtime,
                               AgentObservation observation,
                               long startedNs) {
        String actionName = action == null ? "unknown" : action.action();
        String riskLevel = schema == null ? "unknown" : schema.riskLevel();
        String costLevel = schema == null ? "unknown" : schema.costLevel();
        Timer.builder("agent.tool.invocation.latency")
                .tag("action", actionName)
                .tag("runtime", runtime)
                .tag("status", observation.status())
                .tag("riskLevel", riskLevel)
                .tag("costLevel", costLevel)
                .register(meterRegistry)
                .record(System.nanoTime() - startedNs, TimeUnit.NANOSECONDS);
        Counter.builder("agent.tool.invocation.count")
                .tag("action", actionName)
                .tag("runtime", runtime)
                .tag("status", observation.status())
                .tag("riskLevel", riskLevel)
                .tag("costLevel", costLevel)
                .register(meterRegistry)
                .increment();
    }
}
