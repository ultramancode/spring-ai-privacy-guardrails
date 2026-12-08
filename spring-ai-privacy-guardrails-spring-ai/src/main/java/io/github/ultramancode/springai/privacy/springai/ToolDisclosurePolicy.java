package io.github.ultramancode.springai.privacy.springai;

import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Decides which canonical entity types a wrapped tool may receive as original values. */
@FunctionalInterface
public interface ToolDisclosurePolicy {

    /**
     * Returns the entity types a tool may receive as original values.
     *
     * @param toolDefinition definition of the tool to evaluate
     * @return non-null allowed entity types. Use {@link AllowedEntityTypes#none()} to disclose no original values
     */
    AllowedEntityTypes getAllowedEntityTypes(ToolDefinition toolDefinition);

    /**
     * Returns a policy that discloses no original values to any tool.
     *
     * @return reusable default-deny policy
     */
    static ToolDisclosurePolicy denyAll() {
        return toolDefinition -> AllowedEntityTypes.none();
    }

    /**
     * Starts a policy that lists the entity types each tool may receive as original values.
     * A tool that is not listed receives no original values.
     *
     * @return builder with no tools
     */
    static Builder builder() {
        return new Builder();
    }

    /** Collects the entity types each tool may receive as original values. */
    final class Builder {

        private final Map<String, AllowedEntityTypes> allowedEntityTypesByToolName = new LinkedHashMap<>();

        private Builder() {
        }

        /**
         * Lets a tool receive original values of the given entity types.
         * To allow several entity types, list them all in one call, such as
         * {@code tool("sendEmail", "EMAIL_ADDRESS", "PERSON")}. A tool cannot be added twice.
         *
         * @param toolName tool name exactly as its tool definition declares it, matched case-sensitively
         * @param entityTypes entity types the tool may receive as original values
         * @return this builder
         * @throws IllegalArgumentException if the tool name is blank, contains whitespace or was already added,
         *         or if the entity types are empty, invalid or repeated
         */
        public Builder tool(String toolName, String... entityTypes) {
            String validatedToolName = requireValidToolName(toolName);
            Objects.requireNonNull(entityTypes, "entityTypes must not be null");
            AllowedEntityTypes allowedEntityTypes = AllowedEntityTypes.of(Arrays.asList(entityTypes));
            if (allowedEntityTypes.entityTypes().isEmpty()) {
                throw new IllegalArgumentException("entityTypes must not be empty");
            }
            if (this.allowedEntityTypesByToolName.putIfAbsent(validatedToolName, allowedEntityTypes) != null) {
                throw new IllegalArgumentException("Duplicate tool name '" + validatedToolName + "'");
            }
            return this;
        }

        /** Creates the policy. Tools added to this builder afterwards do not change it. */
        public ToolDisclosurePolicy build() {
            Map<String, AllowedEntityTypes> allowedEntityTypesByToolName =
                    Map.copyOf(this.allowedEntityTypesByToolName);
            return toolDefinition -> {
                if (toolDefinition == null) {
                    return AllowedEntityTypes.none();
                }

                return allowedEntityTypesByToolName.getOrDefault(toolDefinition.name(), AllowedEntityTypes.none());
            };
        }
    }

    private static String requireValidToolName(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            throw new IllegalArgumentException("toolName must not be blank");
        }
        if (toolName.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("toolName must not contain whitespace");
        }
        return toolName;
    }
}
