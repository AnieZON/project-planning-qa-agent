package com.enterprise.iqk.agent.harness;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public record ActionParameterSchema(
        String name,
        String description,
        String type,
        boolean required,
        List<String> enumValues,
        Object defaultValue
) {
    public ActionParameterSchema {
        enumValues = enumValues == null ? List.of() : List.copyOf(enumValues);
    }

    public static ActionParameterSchema required(String name, String type, String description) {
        return new ActionParameterSchema(name, description, type, true, List.of(), null);
    }

    public static ActionParameterSchema optional(String name, String type, String description, Object defaultValue) {
        return new ActionParameterSchema(name, description, type, false, List.of(), defaultValue);
    }

    public static ActionParameterSchema enumParam(String name,
                                                  String description,
                                                  boolean required,
                                                  List<String> enumValues,
                                                  Object defaultValue) {
        return new ActionParameterSchema(name, description, "string", required, enumValues, defaultValue);
    }

    public static List<ActionParameterSchema> fromFields(Set<String> requiredFields, Set<String> optionalFields) {
        List<ActionParameterSchema> parameters = new ArrayList<>();
        if (requiredFields != null) {
            requiredFields.stream()
                    .sorted()
                    .map(field -> required(field, "object", field))
                    .forEach(parameters::add);
        }
        if (optionalFields != null) {
            optionalFields.stream()
                    .sorted()
                    .map(field -> optional(field, "object", field, null))
                    .forEach(parameters::add);
        }
        return List.copyOf(parameters);
    }
}
