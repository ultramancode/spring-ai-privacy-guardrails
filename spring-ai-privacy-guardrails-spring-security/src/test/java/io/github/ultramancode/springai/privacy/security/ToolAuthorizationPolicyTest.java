package io.github.ultramancode.springai.privacy.security;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.Authentication;

import java.util.function.Supplier;

import static io.github.ultramancode.springai.privacy.security.ToolAuthorizationPhase.DEFINITION;
import static io.github.ultramancode.springai.privacy.security.ToolAuthorizationPhase.EXECUTION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolAuthorizationPolicyTest {

    @Test
    void appliesTheRuleOfEachTool() {
        ToolAuthorizationPolicy policy = ToolAuthorizationPolicy.builder()
            .tool("customerLookup", AuthorityAuthorizationManager.hasRole("CUSTOMER_SUPPORT"))
            .tool("faqSearch", AuthenticatedAuthorizationManager.authenticated())
            .build();
        Supplier<Authentication> support =
            () -> new TestingAuthenticationToken("support", "credentials", "ROLE_CUSTOMER_SUPPORT");
        Supplier<Authentication> employee =
            () -> new TestingAuthenticationToken("employee", "credentials", "ROLE_EMPLOYEE");

        assertThat(policy.authorize(support, toolContext("customerLookup", EXECUTION)).isGranted()).isTrue();
        assertThat(policy.authorize(employee, toolContext("customerLookup", EXECUTION)).isGranted()).isFalse();
        assertThat(policy.authorize(employee, toolContext("faqSearch", EXECUTION)).isGranted()).isTrue();
    }

    @Test
    void deniesAToolWithoutARule() {
        ToolAuthorizationPolicy policy = ToolAuthorizationPolicy.builder()
            .tool("customerLookup", AuthorityAuthorizationManager.hasRole("CUSTOMER_SUPPORT"))
            .build();
        ToolAuthorizationPolicy policyWithoutRules = ToolAuthorizationPolicy.builder().build();
        Supplier<Authentication> support =
            () -> new TestingAuthenticationToken("support", "credentials", "ROLE_CUSTOMER_SUPPORT");

        assertThat(policy.authorize(support, toolContext("customerLookup", EXECUTION)).isGranted()).isTrue();
        assertThat(policy.authorize(support, toolContext("deleteCustomer", EXECUTION)).isGranted()).isFalse();
        assertThat(policyWithoutRules.authorize(support, toolContext("customerLookup", EXECUTION)).isGranted())
            .isFalse();
    }

    @Test
    void passesTheAuthorizationPhaseToTheRule() {
        ToolAuthorizationPolicy policy = ToolAuthorizationPolicy.builder()
            .tool("refund", (authentication, context) -> new AuthorizationDecision(context.phase() == DEFINITION))
            .build();
        Supplier<Authentication> user = () -> new TestingAuthenticationToken("user", "credentials", "ROLE_USER");

        assertThat(policy.authorize(user, toolContext("refund", DEFINITION)).isGranted()).isTrue();
        assertThat(policy.authorize(user, toolContext("refund", EXECUTION)).isGranted()).isFalse();
    }

    @Test
    void returnsNoDecisionWhenTheRuleMakesNone() {
        ToolAuthorizationPolicy policy = ToolAuthorizationPolicy.builder()
            .tool("customerLookup", (authentication, context) -> null)
            .build();
        Supplier<Authentication> user = () -> new TestingAuthenticationToken("user", "credentials", "ROLE_USER");

        assertThat(policy.authorize(user, toolContext("customerLookup", EXECUTION))).isNull();
    }

    @Test
    void keepsABuiltPolicyUnchangedWhenTheBuilderGetsMoreRules() {
        ToolAuthorizationPolicy.Builder builder = ToolAuthorizationPolicy.builder();
        ToolAuthorizationPolicy builtBeforeTheRule = builder.build();
        builder.tool("customerLookup", AuthenticatedAuthorizationManager.authenticated());
        ToolAuthorizationPolicy builtAfterTheRule = builder.build();
        Supplier<Authentication> user = () -> new TestingAuthenticationToken("user", "credentials", "ROLE_USER");

        assertThat(builtBeforeTheRule.authorize(user, toolContext("customerLookup", EXECUTION)).isGranted())
            .isFalse();
        assertThat(builtAfterTheRule.authorize(user, toolContext("customerLookup", EXECUTION)).isGranted())
            .isTrue();
    }

    @Test
    void rejectsInvalidRules() {
        ToolAuthorizationPolicy.Builder builder = ToolAuthorizationPolicy.builder()
            .tool("customerLookup", AuthenticatedAuthorizationManager.authenticated());

        assertThatThrownBy(() -> builder.tool("customerLookup", AuthenticatedAuthorizationManager.authenticated()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Duplicate tool name 'customerLookup'");
        assertThatThrownBy(() -> builder.tool(" ", AuthenticatedAuthorizationManager.authenticated()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("toolName must not be blank");
        assertThatThrownBy(() -> builder.tool("faqSearch", null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("rule must not be null");
    }

    /** Only the tool name and the phase matter to these tests. The other fields are required fillers. */
    private static ToolAuthorizationContext toolContext(String toolName, ToolAuthorizationPhase phase) {
        ToolDefinition toolDefinition = ToolDefinition.builder()
            .name(toolName)
            .description("Synthetic authorization test tool")
            .inputSchema("{\"type\":\"object\"}")
            .build();
        return new ToolAuthorizationContext(toolDefinition, phase);
    }
}
