package com.enterprise.iqk.agent.harness;

import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

public record AgentObservation(
        String status,
        String source,
        Object payload,
        String errorMessage,
        String errorType,
        String errorCode,
        boolean retryable,
        Map<String, Object> metadata,
        long latencyMs
) {
    public AgentObservation(String status, String source, Object payload, String errorMessage, long latencyMs) {
        this(status, source, payload, errorMessage, "", "", false, Map.of(), latencyMs);
    }

    public AgentObservation {
        status = normalizeStatus(status);
        source = StringUtils.hasText(source) ? source : "unknown";
        payload = payload == null ? Map.of() : payload;
        errorMessage = StringUtils.hasText(errorMessage) ? errorMessage : "";
        errorType = StringUtils.hasText(errorType) ? errorType : "";
        errorCode = StringUtils.hasText(errorCode) ? errorCode : "";
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        latencyMs = Math.max(0, latencyMs);
    }

    public static AgentObservation success(String source, Object payload, long latencyMs) {
        return new AgentObservation("success", source, payload, "", "", "", false, Map.of(), latencyMs);
    }

    public static AgentObservation empty(String source, Object payload, long latencyMs) {
        return new AgentObservation("empty", source, payload, "", "", "", false, Map.of(), latencyMs);
    }

    public static AgentObservation partial(String source, Object payload, String message, long latencyMs) {
        return new AgentObservation("partial", source, payload, message, "", "", false, Map.of(), latencyMs);
    }

    public static AgentObservation error(String source, String errorMessage, long latencyMs) {
        return error(source, "runtime", "action_error", errorMessage, false, latencyMs);
    }

    public static AgentObservation error(String source,
                                         String errorType,
                                         String errorCode,
                                         String errorMessage,
                                         boolean retryable,
                                         long latencyMs) {
        return new AgentObservation("error", source, Map.of(), errorMessage, errorType, errorCode, retryable, Map.of(), latencyMs);
    }

    public boolean successful() {
        return "success".equals(status) || "empty".equals(status) || "partial".equals(status);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", status);
        if (payload instanceof Map<?, ?> mapPayload) {
            Object payloadStatus = mapPayload.get("status");
            if (payloadStatus != null) {
                result.put("status", payloadStatus);
            }
            mapPayload.forEach((key, value) -> {
                if (key != null && !"status".equals(String.valueOf(key))) {
                    result.put(String.valueOf(key), value);
                }
            });
        } else {
            result.put("result", payload);
        }
        result.put("source", source);
        result.put("latencyMs", latencyMs);
        if (!metadata.isEmpty()) {
            result.put("metadata", metadata);
        }
        if (StringUtils.hasText(errorMessage)) {
            result.put("message", errorMessage);
            result.put("error", Map.of(
                    "type", StringUtils.hasText(errorType) ? errorType : "runtime",
                    "code", StringUtils.hasText(errorCode) ? errorCode : "action_error",
                    "message", errorMessage,
                    "retryable", retryable
            ));
        }
        return result;
    }

    private static String normalizeStatus(String value) {
        if (!StringUtils.hasText(value)) {
            return "success";
        }
        return switch (value) {
            case "success", "error", "empty", "partial" -> value;
            default -> "partial";
        };
    }
}
