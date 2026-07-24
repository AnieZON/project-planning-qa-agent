package com.enterprise.iqk.agent.harness;

import com.enterprise.iqk.config.properties.AgentHarnessProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class AgentHarnessServiceTest {

    @Test
    void executeRoutesAllowedActionToRuntime() {
        HarnessEventRecorder recorder = mock(HarnessEventRecorder.class);
        AgentToolGovernanceRecorder governanceRecorder = mock(AgentToolGovernanceRecorder.class);
        AgentToolOperationService operationService = mock(AgentToolOperationService.class);
        AgentRuntime runtime = new AgentRuntime() {
            @Override
            public String source() {
                return "fake";
            }

            @Override
            public boolean supports(String action) {
                return "rag_search".equals(action);
            }

            @Override
            public AgentObservation execute(AgentAction action) {
                return AgentObservation.success(source(), Map.of("result", "ok"), 5);
            }
        };
        AgentHarnessService service = new AgentHarnessService(
                List.of(runtime),
                new ActionPolicyGuard(new ActionSchemaRegistry(), new AgentHarnessProperties()),
                recorder,
                new HarnessPayloadSanitizer(),
                new SimpleMeterRegistry(),
                governanceRecorder,
                operationService
        );
        AgentAction action = new AgentAction("rag_search", Map.of("query", "prompt"), "prompt",
                "tenant", "chat", "balanced", "task-1", "step-1");
        when(operationService.prepare(any(), any()))
                .thenAnswer(invocation -> AgentToolOperationService.OperationDecision.execute(null, invocation.getArgument(0)));

        AgentObservation observation = service.execute(action);

        assertThat(observation.toMap()).containsEntry("result", "ok");
        verify(recorder).started(action, "fake");
        verify(recorder).completed(action, observation);
        verify(governanceRecorder).record(action, new ActionSchemaRegistry().find("rag_search").orElseThrow(), "fake", observation);
        verifyNoMoreInteractions(recorder);
    }

    @Test
    void executeRejectsUnsupportedActionBeforeRuntime() {
        HarnessEventRecorder recorder = mock(HarnessEventRecorder.class);
        AgentToolGovernanceRecorder governanceRecorder = mock(AgentToolGovernanceRecorder.class);
        AgentToolOperationService operationService = mock(AgentToolOperationService.class);
        AgentRuntime runtime = mock(AgentRuntime.class);
        AgentHarnessService service = new AgentHarnessService(
                List.of(runtime),
                new ActionPolicyGuard(new ActionSchemaRegistry(), new AgentHarnessProperties()),
                recorder,
                new HarnessPayloadSanitizer(),
                new SimpleMeterRegistry(),
                governanceRecorder,
                operationService
        );
        AgentAction action = new AgentAction("run_shell", Map.of(), "prompt",
                "tenant", "chat", "balanced", "task-1", "step-1");

        AgentObservation observation = service.execute(action);

        assertThat(observation.toMap())
                .containsEntry("status", "error")
                .containsEntry("source", "policy")
                .containsEntry("message", "unsupported action: run_shell");
        verify(recorder).completed(action, observation);
        verify(governanceRecorder).record(action, null, "policy", observation);
        verifyNoMoreInteractions(recorder, runtime);
    }

    @Test
    void executeReplaysCompletedIdempotentOperationBeforeRuntime() {
        HarnessEventRecorder recorder = mock(HarnessEventRecorder.class);
        AgentToolGovernanceRecorder governanceRecorder = mock(AgentToolGovernanceRecorder.class);
        AgentToolOperationService operationService = mock(AgentToolOperationService.class);
        AgentRuntime runtime = mock(AgentRuntime.class);
        AgentHarnessService service = new AgentHarnessService(
                List.of(runtime),
                new ActionPolicyGuard(new ActionSchemaRegistry(), new AgentHarnessProperties()),
                recorder,
                new HarnessPayloadSanitizer(),
                new SimpleMeterRegistry(),
                governanceRecorder,
                operationService
        );
        AgentAction action = new AgentAction("rag_search",
                Map.of("query", "project"),
                "prompt", "tenant", "chat", "balanced", "task-1", "step-1");
        AgentObservation replayed = AgentObservation.success("builtin", Map.of("answer", "cached"), 1);
        when(operationService.prepare(any(), any()))
                .thenReturn(AgentToolOperationService.OperationDecision.replay(replayed));

        AgentObservation observation = service.execute(action);

        assertThat(observation.toMap()).containsEntry("answer", "cached");
        verify(recorder).completed(action, observation);
        verify(governanceRecorder).record(any(), any(), org.mockito.ArgumentMatchers.eq("idempotency"), any());
        verifyNoMoreInteractions(runtime);
    }
}
