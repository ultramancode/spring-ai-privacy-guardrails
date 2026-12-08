package io.github.ultramancode.springai.privacy.security;

import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Tool authorization policy that gives each tool its own rule. A tool without a rule is denied. */
public final class ToolAuthorizationPolicy implements AuthorizationManager<ToolAuthorizationContext> {

    private final Map<String, AuthorizationManager<? super ToolAuthorizationContext>> rulesByToolName;

    private ToolAuthorizationPolicy(Map<String, AuthorizationManager<? super ToolAuthorizationContext>> rulesByToolName) {
        this.rulesByToolName = Map.copyOf(rulesByToolName);
    }

    /** Starts a policy with no rules. */
    public static Builder builder() {
        return new Builder();
    }

    /** Asks the rule of the tool in the context. Returns a denial when the tool has no rule. */
    @Override
    public AuthorizationResult authorize(
            Supplier<? extends Authentication> authentication, ToolAuthorizationContext context) {
        AuthorizationManager<? super ToolAuthorizationContext> rule =
                this.rulesByToolName.get(context.toolDefinition().name());
        if (rule == null) {
            return new AuthorizationDecision(false);
        }
        return rule.authorize(authentication, context);
    }

    /** Collects one rule per tool name. */
    public static final class Builder {

        private final Map<String, AuthorizationManager<? super ToolAuthorizationContext>> rulesByToolName =
                new LinkedHashMap<>();

        private Builder() {
        }

        /**
         * Adds the rule that decides who may see and call a tool.
         *
         * @param toolName tool name exactly as its tool definition declares it
         * @param rule rule evaluated for that tool in both authorization phases
         * @return this builder
         * @throws IllegalArgumentException if the tool name is blank or already has a rule
         */
        public Builder tool(String toolName, AuthorizationManager<? super ToolAuthorizationContext> rule) {
            if (toolName == null || toolName.isBlank()) {
                throw new IllegalArgumentException("toolName must not be blank");
            }
            Objects.requireNonNull(rule, "rule must not be null");
            if (this.rulesByToolName.putIfAbsent(toolName, rule) != null) {
                throw new IllegalArgumentException("Duplicate tool name '" + toolName + "'");
            }
            return this;
        }

        /** Creates the policy. Rules added to this builder afterwards do not change it. */
        public ToolAuthorizationPolicy build() {
            return new ToolAuthorizationPolicy(this.rulesByToolName);
        }
    }
}
