package com.enterprise.iqk.llm;

import com.enterprise.iqk.config.properties.LlmRateLimitProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmRateLimitServiceTest {
    @Test
    void shouldLimitRequestsAndTokensPerModel() {
        LlmRateLimitProperties properties = new LlmRateLimitProperties();
        LlmRateLimitProperties.ModelLimit limit = new LlmRateLimitProperties.ModelLimit();
        limit.setRpm(1);
        limit.setTpm(5);
        properties.getModels().put("qwen-plus", limit);

        LlmRateLimitService service = new LlmRateLimitService(properties);

        assertTrue(service.tryAcquireRequest("qwen-plus"));
        assertFalse(service.tryAcquireRequest("qwen-plus"));
        assertTrue(service.tryConsumeTokens("qwen-plus", 5));
        assertFalse(service.tryConsumeTokens("qwen-plus", 1));
    }
}
