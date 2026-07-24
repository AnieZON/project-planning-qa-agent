package com.enterprise.iqk.agent.harness;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface AgentToolOperationMapper {
    @Select("""
            SELECT operation_id, tenant_id, task_id, step_id, tool_name, runtime, action_input_json,
                   prompt, chat_id, model_profile, trusted_runtime_access, idempotency_key,
                   request_fingerprint, status, result_json, error_json, attempt_count, next_retry_at,
                   compensation_action, compensation_input_json
            FROM agent_tool_operation
            WHERE tenant_id = #{tenantId} AND idempotency_key = #{idempotencyKey}
            """)
    AgentToolOperationRecord findByTenantAndKey(@Param("tenantId") String tenantId,
                                                @Param("idempotencyKey") String idempotencyKey);

    @Select("""
            SELECT operation_id, tenant_id, task_id, step_id, tool_name, runtime, action_input_json,
                   prompt, chat_id, model_profile, trusted_runtime_access, idempotency_key,
                   request_fingerprint, status, result_json, error_json, attempt_count, next_retry_at,
                   compensation_action, compensation_input_json
            FROM agent_tool_operation
            WHERE operation_id = #{operationId}
            """)
    AgentToolOperationRecord findByOperationId(@Param("operationId") String operationId);

    @Select("""
            SELECT operation_id, tenant_id, task_id, step_id, tool_name, runtime, action_input_json,
                   prompt, chat_id, model_profile, trusted_runtime_access, idempotency_key,
                   request_fingerprint, status, result_json, error_json, attempt_count, next_retry_at,
                   compensation_action, compensation_input_json
            FROM agent_tool_operation
            WHERE status = 'RETRY' AND next_retry_at IS NOT NULL AND next_retry_at <= #{now}
            ORDER BY next_retry_at ASC
            LIMIT #{limit}
            """)
    List<AgentToolOperationRecord> findDueRetries(@Param("now") LocalDateTime now, @Param("limit") int limit);

    @Select("""
            SELECT operation_id, tenant_id, task_id, step_id, tool_name, runtime, action_input_json,
                   prompt, chat_id, model_profile, trusted_runtime_access, idempotency_key,
                   request_fingerprint, status, result_json, error_json, attempt_count, next_retry_at,
                   compensation_action, compensation_input_json
            FROM agent_tool_operation
            WHERE status = 'COMPENSATING'
            ORDER BY updated_at ASC
            LIMIT #{limit}
            """)
    List<AgentToolOperationRecord> findCompensating(@Param("limit") int limit);

    @Insert("""
            INSERT INTO agent_tool_operation (
                operation_id, tenant_id, task_id, step_id, tool_name, runtime, action_input_json,
                prompt, chat_id, model_profile, trusted_runtime_access, idempotency_key,
                request_fingerprint, status, compensation_action, compensation_input_json
            ) VALUES (
                #{operationId}, #{tenantId}, #{taskId}, #{stepId}, #{toolName}, #{runtime}, #{actionInputJson},
                #{prompt}, #{chatId}, #{modelProfile}, #{trustedRuntimeAccess}, #{idempotencyKey},
                #{requestFingerprint}, 'RUNNING', #{compensationAction}, #{compensationInputJson}
            )
            """)
    int insertRunning(@Param("operationId") String operationId,
                      @Param("tenantId") String tenantId,
                      @Param("taskId") String taskId,
                      @Param("stepId") String stepId,
                      @Param("toolName") String toolName,
                      @Param("runtime") String runtime,
                      @Param("actionInputJson") String actionInputJson,
                      @Param("prompt") String prompt,
                      @Param("chatId") String chatId,
                      @Param("modelProfile") String modelProfile,
                      @Param("trustedRuntimeAccess") boolean trustedRuntimeAccess,
                      @Param("idempotencyKey") String idempotencyKey,
                      @Param("requestFingerprint") String requestFingerprint,
                      @Param("compensationAction") String compensationAction,
                      @Param("compensationInputJson") String compensationInputJson);

    @Update("""
            UPDATE agent_tool_operation
            SET status = 'RUNNING', attempt_count = attempt_count + 1, next_retry_at = NULL
            WHERE operation_id = #{operationId} AND status IN ('FAILED','RETRY')
            """)
    int markRunningForRetry(@Param("operationId") String operationId);

    @Update("""
            UPDATE agent_tool_operation
            SET status = 'COMPLETED', result_json = #{resultJson}, error_json = NULL, next_retry_at = NULL
            WHERE operation_id = #{operationId}
            """)
    int markCompleted(@Param("operationId") String operationId, @Param("resultJson") String resultJson);

    @Update("""
            UPDATE agent_tool_operation
            SET status = #{status}, error_json = #{errorJson}, next_retry_at = #{nextRetryAt}
            WHERE operation_id = #{operationId}
            """)
    int markFailed(@Param("operationId") String operationId,
                   @Param("status") String status,
                   @Param("errorJson") String errorJson,
                   @Param("nextRetryAt") LocalDateTime nextRetryAt);

    @Update("""
            UPDATE agent_tool_operation
            SET status = #{status}, error_json = #{errorJson}
            WHERE operation_id = #{operationId}
            """)
    int markTerminal(@Param("operationId") String operationId,
                     @Param("status") String status,
                     @Param("errorJson") String errorJson);
}
