package com.enterprise.iqk.job.agent;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobProjectOrchestratorTest {

    @Test
    void shouldExecuteStepsInOrderAndExposePriorOutputs() {
        JobProjectOrchestrator orchestrator = new JobProjectOrchestrator(List.of(
                new FirstStep(),
                new SecondStep()
        ));

        JobProjectOrchestrator.JobWorkflowResult result =
                orchestrator.execute("task-1", new JobPlanRequestVO());

        assertEquals(2, result.steps().size());
        assertEquals(1, result.steps().get(0).getStep());
        assertEquals(2, result.steps().get(1).getStep());
        assertTrue((Boolean) result.steps().get(1).getOutput().get("sawFirst"));
    }

    private static class FirstStep implements JobAgentStep {
        @Override
        public String name() {
            return "FirstStep";
        }

        @Override
        public JobAgentStepResult execute(JobAgentContext context) {
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED")
                    .message("first")
                    .output(Map.of("value", "first-output"))
                    .build();
        }
    }

    private static class SecondStep implements JobAgentStep {
        @Override
        public String name() {
            return "SecondStep";
        }

        @Override
        public JobAgentStepResult execute(JobAgentContext context) {
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED")
                    .message("second")
                    .output(Map.of("sawFirst", context.getOutputs().containsKey("FirstStep")))
                    .build();
        }
    }
}
