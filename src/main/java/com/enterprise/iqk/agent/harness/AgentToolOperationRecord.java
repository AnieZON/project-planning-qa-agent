package com.enterprise.iqk.agent.harness;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class AgentToolOperationRecord {
    private String operationId;
    private String tenantId;
    private String taskId;
    private String stepId;
    private String toolName;
    private String runtime;
    private String actionInputJson;
    private String prompt;
    private String chatId;
    private String modelProfile;
    private Boolean trustedRuntimeAccess;
    private String idempotencyKey;
    private String requestFingerprint;
    private String status;
    private String resultJson;
    private String errorJson;
    private Integer attemptCount;
    private LocalDateTime nextRetryAt;
    private String compensationAction;
    private String compensationInputJson;
}
