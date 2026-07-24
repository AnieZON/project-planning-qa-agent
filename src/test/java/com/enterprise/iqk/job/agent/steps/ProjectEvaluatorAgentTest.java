package com.enterprise.iqk.job.agent.steps;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import com.enterprise.iqk.job.JobProjectHotCacheService;
import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentLlmJsonService;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectEvaluatorAgentTest {

    @Test
    void shouldRankProjectsByJdAndSkillCoverageWhenModelUnavailable() {
        ProjectEvaluatorAgent agent = new ProjectEvaluatorAgent(
                new JobProjectHotCacheService(null),
                new JobAgentLlmJsonService(null, null, null, new ObjectMapper())
        );
        JobPlanRequestVO request = new JobPlanRequestVO();
        request.setDesiredProjectCount(1);
        JobAgentContext context = new JobAgentContext("task-1", "public", request);
        context.putOutput("JDAnalyzerAgent", Map.of(
                "jobProfile", "ai_infra",
                "requiredTechStack", List.of("vLLM", "CUDA", "Kubernetes"),
                "aiTechStack", List.of("LLM"),
                "backendTechStack", List.of("Java"),
                "infraTechStack", List.of("vLLM", "CUDA", "Kubernetes")
        ));
        context.putOutput("SkillGapAgent", Map.of(
                "learningFocus", List.of("vLLM", "CUDA")
        ));
        context.putOutput("ProjectReaderAgent", Map.of(
                "projects", List.of(
                        Map.of(
                                "projectName", "vLLM",
                                "projectUrl", "https://github.com/vllm-project/vllm",
                                "summary", "LLM inference serving with CUDA and Kubernetes deployment.",
                                "techStack", List.of("vLLM", "CUDA", "Kubernetes", "Python"),
                                "availableFiles", List.of("README.md", "Dockerfile")
                        ),
                        Map.of(
                                "projectName", "Plain Backend",
                                "projectUrl", "https://github.com/example/plain-backend",
                                "summary", "Spring Boot CRUD service.",
                                "techStack", List.of("Spring Boot", "MySQL"),
                                "availableFiles", List.of("README.md")
                        )
                )
        ));

        JobAgentStepResult result = agent.execute(context);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> recommended =
                (List<Map<String, Object>>) result.getOutput().get("recommendedProjects");

        assertEquals("COMPLETED", result.getStatus());
        assertEquals(1, recommended.size());
        assertEquals("vLLM", recommended.get(0).get("projectName"));
        assertTrue(((Number) recommended.get(0).get("score")).doubleValue() > 70);
        assertTrue(result.getOutput().containsKey("reactTrace"));
    }
}
