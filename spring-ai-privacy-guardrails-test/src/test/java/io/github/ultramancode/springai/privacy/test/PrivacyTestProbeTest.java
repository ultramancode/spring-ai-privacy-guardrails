package io.github.ultramancode.springai.privacy.test;

import io.github.ultramancode.springai.privacy.chatclient.GuardrailsChatClientFactory;
import io.github.ultramancode.springai.privacy.chatclient.GuardrailsPolicy;
import io.github.ultramancode.springai.privacy.core.OpaquePiiTokenFormat;
import io.github.ultramancode.springai.privacy.core.PatternPiiRule.PatternDefinition;
import io.github.ultramancode.springai.privacy.core.PatternPiiRule;
import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PiiEntityTypes;
import io.github.ultramancode.springai.privacy.core.PrivacyService;
import io.github.ultramancode.springai.privacy.core.PrivacySession;
import io.github.ultramancode.springai.privacy.core.RuleBasedPiiAnalyzer;
import io.github.ultramancode.springai.privacy.springai.PrivacyToolCallbackFactory;
import io.github.ultramancode.springai.privacy.springai.PrivacyToolContextTestAccess;
import io.github.ultramancode.springai.privacy.springai.ToolDisclosurePolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.deepseek.DeepSeekAssistantMessage;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.github.ultramancode.springai.privacy.test.PrivacyTestAssertions.assertThatPrivacy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrivacyTestProbeTest {

    private static final Pattern PERSON_TOKEN = OpaquePiiTokenFormat.patternForEntityType("PERSON");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void probeVerifiesModelToolAndSessionBoundariesEndToEnd(boolean streaming) {
        PrivacyService privacyService = privacyService();
        PrivacyTestProbe privacyTestProbe = PrivacyTestProbe.create(privacyService);
        GuardrailsPolicy guardrailsPolicy = GuardrailsPolicy.builder()
            .privacy(privacyPolicyBuilder -> privacyPolicyBuilder.toolDisclosurePolicy(
                ToolDisclosurePolicy.allowEntityTypesByToolName(Map.of("customerLookup", Set.of("PERSON")))))
            .build();
        ChatClient chatClient = GuardrailsChatClientFactory.builder().privacyService(privacyService)
            .build()
            .builder(privacyTestProbe.wrapModel(new ToolLoopModel()), guardrailsPolicy)
            .defaultTools(privacyTestProbe.wrapTool(customerLookup()))
            .build();

        ChatClient.ChatClientRequestSpec request = chatClient.prompt().user("Find Alice");
        String response = streaming
            ? request.stream().content().reduce("", String::concat).block()
            : request.call().content();

        assertThat(response).isEqualTo("Lookup complete");
        assertThatPrivacy(privacyTestProbe)
            .hasModelRequestCount(2)
            .hasToolCallCount(1)
            .modelRequestsDoNotContainRawValues("Alice", "Bob")
            .modelRequestsContainOpaqueToken("PERSON")
            .modelRequestHasDistinctOpaqueTokenCount(1, "PERSON", 2)
            .toolInputsContain("customerLookup", "Alice")
            .toolOutputsContain("customerLookup", "Bob")
            .hasNoActivePrivacySessions();
        // The first model request contains the user's input, before customerLookup runs.
        assertThat(privacyTestProbe.modelRequests().get(0).toString())
            .doesNotContain("Alice", "PII_PERSON");
        assertThat(privacyTestProbe.modelRequests()).allSatisfy(snapshot -> {
            assertThat(snapshot.invocation()).isEqualTo(streaming
                ? ModelRequestSnapshot.Invocation.STREAM : ModelRequestSnapshot.Invocation.CALL);
            assertThat(snapshot.toolDefinitions()).singleElement()
                .isEqualTo(new ToolDefinitionSnapshot(
                    "customerLookup",
                    "Looks up a synthetic customer",
                    "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}"
            ));
        });
        // The second model request includes customerLookup's call and result.
        assertThat(privacyTestProbe.modelRequests().get(1).toolControlFields())
            .containsExactly(
                new ToolControlFieldSnapshot(
                    ToolControlFieldSnapshot.Source.ASSISTANT_TOOL_CALL,
                    "call-1",
                    "function",
                    "customerLookup"
                ),
                new ToolControlFieldSnapshot(
                    ToolControlFieldSnapshot.Source.TOOL_RESPONSE,
                    "call-1",
                    null,
                    "customerLookup"
                )
            );
        assertThat(privacyTestProbe.modelRequests().get(1).toString())
            .doesNotContain("customerLookup", "call-1");
        assertThatThrownBy(() -> assertThatPrivacy(privacyTestProbe)
            .modelRequestsDoNotContainRawValues("absent", "Looks up a synthetic customer"))
            .isInstanceOf(AssertionError.class)
            .hasMessage("Found rawValues[1] in the tool description of model request #1.");
        assertThatThrownBy(() -> assertThatPrivacy(privacyTestProbe).modelRequestsDoNotContainRawValues("call-1"))
            .isInstanceOf(AssertionError.class)
            .hasMessage("Found rawValues[0] in the tool call ID of model request #2.");
    }

    @Test
    void rawValueFailuresIdentifyTheRequestAndFieldWithoutPrintingCapturedText() {
        PrivacyTestProbe probe = PrivacyTestProbe.create(privacyService());
        ChatModel model = probe.wrapModel(new EchoModel());
        model.call(new Prompt("first prompt"));
        model.call(new Prompt("second prompt", ToolCallingChatOptions.builder()
                .toolCallbacks(List.of(customerLookup())).build()));

        assertThatThrownBy(() -> assertThatPrivacy(probe).modelRequestsDoNotContainRawValues("absent", "Looks up"))
                .isInstanceOf(AssertionError.class)
                .hasMessage("Found rawValues[1] in the tool description of model request #2.");
        assertThatThrownBy(() -> assertThatPrivacy(probe).modelRequestsDoNotContainRawValues("second", "first"))
                .isInstanceOf(AssertionError.class)
                .hasMessage("Found rawValues[0] in the user message of model request #2.");
        assertThatThrownBy(() -> assertThatPrivacy(probe).modelRequestsDoNotContainRawValues("prompt\nsecond"))
                .isInstanceOf(AssertionError.class)
                .hasMessage("Found rawValues[0] across field boundaries starting in model request #1.");
    }

    @Test
    void prefersACompleteFieldMatchOverAnEarlierMatchAcrossRequests() {
        PrivacyTestProbe probe = PrivacyTestProbe.create(privacyService());
        ChatModel model = probe.wrapModel(new EchoModel());
        model.call(new Prompt("alpha"));
        model.call(new Prompt("beta"));
        model.call(new Prompt("alpha\nbeta"));

        assertThatThrownBy(() -> assertThatPrivacy(probe).modelRequestsDoNotContainRawValues("alpha\nbeta"))
                .isInstanceOf(AssertionError.class)
                .hasMessage("Found rawValues[0] in the user message of model request #3.");
    }

    @Test
    void probeRecordsSupportedAssistantReasoningContentVisibleToTheModel() {
        PrivacyTestProbe privacyTestProbe = PrivacyTestProbe.create(privacyService());
        AssistantMessage assistant = AssistantMessage.builder()
                .content("safe")
                .properties(Map.of(
                        "reasoningContent", "Alice reasoned",
                        "thinking", "Bob considered",
                        "opaque", new byte[]{1, 2, 3}
                ))
                .build();
        DeepSeekAssistantMessage deepSeekAssistant = new DeepSeekAssistantMessage.Builder()
                .content("also safe")
                .reasoningContent("Carol reasoned")
                .build();

        privacyTestProbe.wrapModel(new EchoModel()).call(new Prompt(List.of(assistant, deepSeekAssistant)));

        assertThat(privacyTestProbe.modelRequests()).singleElement().satisfies(snapshot ->
            assertThat(snapshot.modelVisibleContent())
                .contains(
                    "safe",
                    "Alice reasoned",
                    "Bob considered",
                    "also safe",
                    "Carol reasoned"
                )
        );
    }

    @Test
    void probeSnapshotsToolDefinitionAndMetadataAccessorsOnce() {
        PrivacyService privacyService = privacyService();
        PrivacyTestProbe privacyTestProbe = PrivacyTestProbe.create(privacyService);
        AtomicInteger definitionReads = new AtomicInteger();
        AtomicInteger metadataReads = new AtomicInteger();
        AtomicInteger nameReads = new AtomicInteger();
        AtomicInteger descriptionReads = new AtomicInteger();
        AtomicInteger schemaReads = new AtomicInteger();
        AtomicInteger returnDirectReads = new AtomicInteger();
        ToolCallback delegate = new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                if (definitionReads.incrementAndGet() > 1) {
                    throw new IllegalStateException("definition read more than once");
                }
                return new ToolDefinition() {
                    @Override
                    public String name() {
                        return readOnce(nameReads, "lookup");
                    }

                    @Override
                    public String description() {
                        return readOnce(descriptionReads, "lookup");
                    }

                    @Override
                    public String inputSchema() {
                        return readOnce(schemaReads, "{}");
                    }
                };
            }

            @Override
            public ToolMetadata getToolMetadata() {
                if (metadataReads.incrementAndGet() > 1) {
                    throw new IllegalStateException("metadata read more than once");
                }
                return new ToolMetadata() {
                    @Override
                    public boolean returnDirect() {
                        if (returnDirectReads.incrementAndGet() > 1) {
                            throw new IllegalStateException("returnDirect read more than once");
                        }
                        return false;
                    }
                };
            }

            @Override
            public String call(String input) {
                return "ok";
            }
        };

        ToolCallback wrapped = privacyTestProbe.wrapTool(delegate);

        assertThat(wrapped.getToolDefinition().name()).isEqualTo("lookup");
        assertThat(wrapped.getToolMetadata().returnDirect()).isFalse();
        assertThat(definitionReads).hasValue(1);
        assertThat(metadataReads).hasValue(1);
        assertThat(nameReads).hasValue(1);
        assertThat(descriptionReads).hasValue(1);
        assertThat(schemaReads).hasValue(1);
        assertThat(returnDirectReads).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void probeVerifiesDefaultDenyToolBoundary(boolean streaming) {
        PrivacyService privacyService = privacyService();
        PrivacyTestProbe privacyTestProbe = PrivacyTestProbe.create(privacyService);
        ChatClient chatClient = GuardrailsChatClientFactory.builder().privacyService(privacyService)
            .build()
            .builder(privacyTestProbe.wrapModel(new ToolLoopModel()), GuardrailsPolicy.builder().privacy().build())
            .defaultTools(privacyTestProbe.wrapTool(customerLookup()))
            .build();

        ChatClient.ChatClientRequestSpec request = chatClient.prompt().user("Find Alice");
        if (streaming) {
            request.stream().content().blockLast();
        } else {
            request.call().content();
        }

        assertThatPrivacy(privacyTestProbe)
            .toolInputsDoNotContainRawValues("customerLookup", "Alice")
            .toolInputsContainOpaqueToken("customerLookup", "PERSON")
            .hasNoActivePrivacySessions();
    }

    @Test
    void probeRecordsDelegateFailureWhilePrivacyBoundaryPreservesTheException() {
        PrivacyService privacyService = privacyService();
        PrivacyTestProbe privacyTestProbe = PrivacyTestProbe.create(privacyService);
        PrivacyToolCallbackFactory toolCallbackFactory = new PrivacyToolCallbackFactory(
                privacyService,
                ToolDisclosurePolicy.denyAll()
        );
        ToolCallback failingTool = toolCallbackFactory.wrap(privacyTestProbe.wrapTool(failingTool()));
        String toolInput = "\"synthetic-secret\"";

        try (PrivacySession session = privacyService.openSession()) {
            assertThatThrownBy(() -> failingTool.call(
                    toolInput,
                    PrivacyToolContextTestAccess.create(session.handle())
                    ))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("failure containing " + toolInput);
        }
        assertThat(privacyTestProbe.toolCalls()).singleElement().satisfies(snapshot -> {
            assertThat(snapshot.input()).isEqualTo(toolInput);
            assertThat(snapshot.output()).isNull();
            assertThat(snapshot.failureClassName()).isEqualTo(IllegalStateException.class.getName());
            assertThat(snapshot.toString()).doesNotContain("failure containing", "synthetic-secret");
        });

        privacyTestProbe.wrapModel(new EchoModel()).call(new Prompt("early Alice"));
        assertThat(privacyTestProbe.modelRequests()).hasSize(1);

        privacyTestProbe.close();

        assertThat(privacyTestProbe.modelRequests()).isEmpty();
        assertThat(privacyTestProbe.toolCalls()).isEmpty();

        privacyTestProbe.wrapModel(new EchoModel()).call(new Prompt("late Alice"));

        assertThat(privacyTestProbe.modelRequests()).isEmpty();
    }

    @Test
    void probeRejectsAlreadyRecordedToolToAvoidDuplicateSnapshots() {
        PrivacyTestProbe privacyTestProbe = PrivacyTestProbe.create(privacyService());
        ToolCallback alreadyWrapped = privacyTestProbe.wrapTool(customerLookup());

        assertThatThrownBy(() -> privacyTestProbe.wrapTool(alreadyWrapped))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("delegate must not already be wrapped by a PrivacyTestProbe");
    }

    @Test
    void probeRejectsAlreadyWrappedModelToAvoidDuplicateSnapshots() {
        PrivacyTestProbe privacyTestProbe = PrivacyTestProbe.create(privacyService());
        ChatModel wrapped = privacyTestProbe.wrapModel(new EchoModel());

        assertThatThrownBy(() -> privacyTestProbe.wrapModel(wrapped))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("delegate must be an unwrapped chat model");
    }

    @Test
    void modelContentAssertionsFailWhenTheProbeRecordedNoModelRequest() {
        PrivacyTestProbe privacyTestProbe = PrivacyTestProbe.create(privacyService());

        assertThatThrownBy(() -> assertThatPrivacy(privacyTestProbe).modelRequestsDoNotContainRawValues("Alice"))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("at least one recorded model request");
    }

    private PrivacyService privacyService() {
        PatternDefinition personPattern = PatternDefinition.builder()
            .expression("\\b(?:Alice|Bob)\\b")
            .score(0.99)
            .build();
        RuleBasedPiiAnalyzer analyzer = new RuleBasedPiiAnalyzer(List.of(
            PatternPiiRule.builder()
                .id("person")
                .entityType(PiiEntityTypes.PERSON)
                .addPattern(personPattern)
                .build()
        ));
        return new PrivacyService(List.of(analyzer), PiiAnalysisOptions.defaults());
    }

    private static String readOnce(AtomicInteger reads, String value) {
        if (reads.incrementAndGet() > 1) {
            throw new IllegalStateException("accessor read more than once");
        }
        return value;
    }

    private ToolCallback customerLookup() {
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder()
                        .name("customerLookup")
                        .description("Looks up a synthetic customer")
                        .inputSchema("{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}")
                        .build();
            }

            @Override
            public String call(String input) {
                return "Customer Bob is active";
            }
        };
    }

    private ToolCallback failingTool() {
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder()
                        .name("failingTool")
                        .description("Fails for probe testing")
                        .inputSchema("{\"type\":\"string\"}")
                        .build();
            }

            @Override
            public String call(String input) {
                throw new IllegalStateException("failure containing " + input);
            }
        };
    }

    private static final class ToolLoopModel implements ChatModel {

        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public ChatResponse call(Prompt prompt) {
            if (this.calls.incrementAndGet() == 1) {
                String token = prompt.getInstructions().stream()
                        .map(Message::getText)
                        .map(PERSON_TOKEN::matcher)
                        .filter(Matcher::find)
                        .map(Matcher::group)
                        .findFirst()
                        .orElseThrow();
                AssistantMessage toolCall = AssistantMessage.builder()
                        .content("")
                        .toolCalls(List.of(new AssistantMessage.ToolCall(
                                "call-1",
                                "function",
                                "customerLookup",
                                "{\"name\":\"" + token + "\"}"
                        )))
                        .build();
                return new ChatResponse(List.of(new Generation(toolCall)));
            }
            return response("Lookup complete");
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getOptions() {
            return ToolCallingChatOptions.builder().build();
        }
    }

    private static final class EchoModel implements ChatModel {

        @Override
        public ChatResponse call(Prompt prompt) {
            return response("ok");
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(response("ok"));
        }
    }

    private static ChatResponse response(String content) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(content))));
    }
}
