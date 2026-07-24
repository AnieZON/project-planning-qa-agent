package com.enterprise.iqk.job.agent.steps;

import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentLlmJsonService;
import com.enterprise.iqk.job.agent.JobAgentStep;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@Order(60)
@RequiredArgsConstructor
public class LearningPlannerAgent implements JobAgentStep {
    private final JobAgentLlmJsonService llmJsonService;

    @Override
    public String name() {
        return "LearningPlannerAgent";
    }

    @Override
    public JobAgentStepResult execute(JobAgentContext context) {
        int weeks = normalizeWeeks(context.getRequest().getLearningWeeks());
        List<Map<String, Object>> recommendedProjects = recommendedProjects(context);
        if (recommendedProjects.isEmpty()) {
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("AWAITING_RECOMMENDED_PROJECTS")
                    .message("暂无推荐项目，无法生成学习计划。")
                    .output(Map.of("learningWeeks", weeks, "plans", List.of()))
                    .build();
        }

        List<String> learningFocus = stringList(gapOutput(context).get("learningFocus"));
        String jobProfile = String.valueOf(jdOutput(context).getOrDefault("jobProfile", "mixed"));
        List<Map<String, Object>> projectPlans = new ArrayList<>();
        for (int i = 0; i < recommendedProjects.size(); i++) {
            projectPlans.add(buildProjectPlan(recommendedProjects.get(i), i + 1, weeks, learningFocus, jobProfile));
        }
        Map<String, Object> fallback = Map.of(
                "learningWeeks", weeks,
                "planStyle", "两个项目压缩到秋招冲刺节奏内学习",
                "plans", projectPlans,
                "globalMilestones", buildGlobalMilestones(weeks)
        );
        try {
            Map<String, Object> output = modelPlan(context, fallback);
            output.putIfAbsent("learningWeeks", weeks);
            output.putIfAbsent("plans", projectPlans);
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED")
                    .message("已通过大模型为推荐项目生成学习计划。")
                    .output(output)
                    .build();
        } catch (RuntimeException ex) {
            Map<String, Object> output = new LinkedHashMap<>(fallback);
            output.put("fallbackReason", ex.getMessage());
            return JobAgentStepResult.builder()
                    .agentName(name())
                    .status("COMPLETED_WITH_TEMPLATE_FALLBACK")
                    .message("模型学习计划生成失败，已使用模板计划兜底。")
                    .output(output)
                    .build();
        }
    }

    private Map<String, Object> modelPlan(JobAgentContext context, Map<String, Object> fallback) {
        String system = "你是求职项目学习规划 Agent。只返回严格 JSON，不要输出解释文字。";
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("request", context.getRequest());
        input.put("jdAnalysis", context.getOutputs().get("JDAnalyzerAgent"));
        input.put("skillGap", context.getOutputs().get("SkillGapAgent"));
        input.put("projectEvaluation", context.getOutputs().get("ProjectEvaluatorAgent"));
        input.put("fallbackTemplate", fallback);
        String user = """
                请生成面向秋招简历项目的学习计划，返回 JSON：
                learningWeeks: number,
                planStyle: string,
                plans: [{
                  rank:number,
                  projectName:string,
                  projectUrl:string,
                  learningGoals:string[],
                  weeklyPlan:[{week:number, theme:string, tasks:string[], acceptance:string}],
                  deliverables:string[],
                  resumePitch:string
                }],
                globalMilestones:string[],
                interviewFocus:string[].
                计划必须贴合目标岗位，不要把无关技术写成重点。

                输入：
                %s
                """.formatted(llmJsonService.toJson(input));
        return llmJsonService.askJson(context, "job_learning_plan", system, user, 1400);
    }

    private Map<String, Object> buildProjectPlan(Map<String, Object> project,
                                                 int rank,
                                                 int weeks,
                                                 List<String> learningFocus,
                                                 String jobProfile) {
        List<String> techStack = stringList(project.get("techStack"));
        List<String> focus = mergeFocus(learningFocus, techStack);
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("rank", rank);
        plan.put("projectName", project.getOrDefault("projectName", ""));
        plan.put("projectUrl", project.getOrDefault("projectUrl", ""));
        plan.put("score", project.getOrDefault("score", 0));
        plan.put("techStack", techStack);
        plan.put("learningGoals", buildLearningGoals(project, focus));
        plan.put("weeklyPlan", buildWeeklyPlan(project, weeks, focus, jobProfile));
        plan.put("deliverables", buildDeliverables(project));
        plan.put("resumePitch", buildResumePitch(project, techStack, jobProfile));
        return plan;
    }

    private List<Map<String, Object>> buildWeeklyPlan(Map<String, Object> project,
                                                      int weeks,
                                                      List<String> focus,
                                                      String jobProfile) {
        List<Map<String, Object>> plan = new ArrayList<>();
        List<String> projectTech = stringList(project.get("techStack"));
        for (int week = 1; week <= weeks; week++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("week", week);
            item.put("theme", themeForWeek(week, weeks, jobProfile));
            item.put("tasks", tasksForWeek(week, weeks, project, focus, projectTech, jobProfile));
            item.put("acceptance", acceptanceForWeek(week, weeks));
            plan.add(item);
        }
        return plan;
    }

    private List<String> tasksForWeek(int week,
                                      int weeks,
                                      Map<String, Object> project,
                                      List<String> focus,
                                      List<String> projectTech,
                                      String jobProfile) {
        if (week == 1) {
            return List.of(
                    "在本地或 Docker 中拉起项目，记录启动命令和必要环境变量。",
                    "阅读 README、docker-compose、数据库迁移脚本和主要模块目录结构。",
                    "画出项目地图：前端入口、后端入口、数据库表、外部服务和 AI 接口。"
            );
        }
        if (week == 2) {
            return List.of(
                    "集中学习核心技术栈：" + joinTop(projectTech, 6) + "。",
                    "追踪一次完整请求：从 Controller/API 入口到 Service、数据库或模型调用。",
                    "写一份简短架构笔记，用条目描述调用时序。"
            );
        }
        if (week == 3) {
            return List.of(
                    "集中补齐短板技术：" + joinTop(focus, 6) + "。",
                    "在主业务流程附近添加日志或 trace 输出。",
                    "总结关键类、数据对象和配置文件。"
            );
        }
        if (week == 4) {
            return List.of(
                    isInfraProfile(jobProfile)
                            ? "实现一个小型二开功能，例如推理服务压测、批处理参数调优、调度策略模拟或监控指标补充。"
                            : "实现一个小型二开功能，例如项目推荐、RAG、Agent 工作流或用户配置。",
                    "补充基础参数校验和失败提示。",
                    "运行编译/构建，记录改造前后的行为差异。"
            );
        }
        if (week == 5) {
            return List.of(
                    "深入理解存储和缓存：数据库表结构、Redis 用法、持久化边界。",
                    "新增或优化一个持久化字段、评分字段或缓存字段。",
                    "准备一段关于数据流和一致性的面试讲解。"
            );
        }
        if (week == 6) {
            return isInfraProfile(jobProfile) ? List.of(
                    "深入理解 AI Infra 链路：训练任务、推理服务、显存/吞吐/延迟指标、资源调度和故障恢复。",
                    "做一个可展示的 Infra 优化，例如推理压测对比、量化/批处理参数实验或训练配置分析。",
                    "整理性能指标、成本指标和稳定性兜底策略。"
            ) : List.of(
                    "深入理解 AI 应用链路：Prompt、工具调用、RAG 检索、模型路由或流式响应。",
                    "做一个可展示的 AI 链路优化，例如评分理由优化或结构化输出。",
                    "整理失败场景和兜底策略。"
            );
        }
        if (week == weeks - 1) {
            return List.of(
                    "使用 Docker Compose 部署或演练部署流程。",
                    "准备演示数据和 3 分钟项目演示稿。",
                    "整理你自己的二开版本 README 笔记。"
            );
        }
        if (week == weeks) {
            return List.of(
                    "提炼简历项目描述：背景、动作、技术栈、结果和可量化价值。",
                    "准备面试问答：架构、数据库、缓存、AI 链路、部署、瓶颈。",
                    "固定一个稳定演示分支，并保存最终截图。"
            );
        }
        return List.of(
                "继续推进功能开发和源码阅读。",
                "完善测试、日志和异常处理。",
                "整理周学习笔记，并转化为面试表达。"
        );
    }

    private String themeForWeek(int week, int weeks, String jobProfile) {
        if (week == 1) {
            return "运行项目并建立项目地图";
        }
        if (week == 2) {
            return "阅读核心架构和请求链路";
        }
        if (week == 3) {
            return "补齐技能短板";
        }
        if (week == 4) {
            return "完成第一个二开功能";
        }
        if (week == 5) {
            return "存储、缓存和数据模型";
        }
        if (week == 6) {
            return isInfraProfile(jobProfile) ? "训练/推理基础设施和性能优化" : "AI 工作流和结构化输出";
        }
        if (week == weeks - 1) {
            return "部署和演示演练";
        }
        if (week == weeks) {
            return "简历和面试包装";
        }
        return "功能打磨和工程质量";
    }

    private String acceptanceForWeek(int week, int weeks) {
        if (week == 1) {
            return "项目可以成功启动，并完成主要模块地图。";
        }
        if (week == 4) {
            return "至少一个二开功能可以编译通过并完成演示。";
        }
        if (week == weeks) {
            return "简历项目描述、演示稿和面试问答准备完成。";
        }
        return "周笔记包含源码位置、已学习技术栈和剩余问题。";
    }

    private List<String> buildLearningGoals(Map<String, Object> project, List<String> focus) {
        List<String> goals = new ArrayList<>();
        goals.add("理解项目业务场景，并说明它为什么适合目标岗位。");
        goals.add("讲清楚完整请求链路、核心数据对象和主要外部依赖。");
        if (!focus.isEmpty()) {
            goals.add("通过项目重点补强：" + joinTop(focus, 8) + "。");
        }
        goals.add("完成至少一个可以展示的二开功能。");
        goals.add("把项目沉淀为简历描述和面试表达。");
        return goals;
    }

    private List<String> buildDeliverables(Map<String, Object> project) {
        String name = String.valueOf(project.getOrDefault("projectName", "项目"));
        return List.of(
                name + " 本地运行笔记",
                name + " 架构和请求链路笔记",
                name + " 二开功能",
                name + " 部署/演示脚本",
                name + " 简历描述和面试问答"
        );
    }

    private String buildResumePitch(Map<String, Object> project, List<String> techStack, String jobProfile) {
        if (isInfraProfile(jobProfile)) {
            return "基于 " + project.getOrDefault("projectName", "该项目")
                    + " 学习大模型训练/推理基础设施，围绕 "
                    + joinTop(techStack, 8)
                    + "，完成运行、压测、性能指标分析和可展示优化实验。";
        }
        return "基于 " + project.getOrDefault("projectName", "该项目")
                + " 完成求职项目学习 Agent 的二次开发，使用 "
                + joinTop(techStack, 8)
                + "，实现可追踪的项目推荐和学习计划输出，并整理为可部署演示。";
    }

    private List<String> buildGlobalMilestones(int weeks) {
        return List.of(
                "第 1-2 周：跑通项目并理解架构。",
                "第 3-4 周：补齐关键短板并完成第一个功能。",
                "第 5-6 周：深入数据库/缓存/AI 工作流并提升工程质量。",
                "第 " + Math.max(7, weeks - 1) + "-" + weeks + " 周：部署、演示和简历包装。"
        );
    }

    private List<String> mergeFocus(List<String> learningFocus, List<String> techStack) {
        List<String> result = new ArrayList<>();
        for (String item : learningFocus) {
            if (StringUtils.hasText(item) && !result.contains(item)) {
                result.add(item);
            }
        }
        for (String item : techStack) {
            if (StringUtils.hasText(item) && !result.contains(item)) {
                result.add(item);
            }
        }
        return result;
    }

    private int normalizeWeeks(Integer rawWeeks) {
        int weeks = rawWeeks == null ? 8 : rawWeeks;
        return Math.max(4, Math.min(12, weeks));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> recommendedProjects(JobAgentContext context) {
        Object raw = context.getOutputs().get("ProjectEvaluatorAgent");
        if (raw instanceof Map<?, ?> map) {
            Object projects = map.get("recommendedProjects");
            if (projects instanceof List<?> list) {
                List<Map<String, Object>> result = new ArrayList<>();
                for (Object item : list) {
                    if (item instanceof Map<?, ?> project) {
                        result.add((Map<String, Object>) project);
                    }
                }
                return result;
            }
        }
        return List.of();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> gapOutput(JobAgentContext context) {
        Object raw = context.getOutputs().get("SkillGapAgent");
        return raw instanceof Map<?, ?> ? (Map<String, Object>) raw : Map.of();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> jdOutput(JobAgentContext context) {
        Object raw = context.getOutputs().get("JDAnalyzerAgent");
        return raw instanceof Map<?, ?> ? (Map<String, Object>) raw : Map.of();
    }

    private boolean isInfraProfile(String jobProfile) {
        return "ai_infra".equalsIgnoreCase(jobProfile);
    }

    private String joinTop(List<String> values, int limit) {
        List<String> top = values == null ? List.of() : values.stream()
                .filter(StringUtils::hasText)
                .distinct()
                .limit(limit)
                .toList();
        return top.isEmpty() ? "项目核心技术栈" : String.join("、", top);
    }

    private List<String> stringList(Object raw) {
        if (raw instanceof List<?> list) {
            return list.stream()
                    .map(String::valueOf)
                    .filter(StringUtils::hasText)
                    .toList();
        }
        return List.of();
    }
}
