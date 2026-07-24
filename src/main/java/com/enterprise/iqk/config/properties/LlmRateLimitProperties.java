package com.enterprise.iqk.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

@Data
@ConfigurationProperties(prefix = "app.llm-rate-limit")
public class LlmRateLimitProperties {
    private boolean enabled = true;
    private long defaultRpm = 60;
    private long defaultTpm = 60_000;
    private Map<String, ModelLimit> models = new LinkedHashMap<>();

    @Data
    public static class ModelLimit {
        private long rpm = 60;
        private long tpm = 60_000;
    }
}
