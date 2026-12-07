package io.github.ultramancode.springai.privacy.chatclient;

import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PiiSpan;
import io.github.ultramancode.springai.privacy.core.PrivacyService;
import io.github.ultramancode.springai.privacy.inspection.core.ContentInspector;
import io.github.ultramancode.springai.privacy.inspection.core.ContentSegment;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionRequest;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionResult;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionService;
import io.github.ultramancode.springai.privacy.security.SpringSecurityToolBoundary;
import io.github.ultramancode.springai.privacy.security.ToolAuthorizationChatClientFactory;
import io.github.ultramancode.springai.privacy.springai.ToolDisclosurePolicy;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.ObservationView;
import io.micrometer.observation.contextpropagation.ObservationThreadLocalAccessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.context.SecurityContextHolder;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An application finds the request of each guardrail callback through the current observation,
 * without Reactor's automatic context propagation.
 */
class GuardrailsCallbackObservationTest {
    private static final String REQUEST = "application.request";

    private final ObservationRegistry registry = ObservationRegistry.create();
    private final List<Callback> callbacks = new CopyOnWriteArrayList<>();

    GuardrailsCallbackObservationTest() {
        registry.observationConfig().observationHandler(context -> true);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    // The model request boundary prepares streamed requests on a worker thread only with inspection.
    @ParameterizedTest(name = "streaming={0}, inspection={1}")
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void everyCallbackRunsUnderTheApplicationRequest(boolean streaming, boolean inspection) {
        // Spring AI 2.0.0 starts blocking tool-call observations without a parent.
        // Fixed in Spring AI 2.0.1 by spring-projects/spring-ai#6475.
        Assumptions.assumeFalse(!streaming
            && "2.0.0".equals(ToolCallingManager.class.getPackage().getImplementationVersion()));
        ChatClient client = chatClient(inspection);
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated("operator", "unused", List.of()));
        Observation request = Observation.createNotStarted(REQUEST, registry);

        if (streaming) {
            request.start();
            try {
                client.prompt().user("Alice").stream().content()
                    .contextWrite(context -> context.put(ObservationThreadLocalAccessor.KEY, request))
                    .collectList().block(Duration.ofSeconds(10));
            } finally {
                request.stop();
            }
        } else {
            request.observe(() -> client.prompt().user("Alice").call().content());
        }

        List<String> expectedCallbacks = new ArrayList<>(List.of(
            "privacy MODEL", "privacy TOOL_INPUT", "privacy TOOL_RESULT", "privacy APPLICATION_OUTPUT",
            "authorization DEFINITION", "authorization EXECUTION", "tool"));
        if (inspection) {
            expectedCallbacks.addAll(List.of("inspection MODEL_REQUEST", "inspection FINAL_OUTPUT"));
        }
        assertThat(callbacks).extracting(Callback::name).containsAll(expectedCallbacks);
        assertThat(callbacks).allSatisfy(callback ->
            assertThat(callback.underRequest()).as(callback.name()).isTrue());
    }

    private ChatClient chatClient(boolean inspection) {
        SpringSecurityToolBoundary toolBoundary = SpringSecurityToolBoundary.builder(
            ToolCallingManager.builder().observationRegistry(registry).build(), (authentication, context) -> {
                record("authorization " + context.phase());
                return new AuthorizationDecision(true);
            }).build();
        GuardrailsChatClientFactory factory = GuardrailsChatClientFactory.builder()
            .privacyService(privacyService())
            .privacyObserver(event -> record("privacy " + event.boundary()))
            .inputInspectionService(inspectionService())
            .outputInspectionService(inspectionService())
            .inspectionObserver((report, execution) -> record("inspection " + execution.phase()))
            .toolAuthorization(ToolAuthorizationChatClientFactory.builder()
                .toolAuthorizationBoundary(toolBoundary).build()::prepareToolAuthorization)
            .observationRegistry(registry)
            .build();
        GuardrailsPolicy.Builder policy = GuardrailsPolicy.builder()
            .privacy(privacy -> privacy
                .toolDisclosurePolicy(ToolDisclosurePolicy.allowEntityTypesByToolName(Map.of("lookup", List.of("PERSON"))))
                .outputProtection().redact())
            .toolAuthorization(true);
        if (inspection) {
            policy.inspection(inspectionPolicy -> inspectionPolicy.finalOutputInspectionEnabled(true));
        }
        return factory.builder(new LookupModel(), policy.build()).defaultTools(lookupTool()).build();
    }

    private void record(String name) {
        callbacks.add(new Callback(name, isUnderRequest(registry.getCurrentObservation())));
    }

    private static boolean isUnderRequest(Observation current) {
        ObservationView view = current;
        while (view != null) {
            if (REQUEST.equals(view.getContextView().getName())) {
                return true;
            }
            view = view.getContextView().getParentObservation();
        }
        return false;
    }

    private static PrivacyService privacyService() {
        return new PrivacyService(List.of((text, options, limits) -> {
            int start = text.indexOf("Alice");
            if (start < 0) return List.of();
            return List.of(new PiiSpan("PERSON", start, start + 5, 1.0));
        }), PiiAnalysisOptions.defaults());
    }

    private static InspectionService inspectionService() {
        return new InspectionService(List.of(new ContentInspector() {
            public String inspectorId() { return "allow-all"; }
            public boolean requiresPrivacyProcessedContent() { return false; }
            public InspectionResult inspect(InspectionRequest request) {
                return InspectionResult.completed(request.segments().stream()
                    .map(ContentSegment::id).collect(Collectors.toSet()), List.of());
            }
        }));
    }

    private ToolCallback lookupTool() {
        return new ToolCallback() {
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder().name("lookup").description("Look up a person")
                    .inputSchema("{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}}}").build();
            }
            public ToolMetadata getToolMetadata() {
                return ToolMetadata.builder().build();
            }
            public String call(String toolInput) {
                record("tool");
                return "Alice";
            }
        };
    }

    private record Callback(String name, boolean underRequest) {
    }

    /** Calls the tool first, then answers once the tool result is in the conversation. */
    private static final class LookupModel implements ChatModel {
        @Override
        public ToolCallingChatOptions getOptions() {
            return ToolCallingChatOptions.builder().build();
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            if (prompt.getInstructions().stream().anyMatch(ToolResponseMessage.class::isInstance)) {
                return new ChatResponse(List.of(new Generation(new AssistantMessage("Alice"))));
            }
            String arguments = "{\"value\":\"" + prompt.getUserMessage().getText() + "\"}";
            AssistantMessage toolCall = AssistantMessage.builder().content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "lookup", arguments))).build();
            return new ChatResponse(List.of(new Generation(toolCall)));
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.defer(() -> Flux.just(call(prompt)));
        }
    }
}
