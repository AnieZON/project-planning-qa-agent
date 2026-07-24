package com.enterprise.iqk.job.agent;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import com.enterprise.iqk.security.TenantContext;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class JobProjectOrchestrator {
    private final List<JobAgentStep> steps;

    public JobWorkflowResult execute(String taskId, JobPlanRequestVO request) {
        JobAgentContext context = new JobAgentContext(taskId, currentTenantId(), request);
        List<JobAgentStepResult> results = new ArrayList<>();
        int index = 1;
        for (JobAgentStep step : steps) {
            long started = System.nanoTime();
            JobAgentStepResult result = step.execute(context);
            result.setStep(index);
            result.setLatencyMs(elapsedMs(started));
            context.putOutput(step.name(), result.getOutput());
            results.add(result);
            index++;
        }
        return new JobWorkflowResult(context, results);
    }

    private String currentTenantId() {
        return TenantContext.normalize(MDC.get(TenantContext.TENANT_REQUEST_ATTRIBUTE));
    }

    private long elapsedMs(long startedNs) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs);
    }

    public record JobWorkflowResult(JobAgentContext context, List<JobAgentStepResult> steps) {
    }
}
