package com.enterprise.iqk.job.agent.steps;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentLlmJsonService;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class LearningPlannerAgentTest {

    @Test
    void shouldReturnTemplatePlanWhenModelUnavailable() {
        LearningPlannerAgent agent = new LearningPlannerAgent(
                new JobAgentLlmJsonService(null, null, null, new ObjectMapper())
        );
        JobPlanRequestVO request = new JobPlanRequestVO();
        request.setLearningWeeks(8);
        JobAgentContext context = new JobAgentContext("task-1", "public", request);
        context.putOutput("JDAnalyzerAgent", Map.of("jobProfile", "ai_infra"));
        context.putOutput("SkillGapAgent", Map.of("learningFocus", List.of("CUDA", "vLLM")));
        context.putOutput("ProjectEvaluatorAgent", Map.of(
                "recommendedProjects", List.of(Map.of(
                        "projectName", "vLLM",
                        "projectUrl", "https://github.com/vllm-project/vllm",
                        "score", 88,
                        "techStack", List.of("Python", "CUDA", "vLLM")
                ))
        ));

        JobAgentStepResult result = agent.execute(context);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> plans = (List<Map<String, Object>>) result.getOutput().get("plans");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> weeklyPlan = (List<Map<String, Object>>) plans.get(0).get("weeklyPlan");

        assertEquals("COMPLETED_WITH_TEMPLATE_FALLBACK", result.getStatus());
        assertFalse(plans.isEmpty());
        assertEquals(8, weeklyPlan.size());
    }
}
