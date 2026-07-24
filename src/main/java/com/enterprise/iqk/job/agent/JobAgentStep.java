package com.enterprise.iqk.job.agent;

public interface JobAgentStep {
    String name();

    JobAgentStepResult execute(JobAgentContext context);
}
