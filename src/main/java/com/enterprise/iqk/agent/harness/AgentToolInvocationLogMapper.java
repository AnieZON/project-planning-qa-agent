package com.enterprise.iqk.agent.harness;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AgentToolInvocationLogMapper {
    @Insert("""
            INSERT INTO agent_tool_invocation_log (
                tenant_id, task_id, step_id, tool_name, runtime, version, status,
                risk_level, cost_level, error_type, error_code, retryable, latency_ms
            ) VALUES (
                #{tenantId}, #{taskId}, #{stepId}, #{toolName}, #{runtime}, #{version}, #{status},
                #{riskLevel}, #{costLevel}, #{errorType}, #{errorCode}, #{retryable}, #{latencyMs}
            )
            """)
    void insertInvocation(@Param("tenantId") String tenantId,
                          @Param("taskId") String taskId,
                          @Param("stepId") String stepId,
                          @Param("toolName") String toolName,
                          @Param("runtime") String runtime,
                          @Param("version") String version,
                          @Param("status") String status,
                          @Param("riskLevel") String riskLevel,
                          @Param("costLevel") String costLevel,
                          @Param("errorType") String errorType,
                          @Param("errorCode") String errorCode,
                          @Param("retryable") boolean retryable,
                          @Param("latencyMs") long latencyMs);
}
