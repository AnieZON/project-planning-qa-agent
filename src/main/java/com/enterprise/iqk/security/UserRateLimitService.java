package com.enterprise.iqk.security;

import com.enterprise.iqk.config.properties.RateLimitProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.YearMonth;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;

@Service
@RequiredArgsConstructor
public class UserRateLimitService {
    private final RateLimitProperties properties;
    private final Map<String, SlidingWindow> requestWindows = new ConcurrentHashMap<>();
    private final Map<String, Semaphore> semaphores = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> dailyCounters = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> monthlyCounters = new ConcurrentHashMap<>();

    public RateLimitLease tryAcquire(String tenantId, String userId, String plan) {
        if (!properties.isEnabled() || !properties.isUserLimitEnabled()) {
            return RateLimitLease.allowed(null);
        }
        String normalizedTenant = TenantContext.normalize(tenantId);
        String normalizedUser = StringUtils.hasText(userId) ? userId : "anonymous";
        String key = normalizedTenant + ":" + normalizedUser;
        RateLimitProperties.PlanQuota quota = planQuota(plan);

        if (!requestWindows.computeIfAbsent(key, ignored -> new SlidingWindow())
                .tryAcquire(properties.getUserRequestsPerMinute(), 60_000L)) {
            return RateLimitLease.rejected("user_rate_limit_exceeded", "user request rate limit exceeded");
        }
        if (increment(dailyCounters, key + ":" + LocalDate.now()) > quota.getDailyRequests()) {
            return RateLimitLease.rejected("daily_quota_exceeded", "daily quota exceeded for plan: " + safePlan(plan));
        }
        if (increment(monthlyCounters, key + ":" + YearMonth.now()) > quota.getMonthlyRequests()) {
            return RateLimitLease.rejected("monthly_quota_exceeded", "monthly quota exceeded for plan: " + safePlan(plan));
        }

        Semaphore semaphore = semaphores.computeIfAbsent(key,
                ignored -> new Semaphore(Math.max(1, properties.getUserConcurrentRequests())));
        if (!semaphore.tryAcquire()) {
            return RateLimitLease.rejected("user_concurrency_exceeded", "user concurrency limit exceeded");
        }
        return RateLimitLease.allowed(semaphore);
    }

    private long increment(Map<String, AtomicLong> counters, String key) {
        return counters.computeIfAbsent(key, ignored -> new AtomicLong()).incrementAndGet();
    }

    private RateLimitProperties.PlanQuota planQuota(String plan) {
        return properties.getPlans().getOrDefault(safePlan(plan),
                properties.getPlans().getOrDefault("free", new RateLimitProperties.PlanQuota(200, 2_000)));
    }

    private String safePlan(String plan) {
        return StringUtils.hasText(plan) ? plan.trim().toLowerCase() : "free";
    }

    private static class SlidingWindow {
        private final Deque<Long> timestamps = new ArrayDeque<>();

        synchronized boolean tryAcquire(int limit, long windowMs) {
            long now = System.currentTimeMillis();
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= now - windowMs) {
                timestamps.removeFirst();
            }
            if (timestamps.size() >= limit) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }
    }

    public record RateLimitLease(boolean allowed, String code, String message, Semaphore semaphore) implements AutoCloseable {
        static RateLimitLease allowed(Semaphore semaphore) {
            return new RateLimitLease(true, "", "", semaphore);
        }

        static RateLimitLease rejected(String code, String message) {
            return new RateLimitLease(false, code, message, null);
        }

        @Override
        public void close() {
            if (semaphore != null) {
                semaphore.release();
            }
        }
    }
}
