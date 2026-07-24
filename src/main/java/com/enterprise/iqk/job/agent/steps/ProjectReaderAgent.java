package com.enterprise.iqk.job.agent.steps;

import com.enterprise.iqk.job.JobProjectHotCacheService;
import com.enterprise.iqk.job.JobProjectDocumentIngestionService;
import com.enterprise.iqk.job.JobProjectRepository;
import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentLlmJsonService;
import com.enterprise.iqk.job.agent.JobAgentReactTraceStep;
import com.enterprise.iqk.job.agent.JobAgentStep;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import com.enterprise.iqk.job.github.GitHubProjectAnalyzer;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
@Order(40)
@RequiredArgsConstructor
public class ProjectReaderAgent implements JobAgentStep {
    private static final int MAX_NETWORK_DEEP_READS = 1;

    private final GitHubProjectAnalyzer gitHubProjectAnalyzer;
    private final JobProjectRepository jobProjectRepository;
    private final JobProjectHotCacheService hotCacheService;
    private final JobProjectDocumentIngestionService documentIngestionService;
    private final JobAgentLlmJsonService llmJsonService;

    @Override
    public String name() {
        return "ProjectReaderAgent";
    }

    @Override
    public JobAgentStepResult execute(JobAgentContext context) {
        Map<String, Map<String, Object>> merged = new LinkedHashMap<>();
        List<JobAgentReactTraceStep> reactTrace = new ArrayList<>();
        if (!isAiInfra(context) && !isCppSystems(context)) {
            addRecalledProjects(context, merged);
        }
        reactTrace.add(traceStep(1,
                "先合并上游召回的本地项目，避免重复联网读取已有资料。",
                "merge_recalled_projects",
                Map.of("candidateUrls", candidateUrls(context)),
                Map.of("mergedProjectCount", merged.size())));

        List<String> urlsToRead = candidateUrls(context).stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .filter(url -> !merged.containsKey(url))
                .limit(maxNetworkDeepReads(context))
                .toList();
        List<GitHubProjectAnalyzer.ProjectAnalysis> analyses = gitHubProjectAnalyzer.analyzeUrls(urlsToRead);
        reactTrace.add(traceStep(2,
                "根据岗位方向和已有资料缺口，选择少量候选项目做 GitHub 深读。",
                "read_project_files",
                Map.of("urlsToRead", urlsToRead, "maxNetworkDeepReads", maxNetworkDeepReads(context)),
                Map.of("analysisCount", analyses.size())));
        int ingestedChunks = 0;
        for (GitHubProjectAnalyzer.ProjectAnalysis analysis : analyses) {
            var record = jobProjectRepository.upsertAnalysis(context.getTenantId(), analysis);
            ingestedChunks += documentIngestionService.ingestAnalysis(context.getTenantId(), analysis);
            hotCacheService.boost(context.getTenantId(), analysis.getProjectUrl(), 2.0);
            if (record != null) {
                merged.putIfAbsent(analysis.getProjectUrl(), jobProjectRepository.toProjectMap(record));
            }
        }
        reactTrace.add(traceStep(3,
                "把深读得到的项目文件切片并同步写入 pgvector 与 PostgreSQL 关键词检索表。",
                "ingest_project_chunks",
                Map.of("analysisCount", analyses.size()),
                Map.of("ingestedChunks", ingestedChunks)));
        for (String url : candidateUrls(context)) {
            if (merged.size() >= 10) {
                break;
            }
            String normalizedUrl = StringUtils.hasText(url) ? url.trim() : "";
            if (StringUtils.hasText(normalizedUrl) && !merged.containsKey(normalizedUrl)) {
                merged.put(normalizedUrl, lightweightProject(normalizedUrl));
            }
        }
        if (isAiInfra(context) || isCppSystems(context)) {
            addRecalledProjects(context, merged);
        }

        List<Map<String, Object>> projects = modelEnrichedProjects(context, merged.values().stream().limit(10).toList());
        reactTrace.add(traceStep(4,
                "基于已读上下文补全项目理解信息，为后续评分 Agent 提供结构化候选。",
                "enrich_project_understanding",
                Map.of("mergedProjectCount", merged.size()),
                Map.of("projectCount", projects.size())));
        if (projects.isEmpty()) {
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("AWAITING_CANDIDATE_PROJECTS")
                    .message("未召回到可读取的候选 GitHub 项目。")
                    .output(Map.of("projects", List.of(), "readFromNetwork", 0, "reactTrace", reactTrace))
                    .build();
        }
        reactTrace.add(traceStep(5,
                "项目阅读完成，交给评分 Agent 根据 JD、技能短板和证据进行推荐。",
                "finish",
                Map.of("candidateLimit", 10),
                Map.of("projectCount", projects.size())));
        return JobAgentStepResult.builder()
                .agentName(name())
                .status("COMPLETED")
                .message("已合并缓存/数据库项目，并读取网络检索补充项目，形成可评分候选池。")
                .output(Map.of(
                        "projects", projects,
                        "candidateCount", projects.size(),
                        "readFromNetwork", analyses.size(),
                        "ingestedChunks", ingestedChunks,
                        "understandingMode", "llm_first_with_rule_fallback",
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

    private List<Map<String, Object>> modelEnrichedProjects(JobAgentContext context,
                                                            List<Map<String, Object>> projects) {
        if (projects.isEmpty()) {
            return projects;
        }
        String system = "你是开源项目阅读 Agent。只返回严格 JSON，不要输出解释文字。";
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("request", context.getRequest());
        input.put("jdAnalysis", context.getOutputs().get("JDAnalyzerAgent"));
        input.put("skillGap", context.getOutputs().get("SkillGapAgent"));
        input.put("projects", projects);
        String user = """
                请根据岗位 JD、技能差距和候选项目的 URL/README 摘要，补全项目理解信息。
                返回 JSON：
                projects: [{
                  projectUrl: string,
                  projectName: string,
                  techStack: string[],
                  summary: string,
                  fitReason: string,
                  learningValue: string,
                  risk: string
                }]

                要求：
                1. projectUrl 必须来自输入 projects。
                2. 不要强行塞入 JD 没有要求的 Java/Spring/RAG 等技术。
                3. 对 AI Infra、C++、后端、AI 应用等方向要按 JD 真实内容判断。
                4. 如果信息不足，可以根据项目名和仓库 URL 做谨慎推断，并在 risk 中说明。

                输入：
                %s
                """.formatted(llmJsonService.toJson(input));
        try {
            Map<String, Object> output = llmJsonService.askJson(context, "job_project_reader", system, user, 1400);
            Map<String, Map<String, Object>> enrichedByUrl = enrichedByUrl(output.get("projects"));
            List<Map<String, Object>> result = new ArrayList<>();
            for (Map<String, Object> project : projects) {
                String url = String.valueOf(project.getOrDefault("projectUrl", ""));
                Map<String, Object> enriched = enrichedByUrl.get(url);
                if (enriched == null) {
                    result.add(project);
                    continue;
                }
                Map<String, Object> merged = new LinkedHashMap<>(project);
                copyIfPresent(enriched, merged, "projectName");
                copyIfPresent(enriched, merged, "techStack");
                copyIfPresent(enriched, merged, "summary");
                copyIfPresent(enriched, merged, "fitReason");
                copyIfPresent(enriched, merged, "learningValue");
                copyIfPresent(enriched, merged, "risk");
                merged.put("understandingSource", "llm");
                result.add(merged);
            }
            return result;
        } catch (RuntimeException ex) {
            return projects;
        }
    }

    private Map<String, Map<String, Object>> enrichedByUrl(Object raw) {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Object url = map.get("projectUrl");
                    if (url != null && StringUtils.hasText(String.valueOf(url))) {
                        Map<String, Object> normalized = new LinkedHashMap<>();
                        for (Map.Entry<?, ?> entry : map.entrySet()) {
                            if (entry.getKey() != null) {
                                normalized.put(String.valueOf(entry.getKey()), entry.getValue());
                            }
                        }
                        result.put(String.valueOf(url), normalized);
                    }
                }
            }
        }
        return result;
    }

    private void copyIfPresent(Map<String, Object> source, Map<String, Object> target, String key) {
        Object value = source.get(key);
        if (value == null) {
            return;
        }
        if (value instanceof String text && !StringUtils.hasText(text)) {
            return;
        }
        if (value instanceof List<?> list && list.isEmpty()) {
            return;
        }
        target.put(key, value);
    }

    private void addRecalledProjects(JobAgentContext context, Map<String, Map<String, Object>> merged) {
        for (Map<String, Object> project : recalledProjects(context)) {
            String url = String.valueOf(project.getOrDefault("projectUrl", "")).trim();
            if (StringUtils.hasText(url)) {
                Map<String, Object> existing = merged.get(url);
                if (existing == null || "SEARCH_ONLY".equals(existing.get("status"))) {
                    merged.put(url, project);
                }
            }
        }
    }

    private int maxNetworkDeepReads(JobAgentContext context) {
        return (isAiInfra(context) || isCppSystems(context)) ? 0 : MAX_NETWORK_DEEP_READS;
    }

    private Map<String, Object> lightweightProject(String url) {
        String name = url.replaceFirst("^https://github\\.com/", "");
        if (name.contains("/")) {
            name = name.substring(name.indexOf('/') + 1);
        }
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("projectId", 0);
        project.put("projectName", name);
        project.put("projectUrl", url);
        project.put("status", "SEARCH_ONLY");
        project.put("techStack", inferTechStackFromUrl(url, name));
        project.put("summary", inferSummaryFromUrl(url, name));
        project.put("availableFiles", List.of());
        project.put("errorMessage", "");
        return project;
    }

    private List<String> inferTechStackFromUrl(String url, String name) {
        String text = (url + " " + name).toLowerCase(Locale.ROOT);
        List<String> tech = new ArrayList<>();
        addIfContains(tech, text, "vllm", "vLLM");
        addIfContains(tech, text, "deepspeed", "DeepSpeed");
        addIfContains(tech, text, "tensorrt", "TensorRT");
        addIfContains(tech, text, "triton", "Triton Inference Server");
        addIfContains(tech, text, "ray", "Ray");
        addIfContains(tech, text, "text-generation-inference", "Inference Serving");
        addIfContains(tech, text, "sglang", "SGLang");
        addIfContains(tech, text, "kubeflow", "Kubeflow");
        addIfContains(tech, text, "kserve", "KServe");
        addIfContains(tech, text, "megatron", "Megatron-LM");
        addIfContains(tech, text, "muduo", "C++");
        addIfContains(tech, text, "brpc", "C++");
        addIfContains(tech, text, "seastar", "C++");
        addIfContains(tech, text, "rocksdb", "RocksDB");
        addIfContains(tech, text, "leveldb", "LevelDB");
        addIfContains(tech, text, "clickhouse", "ClickHouse");
        addIfContains(tech, text, "kvrocks", "Kvrocks");
        addIfContains(tech, text, "redis", "Redis");
        addIfContains(tech, text, "oatpp", "C++");
        if (text.contains("muduo") || text.contains("brpc") || text.contains("seastar")
                || text.contains("oatpp")) {
            tech.add("网络编程");
            tech.add("多线程");
            tech.add("Linux");
        }
        if (text.contains("rocksdb") || text.contains("leveldb") || text.contains("clickhouse")
                || text.contains("kvrocks") || text.contains("redis")) {
            tech.add("分布式存储");
            tech.add("性能优化");
        }
        if (text.contains("vllm") || text.contains("deepspeed") || text.contains("megatron")) {
            tech.add("Distributed Training");
            tech.add("GPU");
            tech.add("Python");
        }
        if (text.contains("vllm") || text.contains("tensorrt") || text.contains("triton")
                || text.contains("text-generation-inference") || text.contains("sglang")) {
            tech.add("Inference Serving");
            tech.add("推理加速");
        }
        if (text.contains("kubeflow") || text.contains("kserve") || text.contains("ray")) {
            tech.add("Kubernetes");
            tech.add("资源调度");
        }
        return tech.stream().distinct().toList();
    }

    private void addIfContains(List<String> tech, String text, String needle, String label) {
        if (text.contains(needle)) {
            tech.add(label);
        }
    }

    private String inferSummaryFromUrl(String url, String name) {
        List<String> tech = inferTechStackFromUrl(url, name);
        if (tech.isEmpty()) {
            return "GitHub 网络检索召回的轻量候选项目，尚未深度读取 README。";
        }
        if (tech.contains("C++") || tech.contains("RocksDB") || tech.contains("ClickHouse")) {
            return "C++ 候选项目，基于项目名/URL 识别出 "
                    + String.join("、", tech.stream().limit(6).toList())
                    + " 等系统开发、网络服务或存储引擎相关信号。";
        }
        return "AI Infra 候选项目，基于项目名/URL 识别出 "
                + String.join("、", tech.stream().limit(6).toList())
                + " 等训练、推理或资源调度相关信号。";
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> recalledProjects(JobAgentContext context) {
        Object raw = context.getOutputs().get("ProjectSearchAgent");
        if (raw instanceof Map<?, ?> map) {
            Object projects = map.get("candidateProjects");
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

    private List<String> candidateUrls(JobAgentContext context) {
        Object raw = context.getOutputs().get("ProjectSearchAgent");
        if (raw instanceof Map<?, ?> map) {
            Object urls = map.get("candidateProjectUrls");
            if (urls instanceof List<?> list) {
                return list.stream().map(String::valueOf).toList();
            }
        }
        return List.of();
    }

    private boolean isAiInfra(JobAgentContext context) {
        Object raw = context.getOutputs().get("JDAnalyzerAgent");
        if (raw instanceof Map<?, ?> map) {
            Object profileValue = map.get("jobProfile");
            String profile = profileValue == null ? "" : String.valueOf(profileValue);
            if ("ai_infra".equalsIgnoreCase(profile)) {
                return true;
            }
            Object tech = map.get("infraTechStack");
            if (tech instanceof List<?> list && !list.isEmpty()) {
                return true;
            }
            Object summaryValue = map.get("summary");
            return summaryValue != null && String.valueOf(summaryValue).toLowerCase(Locale.ROOT).contains("infra");
        }
        return false;
    }

    private boolean isCppSystems(JobAgentContext context) {
        Object raw = context.getOutputs().get("JDAnalyzerAgent");
        if (raw instanceof Map<?, ?> map) {
            Object profileValue = map.get("jobProfile");
            String profile = profileValue == null ? "" : String.valueOf(profileValue);
            if ("cpp_systems".equalsIgnoreCase(profile)) {
                return true;
            }
            Object required = map.get("requiredTechStack");
            return required instanceof List<?> list && list.stream()
                    .map(String::valueOf)
                    .map(value -> value.toLowerCase(Locale.ROOT))
                    .anyMatch(value -> value.contains("c++") || value.contains("cmake")
                            || value.contains("网络编程") || value.contains("多线程"));
        }
        return false;
    }
}
