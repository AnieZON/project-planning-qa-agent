package com.enterprise.iqk.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
@Builder
public class JobProjectQaResponseVO {
    private int ok;
    private String msg;
    private Long projectId;
    private String projectName;
    private String projectUrl;
    private String question;
    private String answer;
    private List<String> citations;
    private List<String> evidence;
    private Map<String, Object> projectContext;
}
