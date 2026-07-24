package com.enterprise.iqk.domain.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class JobPlanRequestVO {
    private String chatId;
    private String modelProfile;
    private List<String> targetRoles = new ArrayList<>();
    private Integer learningWeeks;
    private Integer desiredProjectCount;
    private List<String> preferredTechStack = new ArrayList<>();
    private List<SkillProfileVO> currentSkills = new ArrayList<>();
    private List<JobPostingVO> jobs = new ArrayList<>();
    private List<String> candidateProjectUrls = new ArrayList<>();

    @Data
    public static class SkillProfileVO {
        private String techStack;
        private String level;
    }

    @Data
    public static class JobPostingVO {
        private String companyName;
        private String jobTitle;
        private String jd;
    }
}
