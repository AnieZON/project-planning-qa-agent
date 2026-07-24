package com.enterprise.iqk.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("job_agent_project")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobAgentProject {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private String projectName;
    private String projectUrl;
    private String githubOwner;
    private String githubRepo;
    private String status;
    private String techStackJson;
    private String projectSummary;
    private String readmeSummary;
    private String availableFilesJson;
    private String fileSignalsJson;
    private String errorMessage;
    private LocalDateTime lastAnalyzedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
