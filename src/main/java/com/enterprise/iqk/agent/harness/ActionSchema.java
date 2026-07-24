package com.enterprise.iqk.agent.harness;

import java.util.List;
import java.util.Map;
import java.util.Set;

public record ActionSchema(
        String action,
        String name,
        String description,
        String runtime,
        List<ActionParameterSchema> parameters,
        ActionOutputSchema outputSchema,
        ActionErrorSchema errorSchema,
        Set<String> sensitiveFields,
        String version,
        String riskLevel,
        String costLevel,
        boolean trustedOnly,
        boolean idempotent,
        boolean parallelizable,
        boolean enabled,
        int rolloutPercent,
        int timeoutMs,
        ActionRetryPolicy retryPolicy,
        ActionCompensationSchema compensationSchema,
        Set<String> domains,
        Map<String, Object> permissionMetadata
) {
    public ActionSchema(String action,
                        String runtime,
                        Set<String> requiredFields,
                        Set<String> optionalFields,
                        Set<String> sensitiveFields,
                        String riskLevel,
                        boolean trustedOnly) {
        this(
                action,
                action,
                action,
                runtime,
                ActionParameterSchema.fromFields(requiredFields, optionalFields),
                ActionOutputSchema.standard(),
                ActionErrorSchema.standard(),
                sensitiveFields,
                "1.0.0",
                riskLevel,
                "low",
                trustedOnly,
                "read".equals(riskLevel),
                "read".equals(riskLevel),
                true,
                100,
                5_000,
                ActionRetryPolicy.none(),
                ActionCompensationSchema.none(),
                Set.of("general"),
                Map.of("trustedOnly", trustedOnly, "riskLevel", riskLevel)
        );
    }

    public ActionSchema {
        parameters = parameters == null ? List.of() : List.copyOf(parameters);
        outputSchema = outputSchema == null ? ActionOutputSchema.standard() : outputSchema;
        errorSchema = errorSchema == null ? ActionErrorSchema.standard() : errorSchema;
        sensitiveFields = sensitiveFields == null ? Set.of() : Set.copyOf(sensitiveFields);
        version = version == null || version.isBlank() ? "1.0.0" : version;
        riskLevel = riskLevel == null || riskLevel.isBlank() ? "read" : riskLevel;
        costLevel = costLevel == null || costLevel.isBlank() ? "low" : costLevel;
        rolloutPercent = Math.max(0, Math.min(100, rolloutPercent));
        timeoutMs = Math.max(0, timeoutMs);
        retryPolicy = retryPolicy == null ? ActionRetryPolicy.none() : retryPolicy;
        compensationSchema = compensationSchema == null ? ActionCompensationSchema.none() : compensationSchema;
        domains = domains == null ? Set.of("general") : Set.copyOf(domains);
        permissionMetadata = permissionMetadata == null ? Map.of() : Map.copyOf(permissionMetadata);
    }

    public boolean knowsField(String field) {
        return parameters.stream().anyMatch(parameter -> parameter.name().equals(field));
    }

    public Set<String> requiredFields() {
        return parameters.stream()
                .filter(ActionParameterSchema::required)
                .map(ActionParameterSchema::name)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public Set<String> optionalFields() {
        return parameters.stream()
                .filter(parameter -> !parameter.required())
                .map(ActionParameterSchema::name)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
