package com.enterprise.iqk.job.agent;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

@Data
@Builder
public class JobAgentReactTraceStep {
    private int step;
    private String thought;
    private String action;
    private Map<String, Object> actionInput;
    private Object observation;
}
