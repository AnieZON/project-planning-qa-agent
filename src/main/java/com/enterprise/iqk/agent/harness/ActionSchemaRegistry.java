package com.enterprise.iqk.agent.harness;

import com.enterprise.iqk.config.properties.AgentHarnessProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public class ActionSchemaRegistry {
    private static final ActionOutputSchema STANDARD_OUTPUT = ActionOutputSchema.standard();
    private static final ActionErrorSchema STANDARD_ERROR = ActionErrorSchema.standard();

    private final Map<String, ActionSchema> schemas = new LinkedHashMap<>();

    public ActionSchemaRegistry() {
        this(new AgentHarnessProperties());
    }

    @Autowired
    public ActionSchemaRegistry(AgentHarnessProperties harnessProperties) {
        register(schema(
                "rag_search",
                "Search knowledge base",
                "Retrieve answer evidence from the enterprise knowledge base.",
                "builtin",
                List.of(ActionParameterSchema.optional("query", "string",
                        "Natural language search query. Defaults to the current user prompt when omitted.", null)),
                Set.of(),
                "1.0.0",
                "read",
                "medium",
                false,
                true,
                true,
                8_000,
                ActionRetryPolicy.transientErrors(),
                ActionCompensationSchema.none(),
                Set.of("rag", "knowledge")
        ));

        register(schema(
                "mcp_call",
                "Call MCP tool",
                "Call an approved remote MCP tool through a named server and tool contract.",
                "mcp",
                List.of(
                        ActionParameterSchema.required("server", "string", "Configured MCP server key."),
                        ActionParameterSchema.required("tool", "string", "Concrete tool name exposed by the MCP server."),
                        ActionParameterSchema.required("arguments", "object", "Named argument object expected by the target MCP tool.")
                ),
                Set.of("arguments"),
                "1.0.0",
                "external",
                "variable",
                true,
                false,
                false,
                10_000,
                ActionRetryPolicy.transientErrors(),
                new ActionCompensationSchema(false, "", "Remote MCP compensation must be declared by each concrete tool."),
                Set.of("external_tool")
        ));

        register(schema(
                "workspace_list_files",
                "List workspace files",
                "List files below an explicit workspace path.",
                "workspace",
                List.of(
                        ActionParameterSchema.optional("path", "string", "Workspace-relative directory path.", "."),
                        ActionParameterSchema.optional("maxDepth", "integer", "Maximum directory depth to scan.", 3)
                ),
                Set.of(),
                "1.0.0",
                "read",
                "low",
                true,
                true,
                true,
                5_000,
                ActionRetryPolicy.none(),
                ActionCompensationSchema.none(),
                Set.of("workspace")
        ));
        register(schema(
                "workspace_read_file",
                "Read workspace file",
                "Read a bounded amount of text from a workspace-relative file.",
                "workspace",
                List.of(
                        ActionParameterSchema.required("path", "string", "Workspace-relative file path."),
                        ActionParameterSchema.optional("maxBytes", "integer", "Maximum bytes to read from the file.", 20_000)
                ),
                Set.of(),
                "1.0.0",
                "read",
                "low",
                true,
                true,
                true,
                5_000,
                ActionRetryPolicy.none(),
                ActionCompensationSchema.none(),
                Set.of("workspace")
        ));
        register(schema(
                "workspace_search_text",
                "Search workspace text",
                "Search text in workspace files with bounded result count.",
                "workspace",
                List.of(
                        ActionParameterSchema.required("query", "string", "Literal or regex search query."),
                        ActionParameterSchema.optional("path", "string", "Workspace-relative directory or file path to search.", "."),
                        ActionParameterSchema.optional("maxMatches", "integer", "Maximum matching lines to return.", 50)
                ),
                Set.of(),
                "1.0.0",
                "read",
                "low",
                true,
                true,
                true,
                8_000,
                ActionRetryPolicy.none(),
                ActionCompensationSchema.none(),
                Set.of("workspace")
        ));
        register(schema(
                "workspace_propose_patch",
                "Preview workspace patch",
                "Validate and preview a file patch without applying it.",
                "workspace",
                List.of(
                        ActionParameterSchema.required("path", "string", "Workspace-relative target file path."),
                        ActionParameterSchema.optional("content", "string", "Full proposed replacement content.", null),
                        ActionParameterSchema.optional("patch", "string", "Unified diff patch to preview.", null),
                        ActionParameterSchema.optional("summary", "string", "Short human-readable change summary.", "")
                ),
                Set.of("content", "patch"),
                "1.0.0",
                "write_preview",
                "medium",
                true,
                true,
                false,
                8_000,
                ActionRetryPolicy.none(),
                ActionCompensationSchema.none(),
                Set.of("workspace")
        ));
        register(schema(
                "workspace_apply_patch",
                "Apply workspace patch",
                "Apply a user-confirmed file patch to the workspace.",
                "workspace",
                List.of(
                        ActionParameterSchema.required("path", "string", "Workspace-relative target file path."),
                        ActionParameterSchema.optional("content", "string", "Full replacement content to write.", null),
                        ActionParameterSchema.optional("patch", "string", "Unified diff patch to apply.", null),
                        ActionParameterSchema.optional("summary", "string", "Short human-readable change summary.", "")
                ),
                Set.of("content", "patch"),
                "1.0.0",
                "write",
                "high",
                true,
                false,
                false,
                8_000,
                ActionRetryPolicy.transientErrors(),
                new ActionCompensationSchema(true, "workspace_restore_file", "Restore the file from the snapshot captured before applying the patch."),
                Set.of("workspace")
        ));
        register(schema(
                "workspace_run_shell",
                "Run workspace shell command",
                "Run an allow-listed shell command in the workspace with a timeout.",
                "workspace",
                List.of(
                        ActionParameterSchema.required("command", "string", "Complete allow-listed command line to execute."),
                        ActionParameterSchema.optional("timeoutSeconds", "integer", "Maximum execution time in seconds.", 10)
                ),
                Set.of("command"),
                "1.0.0",
                "shell",
                "high",
                true,
                false,
                false,
                10_000,
                ActionRetryPolicy.transientErrors(),
                new ActionCompensationSchema(false, "", "Shell commands are not automatically compensable unless a concrete tool declares it."),
                Set.of("workspace", "shell")
        ));
        registerConfiguredTools(harnessProperties);
    }

    public Optional<ActionSchema> find(String action) {
        return Optional.ofNullable(schemas.get(action));
    }

    public Set<String> actions() {
        return Set.copyOf(schemas.keySet());
    }

    public List<ActionSchema> list() {
        return List.copyOf(schemas.values());
    }

    private void register(ActionSchema schema) {
        schemas.put(schema.action(), schema);
    }

    private void registerConfiguredTools(AgentHarnessProperties harnessProperties) {
        if (harnessProperties == null || harnessProperties.getTools().isEmpty()) {
            return;
        }
        harnessProperties.getTools().forEach((action, descriptor) -> {
            if (!StringUtils.hasText(action) || descriptor == null) {
                return;
            }
            register(new ActionSchema(
                    action,
                    StringUtils.hasText(descriptor.getName()) ? descriptor.getName() : action,
                    StringUtils.hasText(descriptor.getDescription()) ? descriptor.getDescription() : action,
                    descriptor.getRuntime(),
                    ActionParameterSchema.fromFields(descriptor.getRequiredFields(), descriptor.getOptionalFields()),
                    STANDARD_OUTPUT,
                    STANDARD_ERROR,
                    descriptor.getSensitiveFields(),
                    descriptor.getVersion(),
                    descriptor.getRiskLevel(),
                    descriptor.getCostLevel(),
                    descriptor.isTrustedOnly(),
                    descriptor.isIdempotent(),
                    descriptor.isParallelizable(),
                    descriptor.isEnabled(),
                    descriptor.getRolloutPercent(),
                    descriptor.getTimeoutMs(),
                    descriptor.isRetryable()
                            ? new ActionRetryPolicy(true, descriptor.getMaxAttempts(), descriptor.getBaseDelayMs(),
                            descriptor.getMaxDelayMs(), descriptor.getJitterRatio())
                            : ActionRetryPolicy.none(),
                    new ActionCompensationSchema(descriptor.isCompensable(), descriptor.getCompensationAction(),
                            descriptor.getCompensationDescription()),
                    descriptor.getDomains(),
                    Map.of("trustedOnly", descriptor.isTrustedOnly(), "riskLevel", descriptor.getRiskLevel())
            ));
        });
    }

    private ActionSchema schema(String action,
                                String name,
                                String description,
                                String runtime,
                                List<ActionParameterSchema> parameters,
                                Set<String> sensitiveFields,
                                String version,
                                String riskLevel,
                                String costLevel,
                                boolean trustedOnly,
                                boolean idempotent,
                                boolean parallelizable,
                                int timeoutMs,
                                ActionRetryPolicy retryPolicy,
                                ActionCompensationSchema compensationSchema,
                                Set<String> domains) {
        return new ActionSchema(
                action,
                name,
                description,
                runtime,
                parameters,
                STANDARD_OUTPUT,
                STANDARD_ERROR,
                sensitiveFields,
                version,
                riskLevel,
                costLevel,
                trustedOnly,
                idempotent,
                parallelizable,
                true,
                100,
                timeoutMs,
                retryPolicy,
                compensationSchema,
                domains,
                Map.of("trustedOnly", trustedOnly, "riskLevel", riskLevel)
        );
    }
}
