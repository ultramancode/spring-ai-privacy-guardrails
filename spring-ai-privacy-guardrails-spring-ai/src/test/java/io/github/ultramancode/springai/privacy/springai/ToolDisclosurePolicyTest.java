package io.github.ultramancode.springai.privacy.springai;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.definition.ToolDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolDisclosurePolicyTest {

    @Test
    void disclosesTheEntityTypesOfEachTool() {
        ToolDisclosurePolicy policy = ToolDisclosurePolicy.builder()
                .tool("customerLookup", "CUSTOMER_ID")
                .tool("sendEmail", "EMAIL_ADDRESS", "PERSON")
                .build();

        assertThat(policy.getAllowedEntityTypes(toolDefinition("customerLookup")).entityTypes())
                .containsExactly("CUSTOMER_ID");
        assertThat(policy.getAllowedEntityTypes(toolDefinition("sendEmail")).entityTypes())
                .containsExactlyInAnyOrder("EMAIL_ADDRESS", "PERSON");
    }

    @Test
    void disclosesNothingToAToolThatWasNotAdded() {
        ToolDisclosurePolicy policy = ToolDisclosurePolicy.builder()
                .tool("customerLookup", "CUSTOMER_ID")
                .build();
        ToolDisclosurePolicy policyWithoutTools = ToolDisclosurePolicy.builder().build();

        assertThat(policy.getAllowedEntityTypes(toolDefinition("customerLookup")).entityTypes())
                .containsExactly("CUSTOMER_ID");
        assertThat(policy.getAllowedEntityTypes(toolDefinition("deleteCustomer")).entityTypes()).isEmpty();
        assertThat(policy.getAllowedEntityTypes(toolDefinition("CustomerLookup")).entityTypes()).isEmpty();
        assertThat(policy.getAllowedEntityTypes(null).entityTypes()).isEmpty();
        assertThat(policyWithoutTools.getAllowedEntityTypes(toolDefinition("customerLookup")).entityTypes())
                .isEmpty();
    }

    @Test
    void matchesAToolNameThatContainsWhitespace() {
        ToolDisclosurePolicy policy = ToolDisclosurePolicy.builder()
                .tool("Browse graph", "PERSON")
                .build();

        assertThat(policy.getAllowedEntityTypes(toolDefinition("Browse graph")).entityTypes())
                .containsExactly("PERSON");
        assertThat(policy.getAllowedEntityTypes(toolDefinition("Browsegraph")).entityTypes()).isEmpty();
    }

    @Test
    void keepsABuiltPolicyUnchangedWhenTheBuilderGetsMoreTools() {
        ToolDisclosurePolicy.Builder builder = ToolDisclosurePolicy.builder();
        ToolDisclosurePolicy builtBeforeTheTool = builder.build();
        builder.tool("customerLookup", "CUSTOMER_ID");
        ToolDisclosurePolicy builtAfterTheTool = builder.build();

        assertThat(builtBeforeTheTool.getAllowedEntityTypes(toolDefinition("customerLookup")).entityTypes())
                .isEmpty();
        assertThat(builtAfterTheTool.getAllowedEntityTypes(toolDefinition("customerLookup")).entityTypes())
                .containsExactly("CUSTOMER_ID");
    }

    @Test
    void rejectsInvalidTools() {
        ToolDisclosurePolicy.Builder builder = ToolDisclosurePolicy.builder()
                .tool("customerLookup", "CUSTOMER_ID");

        assertThatThrownBy(() -> builder.tool("customerLookup", "EMAIL_ADDRESS"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Duplicate tool name 'customerLookup'");
        assertThatThrownBy(() -> builder.tool(" ", "EMAIL_ADDRESS"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("toolName must not be blank");
        assertThatThrownBy(() -> builder.tool("sendEmail"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("entityTypes must not be empty");
        assertThatThrownBy(() -> builder.tool("sendEmail", "EMAIL_ADDRESS", "EMAIL_ADDRESS"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("entityTypes contain duplicates");
        assertThatThrownBy(() -> builder.tool("sendEmail", "email"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("entityType must use uppercase ASCII letters and digits");

        ToolDisclosurePolicy policy = builder.build();
        assertThat(policy.getAllowedEntityTypes(toolDefinition("customerLookup")).entityTypes())
                .containsExactly("CUSTOMER_ID");
        assertThat(policy.getAllowedEntityTypes(toolDefinition("sendEmail")).entityTypes()).isEmpty();
    }

    /** Only the tool name matters to these tests. The other fields are required fillers. */
    private static ToolDefinition toolDefinition(String toolName) {
        return ToolDefinition.builder()
                .name(toolName)
                .description("Test tool")
                .inputSchema("{\"type\":\"object\"}")
                .build();
    }
}
