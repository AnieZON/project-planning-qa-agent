package com.enterprise.iqk.agent.harness;

import com.enterprise.iqk.security.TenantContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
@RequiredArgsConstructor
public class AgentToolOperationService {
    private final AgentToolOperationMapper operationMapper;
    private final ObjectMapper objectMapper;

    public OperationDecision prepare(AgentAction action, ActionSchema schema) {
        if (!requiresIdempotency(schema)) {
            return OperationDecision.execute(null, action);
        }
        String tenantId = TenantContext.normalize(action.tenantId());
        String fingerprint = requestFingerprint(action);
        String idempotencyKey = StringUtils.hasText(action.idempotencyKey())
                ? action.idempotencyKey()
                : defaultIdempotencyKey(action, fingerprint);
        AgentToolOperationRecord existing = operationMapper.findByTenantAndKey(tenantId, idempotencyKey);
        if (existing != null) {
            return decisionForExisting(existing, action, fingerprint);
        }

        String operationId = StringUtils.hasText(action.operationId())
                ? action.operationId()
                : "op-" + UUID.randomUUID().toString().replace("-", "");
        try {
            operationMapper.insertRunning(
                    operationId,
                    tenantId,
                    action.taskId(),
                    action.stepId(),
                    action.action(),
                    schema.runtime(),
                    toJson(action.actionInput()),
                    action.prompt(),
                    action.chatId(),
                    action.modelProfile(),
                    action.trustedRuntimeAccess(),
                    idempotencyKey,
                    fingerprint,
                    schema.compensationSchema().compensationAction(),
                    "{}"
            );
            return OperationDecision.execute(operationId, withIdempotency(action, operationId, idempotencyKey));
        } catch (DuplicateKeyException ignored) {
            AgentToolOperationRecord duplicate = operationMapper.findByTenantAndKey(tenantId, idempotencyKey);
            return decisionForExisting(duplicate, action, fingerprint);
        }
    }

    public void complete(String operationId, AgentObservation observation) {
        if (!StringUtils.hasText(operationId)) {
            return;
        }
        if (observation.successful()) {
            operationMapper.markCompleted(operationId, toJson(observation));
            return;
        }
        operationMapper.markFailed(operationId, AgentToolOperationStatus.FAILED.name(), toJson(observation), null);
    }

    public void failOrRetry(String operationId, ActionSchema schema, AgentObservation observation) {
        if (!StringUtils.hasText(operationId)) {
            return;
        }
        boolean retryable = observation.retryable() || schema.retryPolicy().retryable();
        if (!retryable) {
            markCompensationOrDeadLetter(operationId, schema, observation);
            return;
        }
        AgentToolOperationRecord record = findByOperationId(operationId);
        int attempts = record == null || record.getAttemptCount() == null ? 1 : record.getAttemptCount() + 1;
        if (attempts >= schema.retryPolicy().maxAttempts()) {
            markCompensationOrDeadLetter(operationId, schema, observation);
            return;
        }
        operationMapper.markFailed(operationId, AgentToolOperationStatus.RETRY.name(), toJson(observation),
                LocalDateTime.now().plusNanos(nextRetryDelayMs(schema.retryPolicy(), attempts) * 1_000_000));
    }

    private OperationDecision decisionForExisting(AgentToolOperationRecord existing,
                                                  AgentAction action,
                                                  String fingerprint) {
        if (existing == null) {
            return OperationDecision.blocked(AgentObservation.error(
                    "idempotency", "idempotency", "operation_race",
                    "operation is being created by another request", true, 0));
        }
        if (!fingerprint.equals(existing.getRequestFingerprint())) {
            return OperationDecision.blocked(AgentObservation.error(
                    "idempotency", "idempotency", "idempotency_key_conflict",
                    "idempotency key was reused with different action input", false, 0));
        }
        AgentToolOperationStatus status = AgentToolOperationStatus.valueOf(existing.getStatus());
        if (status == AgentToolOperationStatus.COMPLETED) {
            return OperationDecision.replay(readObservation(existing.getResultJson()));
        }
        if (status == AgentToolOperationStatus.FAILED || status == AgentToolOperationStatus.RETRY) {
            int updated = operationMapper.markRunningForRetry(existing.getOperationId());
            if (updated > 0) {
                return OperationDecision.execute(existing.getOperationId(),
                        withIdempotency(action, existing.getOperationId(), existing.getIdempotencyKey()));
            }
        }
        return OperationDecision.blocked(AgentObservation.partial(
                "idempotency",
                Map.of("operationId", existing.getOperationId(), "operationStatus", existing.getStatus()),
                "operation is already " + existing.getStatus(),
                0
        ));
    }

    private void markCompensationOrDeadLetter(String operationId, ActionSchema schema, AgentObservation observation) {
        AgentToolOperationStatus status = schema.compensationSchema().compensable()
                ? AgentToolOperationStatus.COMPENSATING
                : AgentToolOperationStatus.DEAD_LETTER;
        operationMapper.markTerminal(operationId, status.name(), toJson(observation));
    }

    private AgentToolOperationRecord findByOperationId(String operationId) {
        if (!StringUtils.hasText(operationId)) {
            return null;
        }
        return operationMapper.findByOperationId(operationId);
    }

    private boolean requiresIdempotency(ActionSchema schema) {
        if (schema == null) {
            return false;
        }
        return !schema.idempotent()
                || schema.trustedOnly()
                || "write".equals(schema.riskLevel())
                || "external".equals(schema.riskLevel())
                || "shell".equals(schema.riskLevel());
    }

    private AgentAction withIdempotency(AgentAction action, String operationId, String idempotencyKey) {
        return new AgentAction(
                action.action(),
                action.actionInput(),
                action.prompt(),
                action.tenantId(),
                action.chatId(),
                action.modelProfile(),
                action.taskId(),
                action.stepId(),
                operationId,
                idempotencyKey,
                action.trustedRuntimeAccess()
        );
    }

    private String defaultIdempotencyKey(AgentAction action, String fingerprint) {
        if (StringUtils.hasText(action.taskId()) && StringUtils.hasText(action.stepId())) {
            return "agt_" + sha256(action.tenantId() + "|" + action.taskId() + "|" + action.stepId()
                    + "|" + action.action() + "|" + fingerprint);
        }
        return "agt_" + fingerprint;
    }

    String requestFingerprint(AgentAction action) {
        Map<String, Object> material = new LinkedHashMap<>();
        material.put("action", action.action());
        material.put("tenantId", TenantContext.normalize(action.tenantId()));
        material.put("actionInput", normalize(action.actionInput()));
        return sha256(toJson(material));
    }

    private Object normalize(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            map.forEach((key, item) -> sorted.put(String.valueOf(key), normalize(item)));
            return sorted;
        }
        if (value instanceof Iterable<?> iterable) {
            java.util.List<Object> normalized = new java.util.ArrayList<>();
            for (Object item : iterable) {
                normalized.add(normalize(item));
            }
            return normalized;
        }
        return value;
    }

    private AgentObservation readObservation(String raw) {
        if (!StringUtils.hasText(raw)) {
            return AgentObservation.partial("idempotency", Map.of(), "completed operation has no stored result", 0);
        }
        try {
            return objectMapper.readValue(raw, AgentObservation.class);
        } catch (JsonProcessingException ex) {
            return AgentObservation.partial("idempotency", Map.of("storedResult", raw),
                    "completed operation result could not be deserialized", 0);
        }
    }

    private long nextRetryDelayMs(ActionRetryPolicy retryPolicy, int attempt) {
        long exponential = retryPolicy.baseDelayMs() * (1L << Math.min(attempt, 20));
        long bounded = Math.min(retryPolicy.maxDelayMs(), exponential);
        long jitter = (long) (bounded * retryPolicy.jitterRatio() * ThreadLocalRandom.current().nextDouble());
        return bounded + jitter;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("sha256 unavailable", ex);
        }
    }

    public record OperationDecision(
            OperationDecisionType type,
            String operationId,
            AgentAction action,
            AgentObservation observation
    ) {
        static OperationDecision execute(String operationId, AgentAction action) {
            return new OperationDecision(OperationDecisionType.EXECUTE, operationId, action, null);
        }

        static OperationDecision replay(AgentObservation observation) {
            return new OperationDecision(OperationDecisionType.REPLAY, "", null, observation);
        }

        static OperationDecision blocked(AgentObservation observation) {
            return new OperationDecision(OperationDecisionType.BLOCKED, "", null, observation);
        }
    }

    public enum OperationDecisionType {
        EXECUTE,
        REPLAY,
        BLOCKED
    }
}
