package com.enterprise.iqk.llm;

import com.enterprise.iqk.config.properties.LlmRateLimitProperties;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class LlmRateLimitService {
    private final LlmRateLimitProperties properties;
    private final Map<String, Bucket> requestBuckets = new ConcurrentHashMap<>();
    private final Map<String, Bucket> tokenBuckets = new ConcurrentHashMap<>();

    public boolean tryAcquireRequest(String model) {
        if (!properties.isEnabled()) {
            return true;
        }
        String key = safeModel(model);
        return requestBuckets.computeIfAbsent(key, ignored -> requestBucket(key)).tryConsume(1);
    }

    public boolean tryConsumeTokens(String model, long tokens) {
        if (!properties.isEnabled()) {
            return true;
        }
        long safeTokens = Math.max(0, tokens);
        if (safeTokens == 0) {
            return true;
        }
        String key = safeModel(model);
        return tokenBuckets.computeIfAbsent(key, ignored -> tokenBucket(key)).tryConsume(safeTokens);
    }

    private Bucket requestBucket(String model) {
        long rpm = Math.max(1, modelLimit(model).rpm);
        return Bucket.builder()
                .addLimit(Bandwidth.classic(rpm, Refill.greedy(rpm, Duration.ofMinutes(1))))
                .build();
    }

    private Bucket tokenBucket(String model) {
        long tpm = Math.max(1, modelLimit(model).tpm);
        return Bucket.builder()
                .addLimit(Bandwidth.classic(tpm, Refill.greedy(tpm, Duration.ofMinutes(1))))
                .build();
    }

    private ModelLimit modelLimit(String model) {
        LlmRateLimitProperties.ModelLimit configured = properties.getModels().get(model);
        if (configured == null) {
            configured = new LlmRateLimitProperties.ModelLimit();
            configured.setRpm(properties.getDefaultRpm());
            configured.setTpm(properties.getDefaultTpm());
        }
        return new ModelLimit(configured.getRpm(), configured.getTpm());
    }

    private String safeModel(String model) {
        return StringUtils.hasText(model) ? model.trim() : "unknown";
    }

    private record ModelLimit(long rpm, long tpm) {
    }
}
