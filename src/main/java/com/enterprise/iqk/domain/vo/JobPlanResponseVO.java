package com.enterprise.iqk.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
@Builder
public class JobPlanResponseVO {
    private Integer ok;
    private String msg;
    private String taskId;
    private String chatId;
    private String status;
    private Integer learningWeeks;
    private Integer jobCount;
    private Integer skillCount;
    private List<String> targetRoles;
    private List<String> preferredTechStack;
    private List<String> nextSteps;
    private List<Map<String, Object>> workflowSteps;
    private Map<String, Object> requestSnapshot;
}
