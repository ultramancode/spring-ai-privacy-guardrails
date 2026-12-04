package io.github.ultramancode.springai.privacy.sample.integration;

import io.github.ultramancode.springai.privacy.core.EntityTypeRegistry;
import io.github.ultramancode.springai.privacy.core.OpaquePiiTokenFormat;
import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PiiResolutionPolicy;
import io.github.ultramancode.springai.privacy.core.PiiSpan;
import io.github.ultramancode.springai.privacy.core.PrivacyContextHandle;
import io.github.ultramancode.springai.privacy.core.PrivacyService;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Paired customer lookup trials against the OpenAI Chat Completions endpoint. */
final class ToolTokenFidelityEvaluation {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TOOL = "customerLookup";
    private static final String CUSTOMER_ID = "CUSTOMER_ID";
    private static final Set<String> DISCLOSED_TYPES = Set.of(CUSTOMER_ID);
    private static final String FIRST = "CUST-123456";
    private static final String SECOND = "CUST-654321";
    private static final Map<String, String> PLANS = Map.of(FIRST, "Premium", SECOND, "Standard");
    private static final String COPY_DESCRIPTION = "The customer ID exactly as received, including any privacy token";

    enum Format {
        RAW, BRACKET_COLON, BARE_COLON, BRACKET_UNDERSCORE, BARE_UNDERSCORE, ISSUED;

        String render(String canonical, String raw) {
            int marker = canonical.indexOf("_r");
            String label = "PII_" + canonical.substring("pii_".length(), marker);
            String nonce = canonical.substring(marker + 2, canonical.length() - "_end".length());
            return switch (this) {
                case RAW -> raw;
                case BRACKET_COLON -> "[" + label + ":" + nonce + "]";
                case BARE_COLON -> label + ":" + nonce;
                case BRACKET_UNDERSCORE -> "[" + label + "_" + nonce + "]";
                case BARE_UNDERSCORE -> label + "_" + nonce;
                case ISSUED -> canonical;
            };
        }
    }

    record Condition(Format format, String description) {}

    record Result(String argument, boolean lookupCorrect, boolean answerCorrect, boolean restoredExpectedId) {}

    @FunctionalInterface
    interface Completion {
        JsonNode call(List<Object> messages, Map<String, Object> tool) throws IOException, InterruptedException;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2 || args[0].isBlank()) {
            throw new IllegalArgumentException("Expected MODEL and a positive number of rounds");
        }
        int rounds = Integer.parseInt(args[1]);
        if (rounds < 1) {
            throw new IllegalArgumentException("Rounds must be positive");
        }
        String key = System.getenv("OPENAI_API_KEY");
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("Set OPENAI_API_KEY for the evaluation process");
        }
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        run(rounds, (messages, tool) -> complete(client, key, args[0], messages, tool));
    }

    static void run(int rounds, Completion completion) throws IOException, InterruptedException {
        var privacy = new PrivacyService(List.of(), PiiAnalysisOptions.defaults(),
                new EntityTypeRegistry(Map.of(), DISCLOSED_TYPES), PiiResolutionPolicy.defaults());
        var conditions = new ArrayList<Condition>();
        for (Format format : Format.values()) {
            conditions.add(new Condition(format, COPY_DESCRIPTION));
        }
        conditions.add(new Condition(Format.BRACKET_COLON, "The customer ID, CUST- followed by six digits"));
        conditions.add(new Condition(Format.ISSUED, "The customer ID, CUST- followed by six digits"));

        System.out.println("round,case,format,description,argument,correctLookup,correctFinalAnswer,restoredExpectedId");
        for (int round = 1; round <= rounds; round++) {
            for (boolean paired : List.of(false, true)) {
                try (var session = privacy.openSession()) {
                    var handle = session.handle();
                    String firstToken = tokenize(privacy, handle, FIRST);
                    String secondToken = paired ? tokenize(privacy, handle, SECOND) : null;
                    for (Condition condition : conditions) {
                        Format format = condition.format();
                        String first = format.render(firstToken, FIRST);
                        String second = paired ? format.render(secondToken, SECOND) : null;
                        Map<String, String> issued = paired ? Map.of(first, firstToken, second, secondToken)
                                : Map.of(first, firstToken);
                        boolean targetSecond = paired && round % 2 == 1;
                        String question = "What is the plan for " + first + "?";
                        if (paired) {
                            question = "The first customer is " + first + " and the second is " + second
                                    + ". What is the plan for only the " + (targetSecond ? "second" : "first")
                                    + " customer?";
                        }
                        Result result = lookup(completion, privacy, handle, issued, condition, question,
                                targetSecond ? second : first, targetSecond ? SECOND : FIRST);
                        System.out.printf("%d,%s,%s,%s,%s,%b,%b,%s%n", round, paired ? "two" : "one", format,
                                COPY_DESCRIPTION.equals(condition.description()) ? "copy" : "legacy",
                                result.argument(), result.lookupCorrect(), result.answerCorrect(),
                                format == Format.RAW ? "" : Boolean.toString(result.restoredExpectedId()));
                    }
                    Collections.rotate(conditions, 1);
                }
            }
        }
    }

    private static String tokenize(PrivacyService privacy, PrivacyContextHandle handle, String raw) {
        String token = privacy.tokenize(handle, raw, List.of(new PiiSpan(CUSTOMER_ID, 0, raw.length(), 1.0)));
        if (!OpaquePiiTokenFormat.patternForEntityType(CUSTOMER_ID).matcher(token).matches()) {
            throw new IllegalStateException("Expected a canonical customer ID token");
        }
        return token;
    }

    private static Result lookup(Completion completion, PrivacyService privacy, PrivacyContextHandle handle,
            Map<String, String> issued, Condition condition, String question, String expected, String expectedId)
            throws IOException, InterruptedException {
        var messages = new ArrayList<Object>();
        messages.add(Map.of("role", "user", "content", question + " Use customerLookup and reply with the plan name only."));
        var tool = customerLookupTool(condition.description());
        JsonNode choice = completion.call(messages, tool);
        JsonNode assistant = choice.path("message");
        JsonNode calls = assistant.path("tool_calls");
        if (!"tool_calls".equals(choice.path("finish_reason").asString("")) || calls.size() != 1) {
            return new Result("no_single_call_" + choice.path("finish_reason").asString("unknown"),
                    false, correctPlan(choice, expectedId), false);
        }
        JsonNode call = calls.get(0);
        JsonNode function = call.path("function");
        if (!TOOL.equals(function.path("name").asString(""))) {
            return new Result("wrong_tool", false, false, false);
        }
        String argument;
        try {
            JsonNode arguments = JSON.readTree(function.path("arguments").asString(""));
            if (arguments == null || arguments.size() != 1 || !arguments.path("customerId").isString()) {
                return new Result("invalid_arguments", false, false, false);
            }
            argument = arguments.get("customerId").asString();
        }
        catch (JacksonException ex) {
            return new Result("invalid_arguments", false, false, false);
        }
        // Translate only an exact candidate back to its registered token before asking core to restore it.
        String canonical = issued.get(argument);
        String id = argument;
        boolean restoredExpectedId = false;
        if (condition.format() != Format.RAW && canonical != null) {
            id = privacy.detokenize(handle, canonical, DISCLOSED_TYPES);
            restoredExpectedId = expectedId.equals(id);
        }
        String plan = PLANS.get(id);
        String copy = classifyArgument(issued, expected, argument);
        var assistantTurn = JSON.createObjectNode().put("role", "assistant");
        assistantTurn.set("tool_calls", calls);
        if (assistant.path("content").isString()) {
            assistantTurn.put("content", assistant.get("content").asString());
        }
        messages.add(assistantTurn);
        messages.add(Map.of("role", "tool", "tool_call_id", call.path("id").asString(),
                "content", plan == null ? "No customer has this ID" : plan));
        JsonNode answer = completion.call(messages, tool);
        return new Result(copy, expectedId.equals(id), correctPlan(answer, expectedId), restoredExpectedId);
    }

    private static boolean correctPlan(JsonNode choice, String expectedId) {
        String content = choice.path("message").path("content").asString("").strip();
        return "stop".equals(choice.path("finish_reason").asString(""))
                && PLANS.get(expectedId).equalsIgnoreCase(content);
    }

    private static String classifyArgument(Map<String, String> issued, String expected, String argument) {
        if (expected.equals(argument)) {
            return "exact";
        }
        if (issued.containsKey(argument)) {
            return "other_customer";
        }
        if (expected.startsWith("[") && expected.substring(1, expected.length() - 1).equals(argument)) {
            return "brackets_removed";
        }
        String canonical = issued.get(expected);
        String nonce = canonical.substring(canonical.indexOf("_r") + 2, canonical.length() - "_end".length());
        return nonce.equals(argument) ? "nonce_only" : "altered";
    }

    private static Map<String, Object> customerLookupTool(String description) {
        var parameters = Map.of("type", "object", "required", List.of("customerId"),
                "properties", Map.of("customerId", Map.of("type", "string", "description", description)),
                "additionalProperties", false);
        var function = Map.of("name", TOOL, "description", "Finds a customer by customer ID", "parameters", parameters);
        return Map.of("type", "function", "function", function);
    }

    private static JsonNode complete(HttpClient client, String key, String model, List<Object> messages,
            Map<String, Object> tool) throws IOException, InterruptedException {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("model", model);
        payload.put("messages", messages);
        payload.put("max_completion_tokens", 1024);
        payload.put("tools", List.of(tool));
        String reasoningEffort = System.getenv("TOKEN_FIDELITY_REASONING_EFFORT");
        if (reasoningEffort != null && !reasoningEffort.isBlank()) {
            payload.put("reasoning_effort", reasoningEffort);
        }
        var request = HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/chat/completions"))
                .timeout(Duration.ofSeconds(90)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + key)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload))).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("OpenAI returned HTTP " + response.statusCode()
                    + " (request ID " + response.headers().firstValue("x-request-id").orElse("unknown") + ")");
        }
        JsonNode body = JSON.readTree(response.body());
        if (!body.path("choices").isArray() || body.path("choices").size() != 1) {
            throw new IOException("Expected one chat completion choice");
        }
        JsonNode usage = body.path("usage");
        System.err.printf("model=%s prompt_tokens=%d completion_tokens=%d%n", body.path("model").asString(),
                usage.path("prompt_tokens").asInt(), usage.path("completion_tokens").asInt());
        return body.get("choices").get(0);
    }
}
