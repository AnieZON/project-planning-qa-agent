package com.enterprise.iqk.agent.harness;

public record ActionRetryPolicy(
        boolean retryable,
        int maxAttempts,
        long baseDelayMs,
        long maxDelayMs,
        double jitterRatio
) {
    public ActionRetryPolicy {
        maxAttempts = Math.max(1, maxAttempts);
        baseDelayMs = Math.max(0, baseDelayMs);
        maxDelayMs = Math.max(baseDelayMs, maxDelayMs);
        jitterRatio = Math.max(0, Math.min(1, jitterRatio));
    }

    public static ActionRetryPolicy none() {
        return new ActionRetryPolicy(false, 1, 0, 0, 0);
    }

    public static ActionRetryPolicy transientErrors() {
        return new ActionRetryPolicy(true, 3, 1_000, 60_000, 0.2);
    }
}
