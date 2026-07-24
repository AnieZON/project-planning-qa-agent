package com.enterprise.iqk.job.agent.steps;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentLlmJsonService;
import com.enterprise.iqk.job.agent.JobAgentStep;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
@Order(10)
@RequiredArgsConstructor
public class JDAnalyzerAgent implements JobAgentStep {
    private static final List<String> KNOWN_TECH_STACK = List.of(
            "Java", "Spring Boot", "Spring Cloud", "Spring AI", "MyBatis", "MySQL",
            "PostgreSQL", "Redis", "MongoDB", "Kafka", "RabbitMQ", "RocketMQ",
            "Elasticsearch", "Docker", "Kubernetes", "K8s", "Python", "FastAPI",
            "LangChain", "LangGraph", "RAG", "Agent", "ReAct", "MCP", "Tool Calling",
            "Function Calling", "LLM", "Vue", "React", "TypeScript", "Linux",
            "C++", "C/C++", "CMake", "STL", "Boost", "gRPC", "RPC", "网络编程",
            "Socket", "TCP", "UDP", "多线程", "并发编程", "内存管理", "性能优化",
            "高性能服务器", "分布式存储", "RocksDB", "LevelDB", "ClickHouse",
            "PyTorch", "CUDA", "GPU", "NCCL", "DeepSpeed", "Megatron", "Megatron-LM",
            "vLLM", "TensorRT", "Triton", "Ray", "Slurm", "KubeRay", "KServe",
            "TorchServe", "Distributed Training", "分布式训练", "模型训练", "模型推理",
            "推理加速", "混合精度", "量化", "MoE", "RLHF", "SFT", "Pretrain",
            "显存优化", "资源调度", "异构集群", "高性能通信", "自动扩缩容"
    );

    private final JobAgentLlmJsonService llmJsonService;
    private final ObjectMapper objectMapper;

    @Override
    public String name() {
        return "JDAnalyzerAgent";
    }

    @Override
    public JobAgentStepResult execute(JobAgentContext context) {
        Map<String, Object> fallback = ruleBasedAnalysis(context.getRequest());
        try {
            Map<String, Object> modelOutput = modelAnalysis(context);
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED")
                    .message("已通过模型抽取岗位 JD 需求，并保留规则兜底结果。")
                    .output(mergeFallback(fallback, modelOutput))
                    .build();
        } catch (RuntimeException ex) {
            fallback.put("fallbackReason", ex.getMessage());
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED_WITH_RULE_FALLBACK")
                    .message("模型抽取 JD 失败，已改用规则方式提取。")
                    .output(fallback)
                    .build();
        }
    }

    private Map<String, Object> modelAnalysis(JobAgentContext context) {
        JobPlanRequestVO request = context.getRequest();
        String system = "你是岗位 JD 需求分析助手。只返回严格 JSON，不要输出解释文字。";
        String user = """
                请分析目标岗位和岗位 JD，返回 JSON，字段如下：
                requiredTechStack: string[],
                aiTechStack: string[],
                backendTechStack: string[],
                infraTechStack: string[],
                jobProfile: "backend"|"ai_application"|"ai_infra"|"cpp_systems"|"mixed",
                responsibilities: string[],
                projectExperienceRequirements: string[],
                priority: [{name:string, level:"high"|"medium"|"low", reason:string}],
                summary: string.

                输入：
                %s
                """.formatted(toJson(jdOnlyInput(request)));
        return llmJsonService.askJson(context, "job_jd_analysis", system, user, 900);
    }

    private Map<String, Object> ruleBasedAnalysis(JobPlanRequestVO request) {
        String corpus = buildCorpus(request);
        Map<String, Integer> hits = new LinkedHashMap<>();
        String lower = corpus.toLowerCase(Locale.ROOT);
        for (String tech : KNOWN_TECH_STACK) {
            int count = countOccurrences(lower, tech.toLowerCase(Locale.ROOT));
            if (count > 0) {
                hits.put(tech, count);
            }
        }

        List<String> requiredTech = hits.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                .map(Map.Entry::getKey)
                .toList();
        List<String> aiTech = requiredTech.stream()
                .filter(this::isAiTech)
                .toList();
        List<String> backendTech = requiredTech.stream()
                .filter(tech -> !isAiTech(tech))
                .toList();
        List<String> infraTech = requiredTech.stream()
                .filter(this::isInfraTech)
                .toList();
        String jobProfile = inferJobProfile(corpus, infraTech, aiTech, backendTech);

        Map<String, Object> output = new LinkedHashMap<>();
        output.put("requiredTechStack", requiredTech);
        output.put("aiTechStack", aiTech);
        output.put("backendTechStack", backendTech);
        output.put("infraTechStack", infraTech);
        output.put("jobProfile", jobProfile);
        output.put("responsibilities", inferResponsibilities(corpus));
        output.put("projectExperienceRequirements", inferProjectRequirements(corpus));
        output.put("priority", buildPriority(requiredTech, hits));
        output.put("summary", "规则分析已从岗位信息中提取 " + requiredTech.size() + " 个技术关键词。");
        output.put("source", "rule");
        return output;
    }

    private Map<String, Object> mergeFallback(Map<String, Object> fallback, Map<String, Object> modelOutput) {
        Map<String, Object> merged = new LinkedHashMap<>(fallback);
        modelOutput.forEach((key, value) -> {
            if (value != null) {
                if (value instanceof List<?> modelList && fallback.get(key) instanceof List<?> fallbackList) {
                    List<Object> union = new ArrayList<>(modelList);
                    for (Object item : fallbackList) {
                        if (item != null && !union.contains(item)) {
                            union.add(item);
                        }
                    }
                    merged.put(key, union);
                } else if ("jobProfile".equals(key)
                        && ("ai_infra".equals(fallback.get(key)) || "cpp_systems".equals(fallback.get(key)))) {
                    merged.put(key, fallback.get(key));
                } else {
                    merged.put(key, value);
                }
            }
        });
        merged.put("source", "model");
        return merged;
    }

    private String buildCorpus(JobPlanRequestVO request) {
        StringBuilder sb = new StringBuilder();
        appendList(sb, request.getTargetRoles());
        if (request.getJobs() != null) {
            for (JobPlanRequestVO.JobPostingVO job : request.getJobs()) {
                append(sb, job.getCompanyName());
                append(sb, job.getJobTitle());
                append(sb, job.getJd());
            }
        }
        return sb.toString();
    }

    private Map<String, Object> jdOnlyInput(JobPlanRequestVO request) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("targetRoles", request.getTargetRoles() == null ? List.of() : request.getTargetRoles());
        input.put("jobs", request.getJobs() == null ? List.of() : request.getJobs());
        return input;
    }

    private void appendList(StringBuilder sb, List<String> values) {
        if (values == null) {
            return;
        }
        values.forEach(value -> append(sb, value));
    }

    private void append(StringBuilder sb, String value) {
        if (StringUtils.hasText(value)) {
            sb.append(value).append('\n');
        }
    }

    private int countOccurrences(String corpus, String needle) {
        int count = 0;
        int from = 0;
        while (StringUtils.hasText(needle)) {
            int index = corpus.indexOf(needle, from);
            if (index < 0) {
                return count;
            }
            count++;
            from = index + needle.length();
        }
        return count;
    }

    private boolean isAiTech(String tech) {
        String lower = tech.toLowerCase(Locale.ROOT);
        return lower.contains("ai")
                || lower.contains("rag")
                || lower.contains("agent")
                || lower.contains("lang")
                || lower.contains("llm")
                || lower.contains("calling")
                || lower.contains("mcp")
                || lower.contains("react");
    }

    private boolean isInfraTech(String tech) {
        String lower = tech.toLowerCase(Locale.ROOT);
        return lower.contains("cuda")
                || lower.contains("gpu")
                || lower.contains("nccl")
                || lower.contains("deepspeed")
                || lower.contains("megatron")
                || lower.contains("vllm")
                || lower.contains("tensorrt")
                || lower.contains("triton")
                || lower.contains("ray")
                || lower.contains("slurm")
                || lower.contains("kserve")
                || lower.contains("torchserve")
                || lower.contains("distributed training")
                || lower.contains("分布式训练")
                || lower.contains("模型训练")
                || lower.contains("模型推理")
                || lower.contains("推理加速")
                || lower.contains("混合精度")
                || lower.contains("量化")
                || lower.contains("moe")
                || lower.contains("rlhf")
                || lower.contains("sft")
                || lower.contains("pretrain")
                || lower.contains("显存")
                || lower.contains("资源调度")
                || lower.contains("异构集群")
                || lower.contains("高性能通信")
                || lower.contains("自动扩缩容");
    }

    private String inferJobProfile(String corpus,
                                   List<String> infraTech,
                                   List<String> aiTech,
                                   List<String> backendTech) {
        if (containsAny(corpus, "C++", "C/C++", "cpp", "c++", "CMake", "STL", "Boost",
                "网络编程", "Socket", "TCP", "UDP", "多线程", "并发编程", "内存管理",
                "高性能服务器", "RPC", "gRPC", "Linux C++", "RocksDB", "LevelDB",
                "ClickHouse")) {
            return "cpp_systems";
        }
        if (!infraTech.isEmpty() || containsAny(corpus,
                "AI Infra", "infra", "基础设施", "训练", "推理", "显存", "吞吐",
                "算力", "分布式", "高性能通信", "资源调度", "异构集群", "MoE",
                "量化", "推理加速", "Pretrain", "SFT", "RLHF", "GPU")) {
            return "ai_infra";
        }
        if (!aiTech.isEmpty()) {
            return backendTech.isEmpty() ? "ai_application" : "mixed";
        }
        return "backend";
    }

    private List<String> inferResponsibilities(String corpus) {
        List<String> values = new ArrayList<>();
        if (containsAny(corpus, "接口", "API", "服务")) {
            values.add("后端接口与业务服务开发");
        }
        if (containsAny(corpus, "数据库", "MySQL", "PostgreSQL")) {
            values.add("数据库设计与数据访问优化");
        }
        if (containsAny(corpus, "部署", "Docker", "Kubernetes", "Linux")) {
            values.add("服务部署、运维和环境排查");
        }
        if (containsAny(corpus, "C++", "C/C++", "cpp", "c++", "网络编程", "Socket", "多线程",
                "高性能服务器", "RPC", "gRPC")) {
            values.add("C++ 系统软件、网络服务、多线程并发和性能优化");
        }
        if (containsAny(corpus, "AI Infra", "基础设施", "训练", "推理", "显存", "吞吐", "算力", "GPU", "MoE")) {
            values.add("大模型训练/推理基础设施、资源调度和性能优化");
        }
        if (containsAny(corpus, "大模型", "RAG", "Agent", "LangChain", "Spring AI")) {
            values.add("AI 应用、RAG 或 Agent 能力建设");
        }
        return values;
    }

    private List<String> inferProjectRequirements(String corpus) {
        List<String> values = new ArrayList<>();
        if (containsAny(corpus, "项目", "实战", "经验")) {
            values.add("需要能讲清楚业务背景、架构设计和技术取舍的项目经验");
        }
        if (containsAny(corpus, "高并发", "缓存", "Redis", "MQ")) {
            values.add("需要缓存、消息队列或高并发处理相关项目亮点");
        }
        if (containsAny(corpus, "C++", "C/C++", "cpp", "c++", "网络编程", "多线程",
                "高性能服务器", "RPC", "gRPC")) {
            values.add("需要能体现 C++ 工程能力、网络编程、并发模型、内存管理和性能调优的项目经验");
        }
        if (containsAny(corpus, "AI", "大模型", "RAG", "Agent")) {
            values.add("需要大模型应用开发或知识库问答相关项目经验");
        }
        if (containsAny(corpus, "AI Infra", "基础设施", "训练", "推理", "显存", "GPU", "MoE", "量化")) {
            values.add("需要能体现分布式训练、推理服务、高性能计算或资源调度的 Infra 项目经验");
        }
        return values;
    }

    private List<Map<String, Object>> buildPriority(List<String> techStack, Map<String, Integer> hits) {
        return techStack.stream()
                .limit(12)
                .map(tech -> {
                    int count = hits.getOrDefault(tech, 0);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", tech);
                    item.put("level", count >= 3 ? "high" : count == 2 ? "medium" : "low");
                    item.put("reason", "在目标岗位、JD 或偏好技术栈中出现 " + count + " 次");
                    return item;
                })
                .toList();
    }

    private boolean containsAny(String text, String... needles) {
        if (!StringUtils.hasText(text)) {
            return false;
        }
        for (String needle : needles) {
            if (text.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private String extractJson(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return "";
        }
        return raw.substring(start, end + 1);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }
}
