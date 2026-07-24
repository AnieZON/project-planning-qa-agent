package com.enterprise.iqk.job.agent;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

@Data
@Builder
public class JobAgentStepResult {
    private int step;
    private String agentName;
    private String status;
    private String message;
    private long latencyMs;
    private Map<String, Object> output;
}
