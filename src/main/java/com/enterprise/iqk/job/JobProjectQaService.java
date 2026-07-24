package com.enterprise.iqk.job;

import com.enterprise.iqk.domain.JobAgentProject;
import com.enterprise.iqk.domain.vo.JobProjectQaRequestVO;
import com.enterprise.iqk.domain.vo.JobProjectQaResponseVO;
import com.enterprise.iqk.llm.ModelRouter;
import com.enterprise.iqk.retrieval.ScoredDocument;
import com.enterprise.iqk.security.TenantContext;
import com.enterprise.iqk.service.TenantCostService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class JobProjectQaService {
    private final JobProjectRepository jobProjectRepository;
    private final ChatClient chatClient;
    private final ModelRouter modelRouter;
    private final TenantCostService tenantCostService;
    private final ObjectMapper objectMapper;
    private final JobProjectHybridRetrievalService hybridRetrievalService;

    public JobProjectQaResponseVO answer(JobProjectQaRequestVO request) {
        validate(request);
        String tenantId = currentTenantId();
        JobAgentProject project = findProject(tenantId, request);
        if (project == null) {
            return JobProjectQaResponseVO.builder()
                    .ok(0)
                    .msg("本地项目库中没有找到该项目")
                    .question(request.getQuestion())
                    .citations(List.of())
                    .evidence(List.of())
                    .projectContext(Map.of())
                    .build();
        }

        JobProjectHybridRetrievalService.ProjectHybridRetrievalResult retrieval = hybridRetrievalService.retrieve(
                request.getQuestion(), tenantId, qaChatId(request, project), request.getModelProfile(),
                1, project.getProjectUrl());
        String rewrittenQuestion = retrieval.rewrittenQuery();
        List<Document> chunks = retrieval.rerankedTop10().stream()
                .map(this::toDocument)
                .toList();
        Map<String, Object> context = buildProjectContext(project, chunks);
        List<String> evidence = buildEvidence(project, chunks);
        String answer = answerWithModelOrFallback(request, tenantId, project, context, evidence, rewrittenQuestion);
        return JobProjectQaResponseVO.builder()
                .ok(1)
                .msg("ok")
                .projectId(project.getId())
                .projectName(project.getProjectName())
                .projectUrl(project.getProjectUrl())
                .question(request.getQuestion())
                .answer(answer)
                .citations(List.of(
                        "job_agent_project.project_summary",
                        "job_agent_project.tech_stack_json",
                        "job_agent_project.available_files_json",
                        "vector_store.job_project_document_chunks"
                ))
                .evidence(evidence)
                .projectContext(context)
                .build();
    }

    private String answerWithModelOrFallback(JobProjectQaRequestVO request,
                                             String tenantId,
                                             JobAgentProject project,
                                             Map<String, Object> context,
                                             List<String> evidence,
                                             String rewrittenQuestion) {
        String system = """
                你是项目学习问答助手。只能基于给定项目上下文回答。
                如果上下文不足，请说明缺少什么，并建议下一步应该阅读哪个源码或配置文件。
                回答要服务于后端开发/AI 应用开发秋招面试准备，尽量具体、可执行。
                """;
        String user = """
                项目上下文：
                %s

                用户原始问题：
                %s
                
                检索改写问题：
                %s
                """.formatted(toJson(context), request.getQuestion(), rewrittenQuestion);
        try {
            String chatId = StringUtils.hasText(request.getChatId())
                    ? request.getChatId().trim()
                    : qaChatId(request, project);
            ModelRouter.ModelRouteDecision decision = modelRouter.resolve(
                    request.getModelProfile(), "job_project_qa", tenantId, chatId);
            long inputTokens = tenantCostService.estimateTokens(system + "\n" + user);
            tenantCostService.assertBudget(tenantId, decision.costTier(), decision.model(), inputTokens, 600);
            String answer = chatClient.prompt()
                    .options(ChatOptions.builder().model(decision.model()).build())
                    .system(system)
                    .user(user)
                    .call()
                    .content();
            long outputTokens = tenantCostService.estimateTokens(answer);
            tenantCostService.recordUsage(tenantId, decision.costTier(), decision.model(), inputTokens, outputTokens, "job_project_qa");
            if (StringUtils.hasText(answer)) {
                return answer.trim();
            }
        } catch (RuntimeException ex) {
            return fallbackAnswer(request, project, evidence, ex.getMessage());
        }
        return fallbackAnswer(request, project, evidence, "模型返回为空");
    }

    private String fallbackAnswer(JobProjectQaRequestVO request,
                                  JobAgentProject project,
                                  List<String> evidence,
                                  String reason) {
        return "当前基于本地项目库上下文回答。项目 `" + emptyToDefault(project.getProjectName(), "未知项目")
                + "` 的已知信息包括：" + String.join("；", evidence)
                + "。你的问题是：" + request.getQuestion()
                + "。模型回答暂不可用，原因：" + emptyToDefault(reason, "未知原因")
                + "。如果要更精确，需要继续阅读 README、核心配置文件或源码入口。";
    }

    private Map<String, Object> buildProjectContext(JobAgentProject project, List<Document> chunks) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("projectId", project.getId());
        context.put("projectName", project.getProjectName());
        context.put("projectUrl", project.getProjectUrl());
        context.put("githubOwner", project.getGithubOwner());
        context.put("githubRepo", project.getGithubRepo());
        context.put("status", project.getStatus());
        context.put("summary", project.getProjectSummary());
        context.put("readmeSummary", project.getReadmeSummary());
        context.put("techStack", jsonList(project.getTechStackJson()));
        context.put("availableFiles", jsonList(project.getAvailableFilesJson()));
        context.put("fileSignals", jsonMap(project.getFileSignalsJson()));
        context.put("retrievedChunks", chunks.stream().map(this::chunkContext).toList());
        context.put("lastAnalyzedAt", project.getLastAnalyzedAt());
        context.put("errorMessage", project.getErrorMessage());
        return context;
    }

    private List<String> buildEvidence(JobAgentProject project, List<Document> chunks) {
        List<String> evidence = new java.util.ArrayList<>(List.of(
                "项目摘要=" + emptyToDefault(project.getProjectSummary(), "暂无"),
                "技术栈=" + String.join(", ", jsonList(project.getTechStackJson())),
                "已读取文件=" + String.join(", ", jsonList(project.getAvailableFilesJson()))
        ));
        chunks.stream()
                .map(this::chunkEvidence)
                .forEach(evidence::add);
        return evidence;
    }

    private Document toDocument(ScoredDocument scoredDocument) {
        Map<String, Object> metadata = new LinkedHashMap<>(
                scoredDocument.getMetadata() == null ? Map.of() : scoredDocument.getMetadata());
        metadata.put("retrieval_source", scoredDocument.getSourceType());
        metadata.put("retrieval_score", scoredDocument.getRetrievalScore());
        metadata.put("final_score", scoredDocument.getFinalScore());
        return new Document(scoredDocument.getContent(), metadata);
    }

    private Map<String, Object> chunkContext(Document doc) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("fileName", doc.getMetadata().getOrDefault("file_name", ""));
        value.put("chunkIndex", doc.getMetadata().getOrDefault("chunk_index", ""));
        value.put("content", doc.getFormattedContent());
        return value;
    }

    private String chunkEvidence(Document doc) {
        String fileName = String.valueOf(doc.getMetadata().getOrDefault("file_name", ""));
        String chunkIndex = String.valueOf(doc.getMetadata().getOrDefault("chunk_index", ""));
        String content = doc.getFormattedContent() == null ? "" : doc.getFormattedContent()
                .replaceAll("\\s+", " ")
                .trim();
        if (content.length() > 220) {
            content = content.substring(0, 220) + "...";
        }
        return "项目文档切片=" + fileName + "#" + chunkIndex + ": " + content;
    }

    private JobAgentProject findProject(String tenantId, JobProjectQaRequestVO request) {
        JobAgentProject byId = jobProjectRepository.findById(tenantId, request.getProjectId());
        if (byId != null) {
            return byId;
        }
        return jobProjectRepository.findByUrl(tenantId, request.getProjectUrl());
    }

    private void validate(JobProjectQaRequestVO request) {
        if (request == null) {
            throw new IllegalArgumentException("请求参数不能为空");
        }
        if (request.getProjectId() == null && !StringUtils.hasText(request.getProjectUrl())) {
            throw new IllegalArgumentException("请提供 projectId 或 projectUrl");
        }
        if (!StringUtils.hasText(request.getQuestion())) {
            throw new IllegalArgumentException("问题不能为空");
        }
    }

    private String currentTenantId() {
        return TenantContext.normalize(MDC.get(TenantContext.TENANT_REQUEST_ATTRIBUTE));
    }

    private String qaChatId(JobProjectQaRequestVO request, JobAgentProject project) {
        if (StringUtils.hasText(request.getChatId())) {
            return request.getChatId().trim();
        }
        return "project-qa-" + project.getId();
    }

    private List<String> jsonList(String raw) {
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

    private Map<String, Object> jsonMap(String raw) {
        if (!StringUtils.hasText(raw)) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(raw, new TypeReference<Map<String, Object>>() {
            });
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }

    private String emptyToDefault(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

}
