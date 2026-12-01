package io.github.ultramancode.springai.privacy.springai;

import io.github.ultramancode.springai.privacy.core.PrivacyContextHandle;
import io.github.ultramancode.springai.privacy.core.PrivacyFailureCode;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import io.github.ultramancode.springai.privacy.core.PrivacyPhase;
import io.github.ultramancode.springai.privacy.core.PrivacyService;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import reactor.core.publisher.Flux;

import java.util.Objects;
import java.util.Set;

/**
 * Validates model responses that pass through this advisor before tool execution.
 * {@link PrivacyChatClientConfigurer} registers it immediately after the tool advisor
 * in request order, with the response-inspection limits configured on its builder.
 * Recognized Tool Search calls have their arguments tokenized after validation,
 * without restoring original values.
 */
public final class PrivacyToolCallValidationAdvisor implements CallAdvisor, StreamAdvisor {

    /** Default request order immediately after the tool-calling advisor. */
    public static final int DEFAULT_ORDER = ToolCallingAdvisor.DEFAULT_ORDER + 1;

    private final PrivacyService privacyService;
    private final PrivacyToolControlValidator toolControlValidator;
    private final PrivacyToolSearchArgumentProtector toolSearchArgumentProtector;
    private final PrivacyResponseInspectionLimits responseInspectionLimits;
    private final int order;

    /** Uses default response-inspection limits at {@link #DEFAULT_ORDER}. */
    PrivacyToolCallValidationAdvisor(PrivacyService privacyService) {
        this(privacyService, PrivacyResponseInspectionLimits.defaults(), DEFAULT_ORDER);
    }

    /** Uses default response-inspection limits at the supplied order. */
    PrivacyToolCallValidationAdvisor(PrivacyService privacyService, int order) {
        this(privacyService, PrivacyResponseInspectionLimits.defaults(), order);
    }

    /**
     * Uses the supplied limits for responses that can reach Spring AI tool execution.
     * Calls without registered tools are not subject to these limits.
     */
    PrivacyToolCallValidationAdvisor(
            PrivacyService privacyService,
            PrivacyResponseInspectionLimits responseInspectionLimits
    ) {
        this(privacyService, responseInspectionLimits, DEFAULT_ORDER);
    }

    /** Uses the supplied limits and order. */
    PrivacyToolCallValidationAdvisor(
            PrivacyService privacyService,
            PrivacyResponseInspectionLimits responseInspectionLimits,
            int order
    ) {
        this.privacyService = Objects.requireNonNull(privacyService, "privacyService must not be null");
        this.responseInspectionLimits = Objects.requireNonNull(
                responseInspectionLimits,
                "responseInspectionLimits must not be null"
        );
        this.order = order;
        this.toolControlValidator = new PrivacyToolControlValidator();
        this.toolSearchArgumentProtector = new PrivacyToolSearchArgumentProtector(privacyService);
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        PrivacyContextHandle handle = requireActiveHandle(request);
        boolean toolExecutionPossible = hasRegisteredTools(request);
        Set<String> toolSearchToolNames = PrivacyToolSearchArgumentProtector.toolSearchToolNames(request);
        ChatClientResponse response = chain.nextCall(request);
        if (toolExecutionPossible) {
            new PrivacyResponseInspectionGuard(this.responseInspectionLimits, PrivacyPhase.TOOL_INPUT, true)
                    .accept(response);
        }
        return validateAndProtectResponse(handle, response, toolSearchToolNames);
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        PrivacyContextHandle handle = requireActiveHandle(request);
        boolean toolExecutionPossible = hasRegisteredTools(request);
        Set<String> toolSearchToolNames = PrivacyToolSearchArgumentProtector.toolSearchToolNames(request);
        Flux<ChatClientResponse> responses = chain.nextStream(request);
        if (!toolExecutionPossible) {
            return responses.map(response -> validateAndProtectResponse(handle, response, toolSearchToolNames));
        }
        return Flux.defer(() -> {
            PrivacyResponseInspectionGuard guard = new PrivacyResponseInspectionGuard(
                    this.responseInspectionLimits,
                    PrivacyPhase.TOOL_INPUT,
                    true
            );
            return responses
                    .timeout(this.responseInspectionLimits.streamIdleTimeout(), Flux.error(streamTimeout()))
                    .map(response -> {
                        guard.accept(response);
                        return validateAndProtectResponse(handle, response, toolSearchToolNames);
                    });
        });
    }

    private boolean hasRegisteredTools(ChatClientRequest request) {
        return !PrivacyToolContextAdvisor.requirePrivacyWrappedToolNames(
                request,
                this.privacyService,
                null
        ).isEmpty();
    }

    @Override
    public String getName() {
        return "PrivacyToolCallValidationAdvisor";
    }

    @Override
    public int getOrder() {
        return this.order;
    }

    private ChatClientResponse validateAndProtectResponse(
            PrivacyContextHandle expectedHandle,
            ChatClientResponse response,
            Set<String> toolSearchToolNames
    ) {
        Objects.requireNonNull(response, "response must not be null");
        PrivacyContextHandle responseHandle = PrivacyRequestContextSupport.findHandle(response.context())
                .orElseThrow(() -> missingValidatedContext());
        if (responseHandle != expectedHandle || !this.privacyService.isSessionActive(responseHandle)) {
            throw missingValidatedContext();
        }
        Set<String> registeredToolNames = PrivacyToolExecutionContextSupport.requireRegisteredToolNames(response);
        this.toolControlValidator.validateResponseToolCalls(
                response,
                registeredToolNames
        );
        return this.toolSearchArgumentProtector.protect(responseHandle, response, toolSearchToolNames);
    }

    private PrivacyContextHandle requireActiveHandle(ChatClientRequest request) {
        PrivacyRequestContextSupport.requireLifecycle(request, "PrivacyToolCallValidationAdvisor");
        PrivacyContextHandle handle = PrivacyRequestContextSupport.findHandle(request)
                .orElseThrow(this::missingValidatedContext);
        if (!this.privacyService.isSessionActive(handle)) {
            throw missingValidatedContext();
        }
        return handle;
    }

    private PrivacyGuardrailException missingValidatedContext() {
        return new PrivacyGuardrailException(
                PrivacyFailureCode.CONTEXT_REQUIRED,
                PrivacyPhase.TOOL_INPUT,
                "Tool execution response is missing validated privacy metadata"
        );
    }

    private PrivacyGuardrailException streamTimeout() {
        return new PrivacyGuardrailException(
                PrivacyFailureCode.STREAM_TIMEOUT,
                PrivacyPhase.TOOL_INPUT,
                "Streaming model response exceeded the configured privacy idle timeout"
        );
    }
}
