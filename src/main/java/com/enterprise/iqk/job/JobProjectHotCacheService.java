package com.enterprise.iqk.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobProjectHotCacheService {
    private static final double HOT_THRESHOLD = 5.0;
    private static final double DECAY_FACTOR = 0.85;
    private static final double CLEAN_THRESHOLD = 1.0;
    private static final int MAX_HOT_SIZE = 100;

    private final StringRedisTemplate redisTemplate;

    public List<String> hotUrls(String tenantId, int limit) {
        try {
            Set<String> urls = redisTemplate.opsForZSet()
                    .reverseRangeByScore(hotKey(tenantId), HOT_THRESHOLD, Double.MAX_VALUE, 0, Math.max(1, limit));
            return urls == null ? List.of() : new ArrayList<>(urls);
        } catch (RuntimeException ex) {
            log.debug("job project hot cache read failed: {}", ex.toString());
            return List.of();
        }
    }

    public void boost(String tenantId, String projectUrl, double delta) {
        if (!StringUtils.hasText(projectUrl)) {
            return;
        }
        try {
            redisTemplate.opsForZSet().incrementScore(hotKey(tenantId), projectUrl.trim(), Math.max(0.1, delta));
        } catch (RuntimeException ex) {
            log.debug("job project hot cache boost failed: {}", ex.toString());
        }
    }

    public void markLowScore(String tenantId, String projectUrl) {
        if (!StringUtils.hasText(projectUrl)) {
            return;
        }
        try {
            redisTemplate.opsForZSet().add(coldKey(tenantId), projectUrl.trim(), System.currentTimeMillis());
        } catch (RuntimeException ex) {
            log.debug("job project cold mark failed: {}", ex.toString());
        }
    }

    @Scheduled(fixedDelayString = "${app.job-agent.hot-cache-decay-ms:3600000}")
    public void decayAndCleanup() {
        try {
            Set<String> hotKeys = redisTemplate.keys("job-agent:project:hot:*");
            if (hotKeys == null || hotKeys.isEmpty()) {
                return;
            }
            for (String key : hotKeys) {
                decayKey(key);
                redisTemplate.opsForZSet().removeRangeByScore(key, Double.NEGATIVE_INFINITY, CLEAN_THRESHOLD);
                long currentSize = size(key);
                if (currentSize > MAX_HOT_SIZE) {
                    redisTemplate.opsForZSet().removeRange(key, 0, currentSize - MAX_HOT_SIZE - 1);
                }
            }
        } catch (RuntimeException ex) {
            log.debug("job project hot cache decay failed: {}", ex.toString());
        }
    }

    private void decayKey(String key) {
        Set<String> urls = redisTemplate.opsForZSet().range(key, 0, -1);
        if (urls == null) {
            return;
        }
        for (String url : urls) {
            Double score = redisTemplate.opsForZSet().score(key, url);
            if (score != null) {
                redisTemplate.opsForZSet().add(key, url, score * DECAY_FACTOR);
            }
        }
    }

    private long size(String key) {
        Long value = redisTemplate.opsForZSet().size(key);
        return value == null ? 0 : value;
    }

    private String hotKey(String tenantId) {
        return "job-agent:project:hot:" + normalizeTenant(tenantId);
    }

    private String coldKey(String tenantId) {
        return "job-agent:project:cold:" + normalizeTenant(tenantId);
    }

    private String normalizeTenant(String tenantId) {
        return StringUtils.hasText(tenantId) ? tenantId.trim() : "public";
    }
}
