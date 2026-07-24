package com.enterprise.iqk.agent.harness;

import java.util.List;

public record ActionErrorSchema(
        String typeField,
        String codeField,
        String messageField,
        String retryableField,
        List<String> retryableCodes
) {
    public ActionErrorSchema {
        typeField = typeField == null || typeField.isBlank() ? "type" : typeField;
        codeField = codeField == null || codeField.isBlank() ? "code" : codeField;
        messageField = messageField == null || messageField.isBlank() ? "message" : messageField;
        retryableField = retryableField == null || retryableField.isBlank() ? "retryable" : retryableField;
        retryableCodes = retryableCodes == null ? List.of() : List.copyOf(retryableCodes);
    }

    public static ActionErrorSchema standard() {
        return new ActionErrorSchema("type", "code", "message", "retryable", List.of("timeout", "rate_limited", "temporarily_unavailable"));
    }
}
