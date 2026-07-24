package com.enterprise.iqk.job.agent.steps;

import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentLlmJsonService;
import com.enterprise.iqk.job.agent.JobAgentStep;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
@Order(70)
@RequiredArgsConstructor
public class ResumeWriterAgent implements JobAgentStep {
    private final JobAgentLlmJsonService llmJsonService;

    @Override
    public String name() {
        return "ResumeWriterAgent";
    }

    @Override
    public JobAgentStepResult execute(JobAgentContext context) {
        Map<String, Object> fallback = Map.of("deliverable", "简历项目描述和面试讲解要点");
        try {
            Map<String, Object> output = modelResume(context);
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED")
                    .message("已通过大模型生成简历项目表达和面试讲解要点。")
                    .output(output)
                    .build();
        } catch (RuntimeException ex) {
            Map<String, Object> output = new LinkedHashMap<>(fallback);
            output.put("fallbackReason", ex.getMessage());
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED_WITH_TEMPLATE_FALLBACK")
                    .message("模型简历表达生成失败，已返回简历产物骨架。")
                    .output(output)
                    .build();
        }
    }

    private Map<String, Object> modelResume(JobAgentContext context) {
        String system = "你是秋招简历项目包装 Agent。只返回严格 JSON，不要输出解释文字。";
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("request", context.getRequest());
        input.put("jdAnalysis", context.getOutputs().get("JDAnalyzerAgent"));
        input.put("projectEvaluation", context.getOutputs().get("ProjectEvaluatorAgent"));
        input.put("learningPlan", context.getOutputs().get("LearningPlannerAgent"));
        String user = """
                请为推荐项目生成简历和面试表达，返回 JSON：
                resumeBullets: string[],
                projectPitch: string,
                interviewTalkingPoints: string[],
                riskQuestions: [{question:string, answerHint:string}],
                metricsToPrepare: string[].
                内容必须基于推荐项目和目标岗位，不要虚构已经完成的量化成果。

                输入：
                %s
                """.formatted(llmJsonService.toJson(input));
        return llmJsonService.askJson(context, "job_resume_writer", system, user, 1000);
    }
}
