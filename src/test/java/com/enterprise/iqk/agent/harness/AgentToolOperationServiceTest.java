package com.enterprise.iqk.agent.harness;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentToolOperationServiceTest {
    private final AgentToolOperationMapper mapper = mock(AgentToolOperationMapper.class);
    private final AgentToolOperationService service = new AgentToolOperationService(mapper, new ObjectMapper());
    private final ActionSchema writeSchema = new ActionSchema(
            "add_course_reservation",
            "builtin",
            Set.of("course", "studentName", "contactInfo", "school"),
            Set.of(),
            Set.of("contactInfo"),
            "write",
            false
    );

    @Test
    void preparesFirstWriteOperationByInsertingRunningRecord() {
        AgentAction action = reservationAction("key-1", "Java");

        AgentToolOperationService.OperationDecision decision = service.prepare(action, writeSchema);

        assertThat(decision.type()).isEqualTo(AgentToolOperationService.OperationDecisionType.EXECUTE);
        assertThat(decision.action().idempotencyKey()).isEqualTo("key-1");
        assertThat(decision.operationId()).startsWith("op-");
        verify(mapper).insertRunning(anyString(), eq("tenant"), eq("task-1"), eq("step-1"),
                eq("add_course_reservation"), eq("builtin"), anyString(), eq("prompt"), eq("chat"),
                eq("balanced"), eq(false), eq("key-1"), anyString(), eq(""), eq("{}"));
    }

    @Test
    void replaysCompletedOperationWithoutExecutingRuntimeAgain() throws Exception {
        AgentObservation stored = AgentObservation.success("builtin", Map.of("reservationId", "r-1"), 3);
        AgentToolOperationRecord record = record("COMPLETED", "key-1", fingerprint(reservationAction("key-1", "Java")), stored);
        when(mapper.findByTenantAndKey("tenant", "key-1")).thenReturn(record);

        AgentToolOperationService.OperationDecision decision = service.prepare(reservationAction("key-1", "Java"), writeSchema);

        assertThat(decision.type()).isEqualTo(AgentToolOperationService.OperationDecisionType.REPLAY);
        assertThat(decision.observation().toMap()).containsEntry("reservationId", "r-1");
    }

    @Test
    void rejectsSameIdempotencyKeyWithDifferentRequestFingerprint() throws Exception {
        AgentToolOperationRecord record = record("COMPLETED", "key-1", "different-fingerprint", null);
        when(mapper.findByTenantAndKey("tenant", "key-1")).thenReturn(record);

        AgentToolOperationService.OperationDecision decision = service.prepare(reservationAction("key-1", "Python"), writeSchema);

        assertThat(decision.type()).isEqualTo(AgentToolOperationService.OperationDecisionType.BLOCKED);
        assertThat(decision.observation().errorCode()).isEqualTo("idempotency_key_conflict");
    }

    @Test
    void schedulesRetryForRetryableFailureBeforeMaxAttempts() {
        ActionSchema retryableSchema = retryable(writeSchema);
        AgentToolOperationRecord record = new AgentToolOperationRecord();
        record.setOperationId("op-1");
        record.setAttemptCount(0);
        when(mapper.findByOperationId("op-1")).thenReturn(record);

        service.failOrRetry("op-1", retryableSchema,
                AgentObservation.error("mcp", "network", "timeout", "timeout", true, 10));

        verify(mapper).markFailed(eq("op-1"), eq("RETRY"), anyString(), any());
    }

    @Test
    void sendsNonCompensableDeterministicFailureToDeadLetter() {
        service.failOrRetry("op-1", writeSchema,
                AgentObservation.error("builtin", "validation", "invalid_input", "bad", false, 10));

        verify(mapper).markTerminal(eq("op-1"), eq("DEAD_LETTER"), anyString());
    }

    private AgentAction reservationAction(String idempotencyKey, String course) {
        return new AgentAction(
                "add_course_reservation",
                Map.of("course", course, "studentName", "A", "contactInfo", "c", "school", "S"),
                "prompt",
                "tenant",
                "chat",
                "balanced",
                "task-1",
                "step-1",
                "",
                idempotencyKey,
                false
        );
    }

    private AgentToolOperationRecord record(String status,
                                            String idempotencyKey,
                                            String requestFingerprint,
                                            AgentObservation observation) throws Exception {
        AgentToolOperationRecord record = new AgentToolOperationRecord();
        record.setOperationId("op-1");
        record.setTenantId("tenant");
        record.setIdempotencyKey(idempotencyKey);
        record.setRequestFingerprint(requestFingerprint);
        record.setStatus(status);
        if (observation != null) {
            record.setResultJson(new ObjectMapper().writeValueAsString(observation));
        }
        return record;
    }

    private String fingerprint(AgentAction action) {
        return service.requestFingerprint(action);
    }

    private ActionSchema retryable(ActionSchema schema) {
        return new ActionSchema(
                schema.action(),
                schema.name(),
                schema.description(),
                schema.runtime(),
                schema.parameters(),
                schema.outputSchema(),
                schema.errorSchema(),
                schema.sensitiveFields(),
                schema.version(),
                schema.riskLevel(),
                schema.costLevel(),
                schema.trustedOnly(),
                schema.idempotent(),
                schema.parallelizable(),
                schema.enabled(),
                schema.rolloutPercent(),
                schema.timeoutMs(),
                ActionRetryPolicy.transientErrors(),
                schema.compensationSchema(),
                schema.domains(),
                schema.permissionMetadata()
        );
    }
}
