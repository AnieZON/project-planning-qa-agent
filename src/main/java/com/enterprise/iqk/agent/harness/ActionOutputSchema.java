package com.enterprise.iqk.agent.harness;

import java.util.List;

public record ActionOutputSchema(
        List<String> statuses,
        String resultField,
        String errorField,
        String metadataField,
        String description
) {
    public ActionOutputSchema {
        statuses = statuses == null || statuses.isEmpty()
                ? List.of("success", "error", "empty", "partial")
                : List.copyOf(statuses);
        resultField = resultField == null || resultField.isBlank() ? "result" : resultField;
        errorField = errorField == null || errorField.isBlank() ? "error" : errorField;
        metadataField = metadataField == null || metadataField.isBlank() ? "metadata" : metadataField;
    }

    public static ActionOutputSchema standard() {
        return new ActionOutputSchema(
                List.of("success", "error", "empty", "partial"),
                "result",
                "error",
                "metadata",
                "Unified model-consumable output with explicit status, structured result, explainable error and optional metadata."
        );
    }
}
