package com.enterprise.iqk.job;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import com.enterprise.iqk.domain.vo.JobPlanResponseVO;
import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentStep;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import com.enterprise.iqk.job.agent.JobProjectOrchestrator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JobProjectPlanServiceTest {

    @Test
    void shouldRejectRequestWithoutTargetOrJob() {
        JobProjectPlanService service = serviceWithSingleStep();

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.plan(new JobPlanRequestVO())
        );

        assertEquals("请至少填写目标岗位或岗位 JD", ex.getMessage());
    }

    @Test
    void shouldRejectNonGithubCandidateUrls() {
        JobProjectPlanService service = serviceWithSingleStep();
        JobPlanRequestVO request = validRequest();
        request.setCandidateProjectUrls(List.of("https://example.com/not-a-github-repo"));

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.plan(request)
        );

        assertEquals("候选项目链接只支持 https://github.com/{owner}/{repo}", ex.getMessage());
    }

    @Test
    void shouldClampLearningWeeksAndDesiredProjectCount() {
        JobProjectPlanService service = serviceWithSingleStep();
        JobPlanRequestVO request = validRequest();
        request.setLearningWeeks(99);
        request.setDesiredProjectCount(99);

        JobPlanResponseVO response = service.plan(request);

        assertEquals(16, response.getLearningWeeks());
        assertEquals("WORKFLOW_READY", response.getStatus());
        assertEquals(1, response.getWorkflowSteps().size());
    }

    private JobProjectPlanService serviceWithSingleStep() {
        JobProjectOrchestrator orchestrator = new JobProjectOrchestrator(List.of(new FixedStep()));
        return new JobProjectPlanService(new ObjectMapper(), orchestrator);
    }

    private JobPlanRequestVO validRequest() {
        JobPlanRequestVO request = new JobPlanRequestVO();
        request.setChatId("chat-1");
        request.setTargetRoles(List.of("后端开发"));
        return request;
    }

    private static class FixedStep implements JobAgentStep {
        @Override
        public String name() {
            return "FixedStep";
        }

        @Override
        public JobAgentStepResult execute(JobAgentContext context) {
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED")
                    .message("ok")
                    .output(Map.of("ok", true))
                    .build();
        }
    }
}
