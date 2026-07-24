package com.enterprise.iqk.agent.harness;

public record ActionCompensationSchema(
        boolean compensable,
        String compensationAction,
        String description
) {
    public ActionCompensationSchema {
        compensationAction = compensationAction == null ? "" : compensationAction;
        description = description == null ? "" : description;
    }

    public static ActionCompensationSchema none() {
        return new ActionCompensationSchema(false, "", "");
    }
}
