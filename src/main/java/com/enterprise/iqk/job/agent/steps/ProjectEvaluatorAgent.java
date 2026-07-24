package com.enterprise.iqk.job.agent.steps;

import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentLlmJsonService;
import com.enterprise.iqk.job.agent.JobAgentReactTraceStep;
import com.enterprise.iqk.job.agent.JobAgentStep;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import com.enterprise.iqk.job.JobProjectHotCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
@Order(50)
@RequiredArgsConstructor
public class ProjectEvaluatorAgent implements JobAgentStep {
    private final JobProjectHotCacheService hotCacheService;
    private final JobAgentLlmJsonService llmJsonService;

    @Override
    public String name() {
        return "ProjectEvaluatorAgent";
    }

    @Override
    public JobAgentStepResult execute(JobAgentContext context) {
        List<Map<String, Object>> projects = projectOutputs(context);
        if (projects.isEmpty()) {
            List<JobAgentReactTraceStep> reactTrace = List.of(traceStep(1,
                    "没有可评分的候选项目，直接结束并等待上游补充候选。",
                    "finish",
                    Map.of(),
                    Map.of("projectCount", 0)));
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("AWAITING_PROJECTS")
                    .message("暂无可评分的候选项目。")
                    .output(Map.of("recommendedProjects", List.of(), "scoredProjects", List.of(), "reactTrace", reactTrace))
                    .build();
        }
        List<JobAgentReactTraceStep> reactTrace = new ArrayList<>();

        List<String> requiredTech = stringList(jdOutput(context).get("requiredTechStack"));
        List<String> aiTech = stringList(jdOutput(context).get("aiTechStack"));
        List<String> backendTech = stringList(jdOutput(context).get("backendTechStack"));
        List<String> infraTech = stringList(jdOutput(context).get("infraTechStack"));
        List<String> learningFocus = stringList(gapOutput(context).get("learningFocus"));
        String jobProfile = String.valueOf(jdOutput(context).getOrDefault("jobProfile", "mixed"));

        int desiredCount = desiredProjectCount(context);
        List<Map<String, Object>> scored = projects.stream()
                .map(project -> scoreProject(project, requiredTech, aiTech, backendTech,
                        infraTech, learningFocus, jobProfile))
                .sorted(Comparator.comparingDouble(ProjectEvaluatorAgent::scoreOf).reversed())
                .toList();
        reactTrace.add(traceStep(1,
                "先用规则评分覆盖 JD 技术栈、技能短板、岗位方向价值和两个月可行性。",
                "score_projects",
                Map.of("projectCount", projects.size(), "jobProfile", jobProfile),
                Map.of("scoredProjectCount", scored.size(), "topScore", scored.isEmpty() ? 0 : scoreOf(scored.get(0)))));
        List<Map<String, Object>> recommended = modelRecommended(context, scored, desiredCount);
        reactTrace.add(traceStep(2,
                "再让模型根据项目互补性、岗位匹配和学习收益对规则分 top 候选做最终重排。",
                "llm_rerank_projects",
                Map.of("desiredProjectCount", desiredCount, "candidateCount", scored.size()),
                Map.of("recommendedProjectUrls", recommended.stream()
                        .map(project -> String.valueOf(project.getOrDefault("projectUrl", "")))
                        .toList())));
        updateHotCache(context, scored, recommended);
        reactTrace.add(traceStep(3,
                "把推荐项目写入热点缓存，把低分项目标记为冷候选，影响后续召回优先级。",
                "update_hot_cache",
                Map.of("recommendedCount", recommended.size()),
                Map.of("lowScoreCount", scored.stream().filter(project -> scoreOf(project) < 35.0).count())));
        reactTrace.add(traceStep(4,
                "评分和最终推荐完成，输出数量严格按前端 desiredProjectCount 控制。",
                "finish",
                Map.of("desiredProjectCount", desiredCount),
                Map.of("recommendationCount", recommended.size())));

        return JobAgentStepResult.builder()
                .agentName(name())
                .status("COMPLETED")
                .message("已对 Top-10 候选项目完成召回后重排，并按所需项目数量输出推荐结果。")
                .output(Map.of(
                        "recommendationCount", recommended.size(),
                        "desiredProjectCount", desiredCount,
                        "recommendedProjects", recommended,
                        "scoredProjects", scored,
                        "scoringPolicy", Map.of(
                                "jdTechCoverage", 45,
                                "skillGapCoverage", 25,
                                "profileValue", 20,
                                "twoMonthFeasibility", 10
                        ),
                        "reactTrace", reactTrace
                ))
                .build();
    }

    private JobAgentReactTraceStep traceStep(int step,
                                             String thought,
                                             String action,
                                             Map<String, Object> actionInput,
                                             Object observation) {
        return JobAgentReactTraceStep.builder()
                .step(step)
                .thought(thought)
                .action(action)
                .actionInput(actionInput)
                .observation(observation)
                .build();
    }

    private List<Map<String, Object>> modelRecommended(JobAgentContext context,
                                                       List<Map<String, Object>> scored,
                                                       int desiredCount) {
        String system = "你是项目推荐重排 Agent。只返回严格 JSON，不要输出解释文字。";
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("request", context.getRequest());
        input.put("jdAnalysis", context.getOutputs().get("JDAnalyzerAgent"));
        input.put("skillGap", context.getOutputs().get("SkillGapAgent"));
        input.put("scoredProjects", scored);
        input.put("desiredProjectCount", desiredCount);
        String user = """
                请从 scoredProjects 中选择最适合用户岗位和学习周期的项目，返回 JSON：
                recommendedProjectUrls: string[]，数量等于 desiredProjectCount，必须来自 scoredProjects；
                rerankReasons: [{projectUrl:string, reason:string}];
                summary: string.
                选择时要匹配岗位方向，并尽量保证项目之间能力互补。

                输入：
                %s
                """.formatted(llmJsonService.toJson(input));
        try {
            Map<String, Object> output = llmJsonService.askJson(context, "job_project_rerank", system, user, 900);
            List<String> urls = stringList(output.get("recommendedProjectUrls"));
            Map<String, String> reasons = reasonByUrl(output.get("rerankReasons"));
            List<Map<String, Object>> result = new ArrayList<>();
            for (String url : urls) {
                scored.stream()
                        .filter(project -> url.equals(String.valueOf(project.getOrDefault("projectUrl", ""))))
                        .findFirst()
                        .ifPresent(project -> {
                            Map<String, Object> copy = new LinkedHashMap<>(project);
                            String reason = reasons.get(url);
                            if (StringUtils.hasText(reason)) {
                                copy.put("recommendationReason", reason);
                            }
                            result.add(copy);
                        });
                if (result.size() >= desiredCount) {
                    return result;
                }
            }
            for (Map<String, Object> project : scored) {
                if (result.size() >= desiredCount) {
                    break;
                }
                String url = String.valueOf(project.getOrDefault("projectUrl", ""));
                boolean exists = result.stream()
                        .anyMatch(item -> url.equals(String.valueOf(item.getOrDefault("projectUrl", ""))));
                if (!exists) {
                    result.add(project);
                }
            }
            return result;
        } catch (RuntimeException ex) {
            return scored.stream().limit(desiredCount).toList();
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> reasonByUrl(Object raw) {
        Map<String, String> reasons = new LinkedHashMap<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Object url = map.get("projectUrl");
                    Object reason = map.get("reason");
                    if (url != null && reason != null) {
                        reasons.put(String.valueOf(url), String.valueOf(reason));
                    }
                }
            }
        }
        return reasons;
    }

    private void updateHotCache(JobAgentContext context,
                                List<Map<String, Object>> scored,
                                List<Map<String, Object>> recommended) {
        for (Map<String, Object> project : recommended) {
            String projectUrl = String.valueOf(project.getOrDefault("projectUrl", ""));
            double boost = Math.max(1.0, scoreOf(project) / 20.0);
            hotCacheService.boost(context.getTenantId(), projectUrl, boost);
        }
        for (Map<String, Object> project : scored) {
            if (scoreOf(project) < 35.0) {
                hotCacheService.markLowScore(
                        context.getTenantId(),
                        String.valueOf(project.getOrDefault("projectUrl", ""))
                );
            }
        }
    }

    private int desiredProjectCount(JobAgentContext context) {
        Integer count = context.getRequest().getDesiredProjectCount();
        if (count == null) {
            return 2;
        }
        return Math.max(1, Math.min(5, count));
    }

    private Map<String, Object> scoreProject(Map<String, Object> project,
                                             List<String> requiredTech,
                                             List<String> aiTech,
                                             List<String> backendTech,
                                             List<String> infraTech,
                                             List<String> learningFocus,
                                             String jobProfile) {
        List<String> projectTech = stringList(project.get("techStack"));
        String projectText = projectText(project, projectTech);
        Set<String> normalizedProjectTech = normalizeSet(projectTech);
        List<String> matchedRequired = matched(requiredTech, normalizedProjectTech);
        List<String> matchedFocus = matched(learningFocus, normalizedProjectTech);
        List<String> matchedAi = matched(aiTech, normalizedProjectTech);
        List<String> matchedBackend = matched(backendTech, normalizedProjectTech);
        List<String> matchedInfra = matched(infraTech, normalizedProjectTech);
        List<String> missingImportant = requiredTech.stream()
                .filter(tech -> !containsTech(normalizedProjectTech, tech)
                        && !projectText.contains(normalize(tech)))
                .limit(8)
                .toList();

        double textCoverage = textCoverage(requiredTech, projectText);
        double jdCoverage = Math.max(ratio(matchedRequired.size(), requiredTech.size()), textCoverage);
        double focusCoverage = ratio(matchedFocus.size(), learningFocus.size());
        double profileValue = profileValue(jobProfile, matchedAi, matchedBackend, matchedInfra, projectTech, projectText);
        double feasibility = feasibility(projectTech, project);
        double score = round(jdCoverage * 45 + focusCoverage * 25 + profileValue * 20 + feasibility * 10);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("projectId", project.getOrDefault("projectId", 0));
        result.put("projectName", project.getOrDefault("projectName", ""));
        result.put("projectUrl", project.getOrDefault("projectUrl", ""));
        result.put("summary", project.getOrDefault("summary", ""));
        result.put("techStack", projectTech);
        result.put("score", score);
        result.put("jdMatchRate", round(jdCoverage));
        result.put("skillGapCoverageRate", round(focusCoverage));
        result.put("profileValueRate", round(profileValue));
        result.put("twoMonthFeasibilityRate", round(feasibility));
        result.put("matchedRequiredTech", matchedRequired);
        result.put("matchedInfraTech", matchedInfra);
        result.put("learningFocusCovered", matchedFocus);
        result.put("missingImportantTech", missingImportant);
        result.put("recommendationReason", buildReason(score, matchedRequired, matchedInfra,
                matchedFocus, missingImportant, feasibility, jobProfile));
        return result;
    }

    private double profileValue(String jobProfile,
                                List<String> matchedAi,
                                List<String> matchedBackend,
                                List<String> matchedInfra,
                                List<String> projectTech,
                                String projectText) {
        if ("ai_infra".equalsIgnoreCase(jobProfile)) {
            double infraMatch = Math.min(1.0, matchedInfra.size() / 4.0);
            double infraSignal = infraSignal(projectText);
            double breadthPart = Math.min(1.0, projectTech.size() / 8.0);
            return round(infraMatch * 0.45 + infraSignal * 0.4 + breadthPart * 0.15);
        }
        double aiPart = Math.min(1.0, matchedAi.size() / 3.0);
        double backendPart = Math.min(1.0, matchedBackend.size() / 5.0);
        double breadthPart = Math.min(1.0, projectTech.size() / 8.0);
        return round(aiPart * 0.45 + backendPart * 0.4 + breadthPart * 0.15);
    }

    private double infraSignal(String text) {
        List<String> signals = List.of("gpu", "cuda", "nccl", "deepspeed", "megatron", "vllm",
                "tensorrt", "triton", "ray", "slurm", "kubernetes", "kserve", "distributedtraining",
                "inferenceserving", "quantization", "moe", "rlhf", "sft", "pretrain",
                "显存", "训练", "推理", "资源调度", "异构集群", "高性能通信", "吞吐", "量化");
        long hits = signals.stream().filter(text::contains).count();
        return Math.min(1.0, hits / 5.0);
    }

    private double feasibility(List<String> projectTech, Map<String, Object> project) {
        double techCount = projectTech.size();
        double base = techCount <= 8 ? 1.0 : techCount <= 14 ? 0.75 : 0.55;
        List<String> files = stringList(project.get("availableFiles"));
        if (files.contains("README.md")) {
            base += 0.1;
        }
        if (files.contains("docker-compose.yml") || files.contains("Dockerfile")) {
            base += 0.1;
        }
        return Math.min(1.0, round(base));
    }

    private String buildReason(double score,
                               List<String> matchedRequired,
                               List<String> matchedInfra,
                               List<String> matchedFocus,
                               List<String> missingImportant,
                               double feasibility,
                               String jobProfile) {
        StringBuilder reason = new StringBuilder();
        reason.append("综合分 ").append(score)
                .append("，匹配 ").append(matchedRequired.size()).append(" 个 JD 技术点");
        if ("ai_infra".equalsIgnoreCase(jobProfile) && !matchedInfra.isEmpty()) {
            reason.append("，包含 Infra 信号：").append(String.join("、", matchedInfra.stream().limit(5).toList()));
        }
        if (!matchedFocus.isEmpty()) {
            reason.append("，覆盖短板：").append(String.join("、", matchedFocus.stream().limit(5).toList()));
        }
        if (!missingImportant.isEmpty()) {
            reason.append("，仍缺少：").append(String.join("、", missingImportant.stream().limit(4).toList()));
        }
        reason.append(feasibility >= 0.8 ? "，适合两个月冲刺学习。" : "，两个月内需要控制学习范围。");
        return reason.toString();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> projectOutputs(JobAgentContext context) {
        Object raw = context.getOutputs().get("ProjectReaderAgent");
        if (raw instanceof Map<?, ?> map) {
            Object projects = map.get("projects");
            if (projects instanceof List<?> list) {
                List<Map<String, Object>> result = new ArrayList<>();
                for (Object item : list) {
                    if (item instanceof Map<?, ?> project) {
                        result.add((Map<String, Object>) project);
                    }
                }
                return result;
            }
        }
        return List.of();
    }

    private Map<String, Object> jdOutput(JobAgentContext context) {
        return mapOutput(context, "JDAnalyzerAgent");
    }

    private Map<String, Object> gapOutput(JobAgentContext context) {
        return mapOutput(context, "SkillGapAgent");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapOutput(JobAgentContext context, String name) {
        Object raw = context.getOutputs().get(name);
        return raw instanceof Map<?, ?> ? (Map<String, Object>) raw : Map.of();
    }

    private List<String> matched(List<String> expected, Set<String> actual) {
        if (expected == null || expected.isEmpty()) {
            return List.of();
        }
        return expected.stream()
                .filter(tech -> containsTech(actual, tech))
                .distinct()
                .toList();
    }

    private boolean containsTech(Set<String> normalizedActual, String expected) {
        String normalized = normalize(expected);
        return StringUtils.hasText(normalized) && normalizedActual.stream()
                .anyMatch(actual -> actual.contains(normalized) || normalized.contains(actual));
    }

    private double textCoverage(List<String> requiredTech, String projectText) {
        if (requiredTech == null || requiredTech.isEmpty()) {
            return 0;
        }
        long hits = requiredTech.stream()
                .map(this::normalize)
                .filter(StringUtils::hasText)
                .filter(projectText::contains)
                .count();
        return ratio((int) hits, requiredTech.size());
    }

    private String projectText(Map<String, Object> project, List<String> projectTech) {
        return normalize(String.join(" ",
                String.valueOf(project.getOrDefault("projectName", "")),
                String.valueOf(project.getOrDefault("summary", "")),
                String.join(" ", projectTech),
                String.join(" ", stringList(project.get("availableFiles")))
        ));
    }

    private Set<String> normalizeSet(List<String> values) {
        Set<String> set = new LinkedHashSet<>();
        for (String value : values) {
            String normalized = normalize(value);
            if (StringUtils.hasText(normalized)) {
                set.add(normalized);
            }
        }
        return set;
    }

    private String normalize(String value) {
        return StringUtils.hasText(value)
                ? value.trim().toLowerCase(Locale.ROOT).replace(".", "").replace("-", "").replace(" ", "")
                : "";
    }

    private double ratio(int numerator, int denominator) {
        return denominator <= 0 ? 0 : Math.min(1.0, numerator * 1.0 / denominator);
    }

    private double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static double scoreOf(Map<String, Object> value) {
        Object score = value.get("score");
        return score instanceof Number number ? number.doubleValue() : 0;
    }

    private List<String> stringList(Object raw) {
        if (raw instanceof List<?> list) {
            return list.stream()
                    .map(String::valueOf)
                    .filter(StringUtils::hasText)
                    .toList();
        }
        return List.of();
    }
}
