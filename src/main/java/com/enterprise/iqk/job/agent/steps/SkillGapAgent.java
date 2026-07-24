package com.enterprise.iqk.job.agent.steps;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentLlmJsonService;
import com.enterprise.iqk.job.agent.JobAgentStep;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
@Order(20)
@RequiredArgsConstructor
public class SkillGapAgent implements JobAgentStep {
    private static final Map<String, Integer> LEVEL_RANK = Map.of(
            "未接触", 0,
            "了解", 1,
            "入门", 2,
            "熟悉", 3,
            "熟练", 4
    );

    private final JobAgentLlmJsonService llmJsonService;

    @Override
    public String name() {
        return "SkillGapAgent";
    }

    @Override
    public JobAgentStepResult execute(JobAgentContext context) {
        Map<String, Integer> userSkills = userSkillRanks(context.getRequest());
        List<String> requiredTech = requiredTechStack(context);
        Map<String, Object> fallback = analyzeGap(requiredTech, userSkills);
        try {
            Map<String, Object> output = modelGap(context, requiredTech, userSkills, fallback);
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED")
                    .message("已通过大模型完成技能差距分析，并保留规则兜底结果。")
                    .output(output)
                    .build();
        } catch (RuntimeException ex) {
            fallback.put("fallbackReason", ex.getMessage());
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED_WITH_RULE_FALLBACK")
                    .message("模型技能差距分析失败，已改用规则方式分析。")
                    .output(fallback)
                    .build();
        }
    }

    private Map<String, Object> modelGap(JobAgentContext context,
                                         List<String> requiredTech,
                                         Map<String, Integer> userSkills,
                                         Map<String, Object> fallback) {
        String system = "你是求职技能差距分析 Agent。只返回严格 JSON，不要输出解释文字。";
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("jdAnalysis", context.getOutputs().get("JDAnalyzerAgent"));
        input.put("requiredTechStack", requiredTech);
        input.put("userSkillsRank", userSkills);
        input.put("fallback", fallback);
        String user = """
                请根据岗位 JD 分析、必需技术栈和用户当前技能，返回 JSON：
                readySkills: string[],
                mediumPriorityGaps: string[],
                highPriorityGaps: string[],
                learningFocus: string[],
                gapReasons: [{name:string, priority:"high"|"medium"|"low", reason:string}],
                summary: string.

                输入：
                %s
                """.formatted(llmJsonService.toJson(input));
        Map<String, Object> output = llmJsonService.askJson(context, "job_skill_gap", system, user, 700);
        output.putIfAbsent("learningFocus", fallback.getOrDefault("learningFocus", List.of()));
        return output;
    }

    private Map<String, Object> analyzeGap(List<String> requiredTech, Map<String, Integer> userSkills) {
        List<String> ready = requiredTech.stream()
                .filter(tech -> rankOf(userSkills, tech) >= 3)
                .toList();
        List<String> mediumGap = requiredTech.stream()
                .filter(tech -> {
                    int rank = rankOf(userSkills, tech);
                    return rank > 0 && rank < 3;
                })
                .toList();
        List<String> highGap = requiredTech.stream()
                .filter(tech -> rankOf(userSkills, tech) == 0)
                .toList();
        List<String> learningFocus = requiredTech.stream()
                .filter(tech -> rankOf(userSkills, tech) < 3)
                .limit(10)
                .toList();

        Map<String, Object> output = new LinkedHashMap<>();
        output.put("readySkills", ready);
        output.put("mediumPriorityGaps", mediumGap);
        output.put("highPriorityGaps", highGap);
        output.put("learningFocus", learningFocus);
        output.put("summary", buildSummary(ready, mediumGap, highGap));
        return output;
    }

    @SuppressWarnings("unchecked")
    private List<String> requiredTechStack(JobAgentContext context) {
        Object raw = context.getOutputs().get("JDAnalyzerAgent");
        if (raw instanceof Map<?, ?> map) {
            Object required = map.get("requiredTechStack");
            if (required instanceof List<?> list) {
                return list.stream()
                        .map(String::valueOf)
                        .filter(StringUtils::hasText)
                        .toList();
            }
        }
        List<String> preferred = context.getRequest().getPreferredTechStack();
        return preferred == null ? List.of() : preferred.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .toList();
    }

    private Map<String, Integer> userSkillRanks(JobPlanRequestVO request) {
        Map<String, Integer> ranks = new LinkedHashMap<>();
        if (request.getCurrentSkills() == null) {
            return ranks;
        }
        for (JobPlanRequestVO.SkillProfileVO skill : request.getCurrentSkills()) {
            if (!StringUtils.hasText(skill.getTechStack())) {
                continue;
            }
            String normalized = normalize(skill.getTechStack());
            int rank = LEVEL_RANK.getOrDefault(skill.getLevel(), 0);
            ranks.merge(normalized, rank, Math::max);
        }
        return ranks;
    }

    private int rankOf(Map<String, Integer> userSkills, String tech) {
        String normalized = normalize(tech);
        Integer exact = userSkills.get(normalized);
        if (exact != null) {
            return exact;
        }
        return userSkills.entrySet().stream()
                .filter(entry -> normalized.contains(entry.getKey()) || entry.getKey().contains(normalized))
                .map(Map.Entry::getValue)
                .max(Integer::compareTo)
                .orElse(0);
    }

    private String normalize(String value) {
        return StringUtils.hasText(value) ? value.trim().toLowerCase(Locale.ROOT) : "";
    }

    private String buildSummary(List<String> ready, List<String> mediumGap, List<String> highGap) {
        return "已具备技能 " + ready.size()
                + " 项，中等优先级短板 " + mediumGap.size()
                + " 项，高优先级短板 " + highGap.size() + " 项。";
    }
}
