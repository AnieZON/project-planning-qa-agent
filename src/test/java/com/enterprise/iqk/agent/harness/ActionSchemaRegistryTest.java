package com.enterprise.iqk.agent.harness;

import com.enterprise.iqk.config.properties.AgentHarnessProperties;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ActionSchemaRegistryTest {
    @Test
    void registersConfiguredToolDescriptors() {
        AgentHarnessProperties properties = new AgentHarnessProperties();
        AgentHarnessProperties.ToolDescriptor descriptor = new AgentHarnessProperties.ToolDescriptor();
        descriptor.setName("Search ticket system");
        descriptor.setDescription("Search support tickets by customer email.");
        descriptor.setRuntime("mcp");
        descriptor.setRequiredFields(Set.of("customerEmail"));
        descriptor.setOptionalFields(Set.of("createdAfter"));
        descriptor.setTrustedOnly(true);
        descriptor.setRiskLevel("external");
        properties.getTools().put("search_ticket_system", descriptor);

        ActionSchemaRegistry registry = new ActionSchemaRegistry(properties);

        ActionSchema schema = registry.find("search_ticket_system").orElseThrow();
        assertThat(schema.runtime()).isEqualTo("mcp");
        assertThat(schema.requiredFields()).containsExactly("customerEmail");
        assertThat(schema.optionalFields()).containsExactly("createdAfter");
        assertThat(schema.trustedOnly()).isTrue();
        assertThat(schema.parameters()).extracting(ActionParameterSchema::name)
                .containsExactly("customerEmail", "createdAfter");
    }
}
