package com.enterprise.iqk.job;

import com.enterprise.iqk.domain.JobAgentProject;
import com.enterprise.iqk.job.github.GitHubProjectAnalyzer;
import com.enterprise.iqk.mapper.JobAgentProjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class JobProjectRepository {
    private final JobAgentProjectMapper mapper;
    private final ObjectMapper objectMapper;

    public JobAgentProject upsertAnalysis(String tenantId,
                                          GitHubProjectAnalyzer.ProjectAnalysis analysis) {
        String normalizedTenant = StringUtils.hasText(tenantId) ? tenantId.trim() : "public";
        JobAgentProject existing = mapper.findByTenantAndUrl(normalizedTenant, analysis.getProjectUrl());
        LocalDateTime now = LocalDateTime.now();
        JobAgentProject record = existing == null ? JobAgentProject.builder()
                .tenantId(normalizedTenant)
                .projectUrl(analysis.getProjectUrl())
                .createdAt(now)
                .build() : existing;

        record.setProjectName(emptyToDefault(analysis.getProjectName(), analysis.getRepo()));
        record.setGithubOwner(analysis.getOwner());
        record.setGithubRepo(analysis.getRepo());
        record.setStatus(emptyToDefault(analysis.getStatus(), "ANALYZED"));
        record.setTechStackJson(toJson(analysis.getTechStack()));
        record.setProjectSummary(analysis.getSummary());
        record.setReadmeSummary(analysis.getSummary());
        record.setAvailableFilesJson(toJson(analysis.getAvailableFiles()));
        record.setFileSignalsJson(toJson(analysis.getFileSignals()));
        record.setErrorMessage(analysis.getErrorMessage());
        record.setLastAnalyzedAt(now);
        record.setUpdatedAt(now);

        if (record.getId() == null) {
            mapper.insert(record);
            return mapper.findByTenantAndUrl(normalizedTenant, analysis.getProjectUrl());
        }
        mapper.updateById(record);
        return record;
    }

    public List<JobAgentProject> latest(String tenantId, int limit) {
        String normalizedTenant = StringUtils.hasText(tenantId) ? tenantId.trim() : "public";
        return mapper.findLatestByTenant(normalizedTenant, Math.max(1, limit));
    }

    public JobAgentProject findById(String tenantId, Long id) {
        if (id == null) {
            return null;
        }
        String normalizedTenant = StringUtils.hasText(tenantId) ? tenantId.trim() : "public";
        return mapper.findByTenantAndId(normalizedTenant, id);
    }

    public JobAgentProject findByUrl(String tenantId, String projectUrl) {
        if (!StringUtils.hasText(projectUrl)) {
            return null;
        }
        String normalizedTenant = StringUtils.hasText(tenantId) ? tenantId.trim() : "public";
        return mapper.findByTenantAndUrl(normalizedTenant, projectUrl.trim());
    }

    public Map<String, Object> toProjectMap(JobAgentProject project) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("projectId", project.getId());
        value.put("projectName", project.getProjectName());
        value.put("projectUrl", project.getProjectUrl());
        value.put("status", project.getStatus());
        value.put("techStack", readStringList(project.getTechStackJson()));
        value.put("summary", project.getProjectSummary());
        value.put("availableFiles", readStringList(project.getAvailableFilesJson()));
        value.put("errorMessage", project.getErrorMessage() == null ? "" : project.getErrorMessage());
        return value;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? List.of() : value);
        } catch (JsonProcessingException e) {
            return "[]";
        }
    }

    private List<String> readStringList(String raw) {
        if (!StringUtils.hasText(raw)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(raw, new TypeReference<List<String>>() {
            });
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private String emptyToDefault(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }
}
