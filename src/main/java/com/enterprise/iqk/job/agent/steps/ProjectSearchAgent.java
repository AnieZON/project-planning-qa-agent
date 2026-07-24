package com.enterprise.iqk.job.agent.steps;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import com.enterprise.iqk.job.JobProjectHotCacheService;
import com.enterprise.iqk.job.JobProjectHybridRetrievalService;
import com.enterprise.iqk.job.JobProjectRepository;
import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentReactTraceStep;
import com.enterprise.iqk.job.agent.JobAgentLlmJsonService;
import com.enterprise.iqk.job.agent.JobAgentStep;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import com.enterprise.iqk.job.github.GitHubProjectAnalyzer;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Locale;

@Component
@Order(30)
@RequiredArgsConstructor
public class ProjectSearchAgent implements JobAgentStep {
    private static final int CANDIDATE_LIMIT = 10;

    private final JobProjectRepository jobProjectRepository;
    private final JobProjectHotCacheService hotCacheService;
    private final GitHubProjectAnalyzer gitHubProjectAnalyzer;
    private final JobAgentLlmJsonService llmJsonService;
    private final JobProjectHybridRetrievalService hybridRetrievalService;

    @Override
    public String name() {
        return "ProjectSearchAgent";
    }

    @Override
    public JobAgentStepResult execute(JobAgentContext context) {
        Map<String, Map<String, Object>> projectPool = new LinkedHashMap<>();
        Map<String, String> sourceByUrl = new LinkedHashMap<>();
        List<JobAgentReactTraceStep> reactTrace = new ArrayList<>();

        JobProjectHybridRetrievalService.ProjectHybridRetrievalResult hybridResult = hybridRetrieve(context);
        for (String url : hybridResult.topProjectUrls()) {
            sourceByUrl.putIfAbsent(url, "postgres_pgvector_bm25_llm");
        }
        reactTrace.add(traceStep(1,
                "先用项目资料库做语义和关键词混合召回，得到更贴近岗位需求的历史项目。",
                "hybrid_project_search",
                Map.of("query", hybridResult.rewrittenQuery(), "projectTopN", desiredProjectCount(context)),
                Map.of(
                        "vectorTopK", hybridResult.vectorTop10().size(),
                        "keywordTopK", hybridResult.keywordTop10().size(),
                        "rerankedTopK", hybridResult.rerankedTop10().size(),
                        "topProjectUrls", hybridResult.topProjectUrls()
                )));

        List<String> networkUrls = searchNetworkUrls(context);
        if (isAiInfra(context) || isCppSystems(context)) {
            for (String url : networkUrls) {
                if (StringUtils.hasText(url)) {
                    sourceByUrl.putIfAbsent(url.trim(), "github");
                }
            }
        }

        var hotProjects = hotCacheService.hotUrls(context.getTenantId(), 3).stream()
                .map(url -> jobProjectRepository.findByUrl(context.getTenantId(), url))
                .filter(Objects::nonNull)
                .map(jobProjectRepository::toProjectMap)
                .toList();
        addProjects(projectPool, sourceByUrl, hotProjects, "redis");

        var latestProjects = jobProjectRepository.latest(context.getTenantId(), CANDIDATE_LIMIT).stream()
                .map(jobProjectRepository::toProjectMap)
                .toList();
        addProjects(projectPool, sourceByUrl, latestProjects, "mysql");

        if (!isAiInfra(context) && !isCppSystems(context)) {
            for (String url : networkUrls) {
                if (StringUtils.hasText(url)) {
                    sourceByUrl.putIfAbsent(url.trim(), "github");
                }
            }
        }

        List<String> candidateUrls = sourceByUrl.keySet().stream()
                .filter(StringUtils::hasText)
                .limit(CANDIDATE_LIMIT)
                .toList();
        List<Map<String, Object>> candidateProjects = projectPool.values().stream()
                .limit(CANDIDATE_LIMIT)
                .toList();
        reactTrace.add(traceStep(2,
                "如果项目资料库召回不足，再合并 Redis 热点、本地项目库和 GitHub 网络检索补齐候选池。",
                "fallback_source_merge",
                Map.of("candidateLimit", CANDIDATE_LIMIT),
                Map.of(
                        "sourceByUrl", sourceByUrl,
                        "candidateProjectCount", candidateProjects.size(),
                        "candidateUrlCount", candidateUrls.size(),
                        "networkUrlCount", networkUrls.size()
                )));
        reactTrace.add(traceStep(3,
                "候选项目池已形成，交给读取 Agent 决定读哪些项目资料。",
                "finish",
                Map.of("candidateLimit", CANDIDATE_LIMIT),
                Map.of("candidateProjectUrls", candidateUrls)));

        String message = "已完成 Redis 热点缓存、本地 MySQL 项目库、GitHub 网络三路检索，并合并为 Top-10 候选项目池。"
                + "其中缓存/数据库可直接复用 " + candidateProjects.size()
                + " 个，网络检索补充 " + networkUrls.size() + " 个。";
        return JobAgentStepResult.builder()
                .agentName(name())
                .status(candidateUrls.isEmpty() ? "AWAITING_CANDIDATE_PROJECTS" : "COMPLETED")
                .message(message)
                .output(Map.ofEntries(
                        Map.entry("retrievalOrder", "postgres_pgvector_bm25_llm,redis,mysql,github"),
                        Map.entry("projectDocumentRetrievalOrder", "pgvector_top10,bm25_top10,llm_rerank_top10,frontend_top_n"),
                        Map.entry("projectDocumentRewrittenQuery", hybridResult.rewrittenQuery()),
                        Map.entry("projectDocumentVectorTop10", hybridResult.vectorTop10()),
                        Map.entry("projectDocumentKeywordTop10", hybridResult.keywordTop10()),
                        Map.entry("projectDocumentRerankedTop10", hybridResult.rerankedTop10()),
                        Map.entry("projectDocumentTopProjectUrls", hybridResult.topProjectUrls()),
                        Map.entry("candidateLimit", CANDIDATE_LIMIT),
                        Map.entry("source", "mixed"),
                        Map.entry("sourceByUrl", sourceByUrl),
                        Map.entry("candidateProjects", candidateProjects),
                        Map.entry("candidateProjectUrls", candidateUrls),
                        Map.entry("reactTrace", reactTrace)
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

    private JobProjectHybridRetrievalService.ProjectHybridRetrievalResult hybridRetrieve(JobAgentContext context) {
        String query = buildProjectRetrievalQuery(context);
        try {
            return hybridRetrievalService.retrieve(
                    query,
                    context.getTenantId(),
                    context.getTaskId(),
                    context.getRequest().getModelProfile(),
                    desiredProjectCount(context)
            );
        } catch (RuntimeException ex) {
            return new JobProjectHybridRetrievalService.ProjectHybridRetrievalResult(
                    query, List.of(), List.of(), List.of(), List.of());
        }
    }

    private String buildProjectRetrievalQuery(JobAgentContext context) {
        JobPlanRequestVO request = context.getRequest();
        List<String> parts = new java.util.ArrayList<>();
        parts.add(String.join(" ", nullSafe(request.getTargetRoles())));
        parts.add(String.join(" ", nullSafe(request.getPreferredTechStack())));
        parts.add(String.join(" ", skillTexts(request.getCurrentSkills())));
        Object jd = context.getOutputs().get("JDAnalyzerAgent");
        if (jd instanceof Map<?, ?> map) {
            Object summary = map.get("summary");
            parts.add(summary == null ? "" : String.valueOf(summary));
            parts.add(String.join(" ", stringList(map.get("requiredTechStack"))));
            parts.add(String.join(" ", stringList(map.get("aiTechStack"))));
            parts.add(String.join(" ", stringList(map.get("backendTechStack"))));
            parts.add(String.join(" ", stringList(map.get("infraTechStack"))));
        }
        Object gap = context.getOutputs().get("SkillGapAgent");
        if (gap instanceof Map<?, ?> map) {
            parts.add(String.join(" ", stringList(map.get("learningFocus"))));
            parts.add(String.join(" ", stringList(map.get("missingSkills"))));
        }
        parts.add(String.join(" ", jobTexts(request.getJobs())));
        return parts.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .reduce((left, right) -> left + " " + right)
                .orElse("AI backend RAG agent project");
    }

    private int desiredProjectCount(JobAgentContext context) {
        Integer count = context.getRequest().getDesiredProjectCount();
        return count == null ? 2 : Math.max(1, Math.min(5, count));
    }

    private List<String> nullSafe(List<String> values) {
        return values == null ? List.of() : values;
    }

    private List<String> skillTexts(List<JobPlanRequestVO.SkillProfileVO> skills) {
        if (skills == null) {
            return List.of();
        }
        return skills.stream()
                .map(skill -> String.join(" ",
                        skill.getTechStack() == null ? "" : skill.getTechStack(),
                        skill.getLevel() == null ? "" : skill.getLevel()))
                .filter(StringUtils::hasText)
                .toList();
    }

    private List<String> jobTexts(List<JobPlanRequestVO.JobPostingVO> jobs) {
        if (jobs == null) {
            return List.of();
        }
        return jobs.stream()
                .map(job -> String.join(" ",
                        job.getCompanyName() == null ? "" : job.getCompanyName(),
                        job.getJobTitle() == null ? "" : job.getJobTitle(),
                        job.getJd() == null ? "" : job.getJd()))
                .filter(StringUtils::hasText)
                .toList();
    }

    private void addProjects(Map<String, Map<String, Object>> projectPool,
                             Map<String, String> sourceByUrl,
                             List<Map<String, Object>> projects,
                             String source) {
        for (Map<String, Object> project : projects) {
            String url = String.valueOf(project.getOrDefault("projectUrl", "")).trim();
            if (!StringUtils.hasText(url)) {
                continue;
            }
            projectPool.putIfAbsent(url, project);
            sourceByUrl.putIfAbsent(url, source);
        }
    }

    private List<String> searchNetworkUrls(JobAgentContext context) {
        Map<String, String> urls = new LinkedHashMap<>();
        Map<String, Object> modelPlan = modelSearchPlan(context);
        for (String url : stringList(modelPlan.get("candidateProjectUrls"))) {
            urls.putIfAbsent(url, url);
            if (urls.size() >= CANDIDATE_LIMIT) {
                return List.copyOf(urls.keySet());
            }
        }
        if (isAiInfra(context)) {
            for (String url : curatedInfraProjectUrls()) {
                urls.putIfAbsent(url, url);
            }
            if (urls.size() >= CANDIDATE_LIMIT) {
                return List.copyOf(urls.keySet());
            }
        }
        if (isCppSystems(context)) {
            for (String url : curatedCppProjectUrls()) {
                urls.putIfAbsent(url, url);
            }
            if (urls.size() >= CANDIDATE_LIMIT) {
                return List.copyOf(urls.keySet());
            }
        }
        List<String> queries = new java.util.ArrayList<>();
        queries.addAll(stringList(modelPlan.get("searchQueries")));
        queries.addAll(buildSearchQueries(context));
        for (String query : queries.stream().filter(StringUtils::hasText).distinct().limit(2).toList()) {
            for (String url : gitHubProjectAnalyzer.searchProjectUrls(query, CANDIDATE_LIMIT)) {
                urls.putIfAbsent(url, url);
                if (urls.size() >= CANDIDATE_LIMIT) {
                    return List.copyOf(urls.keySet());
                }
            }
        }
        return List.copyOf(urls.keySet());
    }

    private Map<String, Object> modelSearchPlan(JobAgentContext context) {
        String system = "你是 GitHub 开源项目检索 Agent。只返回严格 JSON，不要输出解释文字。";
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("request", context.getRequest());
        input.put("jdAnalysis", context.getOutputs().get("JDAnalyzerAgent"));
        input.put("skillGap", context.getOutputs().get("SkillGapAgent"));
        String user = """
                请根据岗位 JD 和技能短板生成 GitHub 检索计划，返回 JSON：
                searchQueries: string[]，每条适合 GitHub repository search；
                candidateProjectUrls: string[]，可以给出你确信真实存在且适合该岗位的 GitHub 项目 URL；
                retrievalRationale: string.
                不要推荐无关岗位方向。例如 C++ 软件开发不要推荐 AI Infra 项目，AI Infra 不要推荐普通 Java 后端项目。

                输入：
                %s
                """.formatted(llmJsonService.toJson(input));
        try {
            return llmJsonService.askJson(context, "job_project_search_plan", system, user, 800);
        } catch (RuntimeException ex) {
            return Map.of("fallbackReason", ex.getMessage(), "searchQueries", List.of(), "candidateProjectUrls", List.of());
        }
    }

    private List<String> curatedInfraProjectUrls() {
        return List.of(
                "https://github.com/vllm-project/vllm",
                "https://github.com/microsoft/DeepSpeed",
                "https://github.com/NVIDIA/TensorRT-LLM",
                "https://github.com/ray-project/ray",
                "https://github.com/triton-inference-server/server",
                "https://github.com/huggingface/text-generation-inference",
                "https://github.com/sgl-project/sglang",
                "https://github.com/kubeflow/kubeflow",
                "https://github.com/kserve/kserve",
                "https://github.com/NVIDIA/Megatron-LM"
        );
    }

    private List<String> curatedCppProjectUrls() {
        return List.of(
                "https://github.com/chenshuo/muduo",
                "https://github.com/apache/brpc",
                "https://github.com/scylladb/seastar",
                "https://github.com/facebook/rocksdb",
                "https://github.com/google/leveldb",
                "https://github.com/ClickHouse/ClickHouse",
                "https://github.com/apache/kvrocks",
                "https://github.com/oatpp/oatpp",
                "https://github.com/fffaraz/awesome-cpp"
        );
    }

    private List<String> buildSearchQueries(JobAgentContext context) {
        JobPlanRequestVO request = context.getRequest();
        List<String> queries = new java.util.ArrayList<>();
        StringBuilder query = new StringBuilder();
        appendTop(query, jdStringList(context, "infraTechStack"), 6);
        appendTop(query, jdStringList(context, "requiredTechStack"), 7);
        appendTop(query, request.getPreferredTechStack(), 7);
        appendRoleHints(query, request.getTargetRoles());
        if (StringUtils.hasText(query.toString())) {
            queries.add(query.toString().trim());
        }
        if (isAiInfra(context)) {
            queries.add("large language model training inference infrastructure GPU Kubernetes vLLM Ray");
            queries.add("distributed training deepspeed megatron nccl gpu scheduler");
            queries.add("llm serving inference acceleration quantization vllm tensorrt");
        } else if (isCppSystems(context)) {
            queries.add("C++ server network programming distributed storage database");
            queries.add("modern C++ backend server framework rpc storage");
            queries.add("C++ high performance networking multithreading Linux");
        } else {
            queries.add("Spring AI RAG Agent Java");
            queries.add("Spring Boot MySQL Redis Docker backend");
            queries.add("LangChain LangGraph RAG Agent Python");
            queries.add("MCP tool calling agent workflow");
        }
        return queries.stream().distinct().toList();
    }

    private void appendTop(StringBuilder query, List<String> values, int limit) {
        if (values == null) {
            return;
        }
        values.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .limit(limit)
                .forEach(value -> query.append(' ').append(value));
    }

    private void appendRoleHints(StringBuilder query, List<String> roles) {
        if (roles == null) {
            return;
        }
        String joined = String.join(" ", roles).toLowerCase(Locale.ROOT);
        if (joined.contains("后端") || joined.contains("backend")) {
            query.append(" backend");
        }
        if (joined.contains("c++") || joined.contains("c/c++") || joined.contains("cpp")) {
            query.append(" c++ linux server network storage");
        }
        if (joined.contains("infra") || joined.contains("基础设施") || joined.contains("推理") || joined.contains("训练")) {
            query.append(" llm infrastructure gpu distributed training inference serving");
        }
        if (joined.contains("ai") || joined.contains("大模型") || joined.contains("agent")) {
            query.append(" ai agent llm");
        }
    }

    @SuppressWarnings("unchecked")
    private List<String> jdStringList(JobAgentContext context, String key) {
        Object raw = context.getOutputs().get("JDAnalyzerAgent");
        if (raw instanceof Map<?, ?> map && map.get(key) instanceof List<?> list) {
            return list.stream()
                    .map(String::valueOf)
                    .filter(StringUtils::hasText)
                    .toList();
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
            String joined = String.join(" ", jdStringList(context, "requiredTechStack")).toLowerCase(Locale.ROOT);
            return joined.contains("gpu") || joined.contains("cuda") || joined.contains("deepspeed")
                    || joined.contains("vllm") || joined.contains("分布式训练") || joined.contains("推理");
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
            String joined = String.join(" ", jdStringList(context, "requiredTechStack")).toLowerCase(Locale.ROOT);
            return joined.contains("c++") || joined.contains("c/c++") || joined.contains("cmake")
                    || joined.contains("网络编程") || joined.contains("多线程");
        }
        return false;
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
