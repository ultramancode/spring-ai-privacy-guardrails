package io.github.ultramancode.springai.privacy.springai;

import io.github.ultramancode.springai.privacy.core.OpaquePiiTokenFormat;
import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import io.github.ultramancode.springai.privacy.core.PrivacyService;
import io.github.ultramancode.springai.privacy.core.PrivacySession;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.ai.tool.observation.ToolCallingObservationContext;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PrivacyToolExceptionIntegrationTest {

    private static final String PERSON_TOKEN = OpaquePiiTokenFormat.patternForEntityType("PERSON").pattern();
    private static final ToolDefinition LOOKUP = ToolDefinition.builder()
            .name("lookup")
            .description("Looks up a customer")
            .inputSchema("{}")
            .build();

    private final PrivacyService service = TestPrivacyServices.privacyService();
    private final ToolCallingModel model = new ToolCallingModel();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void modelReceivesTheExceptionMessageWithTokens(boolean streaming) {
        ToolCallback tool = tool(false, () -> {
            throw new ToolExecutionException(LOOKUP, new IllegalStateException("Lookup failed for Alice"));
        });
        ChatClient client = client(this.service, DefaultToolCallingManager.builder().build(), tool);

        assertThat(ask(client, streaming)).isEqualTo("Done");

        assertThat(this.model.toolResults).singleElement().asString()
                .matches("Lookup failed for " + PERSON_TOKEN);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void returnDirectSendsTheExceptionMessageWithTokensToTheApplication(boolean streaming) {
        ToolCallback tool = tool(true, () -> {
            throw new ToolExecutionException(LOOKUP, new IllegalStateException("Lookup failed for Alice"));
        });
        ChatClient client = client(this.service, DefaultToolCallingManager.builder().build(), tool);

        assertThat(ask(client, streaming)).matches("Lookup failed for " + PERSON_TOKEN);
        assertThat(this.model.calls).isEqualTo(1);
    }

    @Test
    void customExceptionProcessorReceivesTheProtectedMessageAndTheOriginalCause() {
        IllegalStateException cause = new IllegalStateException("Lookup failed for Alice");
        ToolCallback tool = tool(true, () -> {
            throw new ToolExecutionException(LOOKUP, cause);
        });
        AtomicReference<ToolExecutionException> received = new AtomicReference<>();
        ToolCallingManager manager = DefaultToolCallingManager.builder()
                .toolExecutionExceptionProcessor(exception -> {
                    received.set(exception);
                    return "Sorry. " + exception.getMessage();
                })
                .build();

        assertThat(ask(client(this.service, manager, tool), false))
                .matches("Sorry\\. Lookup failed for " + PERSON_TOKEN);
        assertThat(received.get().getCause()).isSameAs(cause);
        assertThat(received.get().getToolDefinition()).isEqualTo(LOOKUP);
    }

    @Test
    void toolObservationRecordsTheExceptionMessageWithTokens() {
        AtomicReference<String> observedResult = new AtomicReference<>();
        ObservationRegistry registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(new ObservationHandler<ToolCallingObservationContext>() {
            @Override
            public boolean supportsContext(Observation.Context context) {
                return context instanceof ToolCallingObservationContext;
            }

            @Override
            public void onStop(ToolCallingObservationContext context) {
                observedResult.set(context.getToolCallResult());
            }
        });
        ToolCallback tool = tool(false, () -> {
            throw new ToolExecutionException(LOOKUP, new IllegalStateException("Lookup failed for Alice"));
        });
        ToolCallingManager manager = DefaultToolCallingManager.builder().observationRegistry(registry).build();

        ask(client(this.service, manager, tool), false);

        assertThat(observedResult.get()).matches("Lookup failed for " + PERSON_TOKEN);
    }

    @Test
    void mcpErrorMessageIsProtected() {
        McpSyncClient mcpClient = mock(McpSyncClient.class);
        when(mcpClient.callTool(any())).thenReturn(McpSchema.CallToolResult.builder()
                .addTextContent("Lookup failed for Alice")
                .isError(true)
                .build());
        McpSchema.Tool mcpTool = mock(McpSchema.Tool.class);
        when(mcpTool.name()).thenReturn("lookup");
        when(mcpTool.inputSchema()).thenReturn(Map.of("type", "object"));
        ToolCallback tool = new PrivacyToolCallbackFactory(this.service, ToolDisclosurePolicy.denyAll())
                .wrap(SyncMcpToolCallback.builder().mcpClient(mcpClient).tool(mcpTool).build());

        try (PrivacySession session = this.service.openSession()) {
            ToolContext context = new ToolContext(
                    Map.of(PrivacyRequestContextSupport.CONTEXT_HANDLE, session.handle()));

            assertThatThrownBy(() -> tool.call("{}", context))
                    .isInstanceOf(ToolExecutionException.class)
                    .hasMessageContaining("Lookup failed for ")
                    .message().containsPattern(PERSON_TOKEN).doesNotContain("Alice");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedToolResultProtectionStopsTheRequestWithoutExposingPii(boolean toolThrows) {
        PrivacyService failingService = new PrivacyService(
                List.of((text, options, limits) -> {
                    if (text.contains("Alice")) {
                        throw new IllegalStateException("Cannot analyze " + text);
                    }
                    return List.of();
                }),
                PiiAnalysisOptions.defaults()
        );
        ToolCallback tool = tool(false, () -> {
            if (toolThrows) {
                throw new ToolExecutionException(LOOKUP, new IllegalStateException("Lookup failed for Alice"));
            }
            return "Found Alice";
        });
        ChatClient client = client(failingService, DefaultToolCallingManager.builder().build(), tool);

        assertThatThrownBy(() -> ask(client, false))
                .isInstanceOf(PrivacyGuardrailException.class)
                .hasNoCause()
                .message().doesNotContain("Alice");
        assertThat(this.model.calls).isEqualTo(1);
    }

    private ChatClient client(PrivacyService privacyService, ToolCallingManager manager, ToolCallback tool) {
        PrivacyToolCallbackFactory factory =
                new PrivacyToolCallbackFactory(privacyService, ToolDisclosurePolicy.denyAll());
        ChatClient.Builder builder = ChatClient.builder(
                this.model,
                ObservationRegistry.NOOP,
                null,
                null,
                ToolCallingAdvisor.builder().toolCallingManager(manager)
        );
        return PrivacyChatClientConfigurer.builder(privacyService).build().configure(builder)
                .defaultTools(factory.wrap(tool))
                .build();
    }

    private static String ask(ChatClient client, boolean streaming) {
        ChatClient.ChatClientRequestSpec request = client.prompt().user("Look up the customer");
        return streaming
                ? String.join("", request.stream().content().collectList().block())
                : request.call().content();
    }

    private static ToolCallback tool(boolean returnDirect, Supplier<String> result) {
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return LOOKUP;
            }

            @Override
            public ToolMetadata getToolMetadata() {
                return ToolMetadata.builder().returnDirect(returnDirect).build();
            }

            @Override
            public String call(String toolInput) {
                return result.get();
            }
        };
    }

    /** Calls the lookup tool once, then answers. */
    private static final class ToolCallingModel implements ChatModel {

        private final List<String> toolResults = new ArrayList<>();
        private int calls;

        @Override
        public ChatResponse call(Prompt prompt) {
            this.calls++;
            prompt.getInstructions().stream()
                    .filter(ToolResponseMessage.class::isInstance)
                    .map(ToolResponseMessage.class::cast)
                    .flatMap(message -> message.getResponses().stream())
                    .forEach(response -> this.toolResults.add(response.responseData()));
            AssistantMessage answer = this.calls > 1
                    ? new AssistantMessage("Done")
                    : AssistantMessage.builder()
                            .content("")
                            .toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "lookup", "{}")))
                            .build();
            return new ChatResponse(List.of(new Generation(answer)));
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.defer(() -> Flux.just(call(prompt)));
        }

        @Override
        public ChatOptions getOptions() {
            return ToolCallingChatOptions.builder().build();
        }
    }
}
