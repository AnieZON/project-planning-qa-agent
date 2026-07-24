package com.enterprise.iqk.job;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import com.enterprise.iqk.domain.vo.JobPlanResponseVO;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import com.enterprise.iqk.job.agent.JobProjectOrchestrator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class JobProjectPlanService {
    private static final int MIN_LEARNING_WEEKS = 1;
    private static final int MAX_LEARNING_WEEKS = 16;
    private static final int MAX_DESIRED_PROJECT_COUNT = 5;
    private static final int MAX_TARGET_ROLES = 8;
    private static final int MAX_SKILLS = 30;
    private static final int MAX_JOBS = 10;
    private static final int MAX_JD_LENGTH = 20_000;
    private static final int MAX_CANDIDATE_URLS = 20;

    private final ObjectMapper objectMapper;
    private final JobProjectOrchestrator orchestrator;

    public JobPlanResponseVO plan(JobPlanRequestVO request) {
        validate(request);
        String taskId = "job-plan-" + UUID.randomUUID().toString().replace("-", "");
        JobProjectOrchestrator.JobWorkflowResult workflow = orchestrator.execute(taskId, request);
        int weeks = normalizeWeeks(request.getLearningWeeks());
        int desiredProjectCount = desiredProjectCount(request);
        return JobPlanResponseVO.builder()
                .ok(1)
                .msg("ok")
                .taskId(taskId)
                .chatId(emptyToDefault(request.getChatId(), taskId))
                .status("WORKFLOW_READY")
                .learningWeeks(weeks)
                .jobCount(request.getJobs() == null ? 0 : request.getJobs().size())
                .skillCount(request.getCurrentSkills() == null ? 0 : request.getCurrentSkills().size())
                .targetRoles(nullToList(request.getTargetRoles()))
                .preferredTechStack(nullToList(request.getPreferredTechStack()))
                .nextSteps(List.of(
                        "JDAnalyzerAgent 将提取岗位 JD 需求。",
                        "SkillGapAgent 将对比岗位要求和当前技能基础。",
                        "ProjectSearchAgent 将按 Redis、本地 MySQL、GitHub 的顺序构建 Top-10 候选项目池。",
                        "ProjectEvaluatorAgent 将对候选项目重排，并筛选出 " + desiredProjectCount + " 个推荐项目。",
                        "LearningPlannerAgent 将按预期学习时间生成学习计划。"
                ))
                .workflowSteps(toWorkflowStepMaps(workflow.steps()))
                .requestSnapshot(buildSnapshot(request, weeks))
                .build();
    }

    public Flux<String> stream(JobPlanRequestVO request) {
        validate(request);
        String taskId = "job-plan-" + UUID.randomUUID().toString().replace("-", "");
        JobProjectOrchestrator.JobWorkflowResult workflow = orchestrator.execute(taskId, request);
        JobPlanResponseVO response = buildResponse(request, taskId, workflow);
        Flux<String> traceFlux = Flux.fromIterable(workflow.steps())
                .map(step -> formatSse("trace", toWorkflowStepMap(step)))
                .delayElements(Duration.ofMillis(120));
        return traceFlux.concatWith(Flux.just(formatSse("done", response)))
                .delayElements(Duration.ofMillis(120));
    }

    private JobPlanResponseVO buildResponse(JobPlanRequestVO request,
                                            String taskId,
                                            JobProjectOrchestrator.JobWorkflowResult workflow) {
        int weeks = normalizeWeeks(request.getLearningWeeks());
        int desiredProjectCount = desiredProjectCount(request);
        return JobPlanResponseVO.builder()
                .ok(1)
                .msg("ok")
                .taskId(taskId)
                .chatId(emptyToDefault(request.getChatId(), taskId))
                .status("WORKFLOW_READY")
                .learningWeeks(weeks)
                .jobCount(request.getJobs() == null ? 0 : request.getJobs().size())
                .skillCount(request.getCurrentSkills() == null ? 0 : request.getCurrentSkills().size())
                .targetRoles(nullToList(request.getTargetRoles()))
                .preferredTechStack(nullToList(request.getPreferredTechStack()))
                .nextSteps(List.of(
                        "已提取岗位需求和技能短板。",
                        "已按缓存、数据库、网络检索构建 Top-10 候选项目池。",
                        "已完成候选项目召回和重排。",
                        "已生成 " + desiredProjectCount + " 个项目的学习计划。"
                ))
                .workflowSteps(toWorkflowStepMaps(workflow.steps()))
                .requestSnapshot(buildSnapshot(request, weeks))
                .build();
    }

    private void validate(JobPlanRequestVO request) {
        if (request == null) {
            throw new IllegalArgumentException("请求参数不能为空");
        }
        boolean hasTarget = request.getTargetRoles() != null
                && request.getTargetRoles().stream().anyMatch(StringUtils::hasText);
        boolean hasJob = request.getJobs() != null && request.getJobs().stream().anyMatch(job ->
                StringUtils.hasText(job.getCompanyName())
                        || StringUtils.hasText(job.getJobTitle())
                        || StringUtils.hasText(job.getJd()));
        if (!hasTarget && !hasJob) {
            throw new IllegalArgumentException("请至少填写目标岗位或岗位 JD");
        }
        if (request.getTargetRoles() != null && request.getTargetRoles().size() > MAX_TARGET_ROLES) {
            throw new IllegalArgumentException("目标岗位数量不能超过 " + MAX_TARGET_ROLES);
        }
        if (request.getCurrentSkills() != null && request.getCurrentSkills().size() > MAX_SKILLS) {
            throw new IllegalArgumentException("当前技能数量不能超过 " + MAX_SKILLS);
        }
        if (request.getJobs() != null && request.getJobs().size() > MAX_JOBS) {
            throw new IllegalArgumentException("岗位 JD 数量不能超过 " + MAX_JOBS);
        }
        if (request.getJobs() != null && request.getJobs().stream()
                .anyMatch(job -> job != null && StringUtils.hasText(job.getJd())
                        && job.getJd().length() > MAX_JD_LENGTH)) {
            throw new IllegalArgumentException("单条岗位 JD 长度不能超过 " + MAX_JD_LENGTH);
        }
        if (request.getCandidateProjectUrls() != null
                && request.getCandidateProjectUrls().size() > MAX_CANDIDATE_URLS) {
            throw new IllegalArgumentException("候选项目链接数量不能超过 " + MAX_CANDIDATE_URLS);
        }
        if (request.getCandidateProjectUrls() != null && request.getCandidateProjectUrls().stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .anyMatch(url -> !url.startsWith("https://github.com/"))) {
            throw new IllegalArgumentException("候选项目链接只支持 https://github.com/{owner}/{repo}");
        }
    }

    private Map<String, Object> buildSnapshot(JobPlanRequestVO request, int weeks) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("targetRoles", nullToList(request.getTargetRoles()));
        snapshot.put("learningWeeks", weeks);
        snapshot.put("desiredProjectCount", desiredProjectCount(request));
        snapshot.put("preferredTechStack", nullToList(request.getPreferredTechStack()));
        snapshot.put("currentSkills", request.getCurrentSkills() == null ? List.of() : request.getCurrentSkills());
        snapshot.put("jobs", request.getJobs() == null ? List.of() : request.getJobs());
        return snapshot;
    }

    private int desiredProjectCount(JobPlanRequestVO request) {
        Integer count = request.getDesiredProjectCount();
        return count == null ? 2 : Math.max(1, Math.min(MAX_DESIRED_PROJECT_COUNT, count));
    }

    private int normalizeWeeks(Integer rawWeeks) {
        return rawWeeks == null ? 8 : Math.max(MIN_LEARNING_WEEKS, Math.min(MAX_LEARNING_WEEKS, rawWeeks));
    }

    private List<Map<String, Object>> toWorkflowStepMaps(List<JobAgentStepResult> steps) {
        return steps.stream().map(this::toWorkflowStepMap).toList();
    }

    private Map<String, Object> toWorkflowStepMap(JobAgentStepResult step) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("step", step.getStep());
        value.put("agentName", step.getAgentName());
        value.put("status", step.getStatus());
        value.put("message", step.getMessage());
        value.put("latencyMs", step.getLatencyMs());
        value.put("output", step.getOutput());
        return value;
    }

    private List<String> nullToList(List<String> values) {
        return values == null ? List.of() : values.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .toList();
    }

    private String emptyToDefault(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private String formatSse(String event, Object payload) {
        return "event: " + event + "\n" + "data: " + toJson(payload) + "\n\n";
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return "{\"ok\":0,\"msg\":\"JSON 序列化失败\"}";
        }
    }
}
