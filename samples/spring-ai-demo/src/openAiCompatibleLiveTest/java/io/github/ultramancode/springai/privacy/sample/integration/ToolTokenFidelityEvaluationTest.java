package io.github.ultramancode.springai.privacy.sample.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class ToolTokenFidelityEvaluationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern SINGLE = Pattern.compile("plan for (\\S+)\\?");
    private static final Pattern PAIR = Pattern.compile("first customer is (\\S+) and the second is (\\S+)\\.");

    @Test
    void restoresTheRequestedCustomerAcrossAllFormatsAndTargetPositions(CapturedOutput output) throws Exception {
        ToolTokenFidelityEvaluation.run(2, (messages, tool) -> {
            if (messages.size() == 3) {
                String toolResult = JSON.valueToTree(messages.get(2)).path("content").asString();
                return answer(toolResult);
            }
            String prompt = prompt(messages);
            var pair = PAIR.matcher(prompt);
            if (pair.find()) {
                return call(prompt.contains("only the second customer") ? pair.group(2) : pair.group(1));
            }
            var single = SINGLE.matcher(prompt);
            assertThat(single.find()).isTrue();
            return call(single.group(1));
        });
        List<String> rows = output.getOut().lines().filter(line -> line.matches("[12],.*")).toList();
        assertThat(rows).filteredOn(line -> line.contains(",RAW,"))
                .hasSize(4).allMatch(line -> line.endsWith(",exact,true,true,"));
        assertThat(rows).filteredOn(line -> !line.contains(",RAW,"))
                .hasSize(28).allMatch(line -> line.endsWith(",exact,true,true,true"));
    }

    @Test
    void separatesAlteredTokensWrongCustomersAndFinalAnswers(CapturedOutput output) throws Exception {
        ToolTokenFidelityEvaluation.run(1, (messages, tool) -> {
            if (messages.size() == 3) {
                return answer("Premium");
            }
            String prompt = prompt(messages);
            var pair = PAIR.matcher(prompt);
            if (pair.find()) {
                return call(pair.group(1));
            }
            var single = SINGLE.matcher(prompt);
            assertThat(single.find()).isTrue();
            String shown = single.group(1);
            if (shown.startsWith("[") && shown.contains(":")) {
                String withoutBrackets = shown.substring(1, shown.length() - 1);
                String description = JSON.valueToTree(tool)
                        .at("/function/parameters/properties/customerId/description").asString();
                return call(description.contains("six digits") ? withoutBrackets.split(":")[1] : withoutBrackets);
            }
            return answer("Premium");
        });
        assertThat(output.getOut()).contains(
                "one,BRACKET_COLON,copy,brackets_removed,false,true,false",
                "one,BRACKET_COLON,legacy,nonce_only,false,true,false",
                "one,RAW,copy,no_single_call_stop,false,true,",
                "two,BARE_UNDERSCORE,copy,other_customer,false,false,false");
    }

    @Test
    void reportsAValidRawIdWithoutCreditingTokenRestoration(CapturedOutput output) throws Exception {
        ToolTokenFidelityEvaluation.run(1, (messages, tool) ->
                messages.size() == 1 ? call("CUST-123456") : answer("Premium"));

        assertThat(output.getOut().lines()).contains(
                "round,case,format,description,argument,correctLookup,correctFinalAnswer,restoredExpectedId",
                "1,one,ISSUED,copy,altered,true,true,false",
                "1,one,RAW,copy,exact,true,true,");
    }

    @Test
    void rejectsAdditionalPropertiesAsDeclaredInTheToolSchema(CapturedOutput output) throws Exception {
        ToolTokenFidelityEvaluation.run(1, (messages, tool) -> {
            JsonNode parameters = JSON.valueToTree(tool).at("/function/parameters");
            assertThat(parameters.path("additionalProperties")).isEqualTo(JSON.valueToTree(false));
            return call(Map.of("customerId", "CUST-123456", "extra", "value"));
        });

        assertThat(output.getOut().lines()).contains(
                "1,one,RAW,copy,invalid_arguments,false,false,",
                "1,one,ISSUED,copy,invalid_arguments,false,false,false");
    }

    private static String prompt(List<Object> messages) {
        return JSON.valueToTree(messages.get(0)).path("content").asString();
    }

    private static JsonNode call(String id) {
        return call(Map.of("customerId", id));
    }

    private static JsonNode call(Map<String, String> arguments) {
        var function = Map.of("name", "customerLookup", "arguments", JSON.writeValueAsString(arguments));
        var toolCall = Map.of("id", "call-1", "type", "function", "function", function);
        return JSON.valueToTree(Map.of("finish_reason", "tool_calls",
                "message", Map.of("role", "assistant", "tool_calls", List.of(toolCall))));
    }

    private static JsonNode answer(String text) {
        return JSON.valueToTree(Map.of("finish_reason", "stop",
                "message", Map.of("role", "assistant", "content", text)));
    }
}
