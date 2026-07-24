package com.enterprise.iqk.agent.harness;

public enum AgentToolOperationStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED,
    RETRY,
    COMPENSATING,
    ROLLED_BACK,
    DEAD_LETTER
}
