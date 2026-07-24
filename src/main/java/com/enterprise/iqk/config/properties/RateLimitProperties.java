package com.enterprise.iqk.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

@Data
@ConfigurationProperties(prefix = "app.rate-limit")
public class RateLimitProperties {
    private boolean enabled = true;
    private long capacity = 60;
    private long refillTokens = 60;
    private long refillSeconds = 60;
    private boolean userLimitEnabled = true;
    private int userRequestsPerMinute = 10;
    private int userConcurrentRequests = 3;
    private Map<String, PlanQuota> plans = defaultPlans();

    private static Map<String, PlanQuota> defaultPlans() {
        Map<String, PlanQuota> defaults = new LinkedHashMap<>();
        defaults.put("free", new PlanQuota(200, 2_000));
        defaults.put("pro", new PlanQuota(2_000, 50_000));
        defaults.put("enterprise", new PlanQuota(20_000, 500_000));
        return defaults;
    }

    @Data
    public static class PlanQuota {
        private long dailyRequests;
        private long monthlyRequests;

        public PlanQuota() {
        }

        public PlanQuota(long dailyRequests, long monthlyRequests) {
            this.dailyRequests = dailyRequests;
            this.monthlyRequests = monthlyRequests;
        }
    }
}
