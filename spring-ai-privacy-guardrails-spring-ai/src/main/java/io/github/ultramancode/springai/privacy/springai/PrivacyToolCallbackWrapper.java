package io.github.ultramancode.springai.privacy.springai;

import io.github.ultramancode.springai.privacy.core.PrivacyContextHandle;
import io.github.ultramancode.springai.privacy.core.PrivacyFailureCode;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import io.github.ultramancode.springai.privacy.core.PrivacyPhase;
import io.github.ultramancode.springai.privacy.core.PrivacyService;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.util.Objects;

/**
 * Protects tool arguments, results, and {@link ToolExecutionException} messages.
 * Restores original values in arguments only for entity types allowed by the policy.
 * Tool definitions and metadata are captured when the wrapper is created.
 * Accessor failures propagate unchanged. Null definitions or metadata become
 * typed guardrail failures.
 */
final class PrivacyToolCallbackWrapper implements ToolCallback {

    private final ToolCallback delegate;
    private final ToolDefinition toolDefinition;
    private final ToolMetadata toolMetadata;
    private final PrivacyService privacyService;
    private final ToolDisclosurePolicy disclosurePolicy;
    private final PrivacyEnforcementNotifier enforcementNotifier;
    private final PrivacyToolCallbackFactory.Provenance factoryProvenance;

    PrivacyToolCallbackWrapper(
            ToolCallback delegate,
            PrivacyService privacyService,
            ToolDisclosurePolicy disclosurePolicy,
            PrivacyEnforcementNotifier enforcementNotifier,
            PrivacyToolCallbackFactory.Provenance factoryProvenance
    ) {
        this.delegate = delegate;
        this.privacyService = privacyService;
        this.disclosurePolicy = disclosurePolicy;
        this.enforcementNotifier = Objects.requireNonNull(
                enforcementNotifier,
                "enforcementNotifier must not be null"
        );
        this.factoryProvenance = Objects.requireNonNull(
                factoryProvenance,
                "factoryProvenance must not be null"
        );
        this.toolDefinition = readToolDefinition(delegate);
        this.toolMetadata = readToolMetadata(delegate);
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return this.toolDefinition;
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return this.toolMetadata;
    }

    boolean usesSamePrivacyService(PrivacyService expectedPrivacyService) {
        return this.privacyService == expectedPrivacyService;
    }

    boolean hasFactoryProvenance(PrivacyToolCallbackFactory.Provenance expectedFactoryProvenance) {
        return this.factoryProvenance == expectedFactoryProvenance;
    }

    @Override
    public String call(String toolInput) {
        throw new PrivacyGuardrailException(
                PrivacyFailureCode.TOOL_CONTEXT_MISSING,
                PrivacyPhase.TOOL_INPUT,
                "PrivacyToolCallbackWrapper requires an active privacy session ToolContext"
        );
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        return callDelegate(toolInput, toolContext);
    }

    private String callDelegate(String toolInput, ToolContext toolContext) {
        Objects.requireNonNull(toolInput, "toolInput must not be null");
        PrivacyContextHandle handle = requireActiveHandle(toolContext);
        AllowedEntityTypes allowedEntityTypes = getAllowedEntityTypes();
        PrivacyJsonPayloadTransformer.DisclosureResult inputResult = transformInput(
                handle,
                toolInput,
                allowedEntityTypes
        );
        String cleanInput = inputResult.payload();
        ToolContext delegateContext = withoutInternalPrivacyContext(toolContext);
        this.enforcementNotifier.notify(
                PrivacyEnforcementBoundary.TOOL_INPUT,
                inputResult.disclosed()
                        ? PrivacyEnforcementOutcome.DISCLOSED
                        : PrivacyEnforcementOutcome.PROTECTED
        );
        String delegateResult;
        try {
            delegateResult = this.delegate.call(cleanInput, delegateContext);
        } catch (ToolExecutionException ex) {
            throw protectMessage(handle, ex);
        }
        if (delegateResult == null) {
            throw new ToolExecutionException(
                    this.toolDefinition,
                    new PrivacyGuardrailException(
                            PrivacyFailureCode.TOOL_EXECUTION_FAILED,
                            PrivacyPhase.TOOL_EXECUTION,
                            "Tool execution failed"
                    )
            );
        }
        String protectedResult = tokenizeResult(handle, delegateResult);
        this.enforcementNotifier.notify(
                PrivacyEnforcementBoundary.TOOL_RESULT,
                PrivacyEnforcementOutcome.PROTECTED
        );
        return protectedResult;
    }

    private AllowedEntityTypes getAllowedEntityTypes() {
        AllowedEntityTypes allowedEntityTypes = this.disclosurePolicy.getAllowedEntityTypes(this.toolDefinition);
        if (allowedEntityTypes == null) {
            throw new PrivacyGuardrailException(
                    PrivacyFailureCode.TOOL_POLICY_FAILED,
                    PrivacyPhase.TOOL_INPUT,
                    "Tool disclosure policy returned null"
            );
        }
        return allowedEntityTypes;
    }

    private PrivacyJsonPayloadTransformer.DisclosureResult transformInput(
            PrivacyContextHandle handle,
            String toolInput,
            AllowedEntityTypes allowedEntityTypes
    ) {
        return PrivacyJsonPayloadTransformer.discloseWithOutcome(
                this.privacyService,
                handle,
                toolInput,
                allowedEntityTypes.entityTypes(),
                PrivacyPhase.TOOL_INPUT,
                true
        );
    }

    private String tokenizeResult(PrivacyContextHandle handle, String toolResult) {
        return PrivacyJsonPayloadTransformer.tokenize(
                this.privacyService,
                handle,
                toolResult,
                PrivacyPhase.TOOL_OUTPUT,
                false
        );
    }

    /** Spring AI can use the message as the tool result, so it needs the same protection. */
    private ToolExecutionException protectMessage(PrivacyContextHandle handle, ToolExecutionException failure) {
        String message = failure.getMessage();
        if (message == null) {
            return failure;
        }
        String protectedMessage = tokenizeResult(handle, message);
        return protectedMessage.equals(message)
                ? failure
                : new ProtectedToolExecutionException(failure, protectedMessage);
    }

    private PrivacyContextHandle requireActiveHandle(ToolContext toolContext) {
        if (toolContext == null) {
            throw new PrivacyGuardrailException(
                    PrivacyFailureCode.TOOL_CONTEXT_MISSING,
                    PrivacyPhase.TOOL_INPUT,
                    "PrivacyToolCallbackWrapper requires an active privacy session ToolContext"
            );
        }
        PrivacyContextHandle handle = PrivacyRequestContextSupport.findHandle(toolContext.getContext())
                .orElseThrow(() -> new PrivacyGuardrailException(
                        PrivacyFailureCode.TOOL_CONTEXT_MISSING,
                        PrivacyPhase.TOOL_INPUT,
                        "PrivacyToolCallbackWrapper requires an active privacy session ToolContext"
                ));
        if (!this.privacyService.isSessionActive(handle)) {
            throw new PrivacyGuardrailException(
                    PrivacyFailureCode.CONTEXT_NOT_ACTIVE,
                    PrivacyPhase.SESSION,
                    "Privacy context is unknown or already closed"
            );
        }
        return handle;
    }

    private ToolContext withoutInternalPrivacyContext(ToolContext toolContext) {
        return new ToolContext(PrivacyRequestContextSupport.withoutInternalPrivacyContext(toolContext.getContext()));
    }

    private static ToolDefinition readToolDefinition(ToolCallback delegate) {
        ToolDefinition definition = delegate.getToolDefinition();
        if (definition == null) {
            throw toolContractViolation(
                    PrivacyFailureCode.TOOL_DEFINITION_UNAVAILABLE,
                    "Tool callback returned no definition"
            );
        }
        String name = definition.name();
        String description = definition.description();
        String inputSchema = definition.inputSchema();
        if (name == null || description == null || inputSchema == null) {
            throw toolContractViolation(
                    PrivacyFailureCode.TOOL_DEFINITION_UNAVAILABLE,
                    "Tool callback returned an incomplete definition"
            );
        }
        return new DefaultToolDefinition(name, description, inputSchema);
    }

    private static ToolMetadata readToolMetadata(ToolCallback delegate) {
        ToolMetadata metadata = delegate.getToolMetadata();
        if (metadata == null) {
            throw toolContractViolation(
                    PrivacyFailureCode.TOOL_METADATA_UNAVAILABLE,
                    "Tool callback returned no metadata"
            );
        }
        return ToolMetadata.builder()
                .returnDirect(metadata.returnDirect())
                .build();
    }

    private static PrivacyGuardrailException toolContractViolation(
            PrivacyFailureCode failureCode,
            String safeMessage
    ) {
        return new PrivacyGuardrailException(failureCode, PrivacyPhase.TOOL_INPUT, safeMessage);
    }

    /** Keeps the cause of the original exception, whose message may contain PII. */
    private static final class ProtectedToolExecutionException extends ToolExecutionException {

        private final String protectedMessage;

        private ProtectedToolExecutionException(ToolExecutionException failure, String protectedMessage) {
            super(failure.getToolDefinition(), failure.getCause());
            this.protectedMessage = protectedMessage;
        }

        @Override
        public String getMessage() {
            return this.protectedMessage;
        }
    }
}
