package com.enterprise.iqk.job.agent;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import lombok.Getter;

import java.util.LinkedHashMap;
import java.util.Map;

@Getter
public class JobAgentContext {
    private final String taskId;
    private final String tenantId;
    private final JobPlanRequestVO request;
    private final Map<String, Object> outputs = new LinkedHashMap<>();

    public JobAgentContext(String taskId, String tenantId, JobPlanRequestVO request) {
        this.taskId = taskId;
        this.tenantId = tenantId;
        this.request = request;
    }

    public void putOutput(String agentName, Object output) {
        outputs.put(agentName, output);
    }
}
