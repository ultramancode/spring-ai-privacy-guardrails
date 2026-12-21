package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PrivacyProcessingLimits;
import io.github.ultramancode.springai.privacy.core.PrivacyService;
import io.github.ultramancode.springai.privacy.core.PrivacySession;
import io.github.ultramancode.springai.privacy.core.ResolvedPiiSpan;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/** Runs the analyzer through {@link PrivacyService}, as an application does. */
class OnnxPiiAnalyzerPrivacyServiceTest {

    @Test
    void privacyServiceTokenizesAndRestoresDetectedValues() {
        String text = "😀 Alice Smith moved to Seoul City.";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            PrivacyService service = new PrivacyService(List.of(analyzer), PiiAnalysisOptions.defaults());

            assertThat(service.analyze(text))
                    .extracting(span -> span.entityType() + ":" + text.substring(span.start(), span.end()))
                    .containsExactly("PERSON:Alice Smith", "LOCATION:Seoul City");
            try (PrivacySession session = service.openSession()) {
                String tokenized = service.tokenize(session.handle(), text);

                assertThat(tokenized).doesNotContain("Alice", "Smith", "Seoul", "City")
                        .contains("PII-PERSON_1-", "PII-LOCATION_1-")
                        .startsWith("😀 ")
                        .endsWith(".");
                assertThat(service.detokenize(session.handle(), tokenized)).isEqualTo(text);
            }
        }
    }

    @Test
    void privacyServiceGivesTheSameSpansForSmallWindowsAsForOneWindow() {
        // Windows report an entity whole and also the parts that other windows saw of it.
        // PrivacyService resolves those overlapping spans to the whole entity.
        String text = SyntheticModel.LONG_TEXT;
        // Windows of six text tokens that share two cut some of the two-word entities.
        OnnxPiiAnalyzerConfig smallWindows = SyntheticModel.config().windowSize(8).overlapSize(2).build();
        try (OnnxPiiAnalyzer oneWindowAnalyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build());
                OnnxPiiAnalyzer smallWindowAnalyzer = new OnnxPiiAnalyzer(smallWindows)) {
            List<String> expected = describe(text, new PrivacyService(
                    List.of(oneWindowAnalyzer), PiiAnalysisOptions.defaults()).analyze(text));
            assertThat(expected).hasSizeGreaterThan(10);

            assertThat(smallWindowAnalyzer.analyze(
                    text, PiiAnalysisOptions.defaults(), PrivacyProcessingLimits.defaults()))
                    .hasSizeGreaterThan(expected.size());
            assertThat(describe(text, new PrivacyService(
                    List.of(smallWindowAnalyzer), PiiAnalysisOptions.defaults()).analyze(text))).isEqualTo(expected);
        }
    }

    @Test
    void privacyServiceRunsTwoAnalyzersThatHaveDifferentProviderIds() {
        // One analyzer reports only names and the other only cities, as two models for two languages would.
        OnnxPiiAnalyzerConfig names = OnnxPiiAnalyzerConfig.builder()
                .providerId("ONNX_NAMES")
                .model(SyntheticModel.file("token-table.onnx"))
                .tokenizer(SyntheticModel.file("tokenizer.json"))
                .modelConfig(SyntheticModel.file("config.json"))
                .labelMapping("NAME", "PERSON")
                .labelsToIgnore("CITY", "CODE")
                .windowSize(64)
                .build();
        OnnxPiiAnalyzerConfig cities = OnnxPiiAnalyzerConfig.builder()
                .providerId("ONNX_CITIES")
                .model(SyntheticModel.file("token-table.onnx"))
                .tokenizer(SyntheticModel.file("tokenizer.json"))
                .modelConfig(SyntheticModel.file("config.json"))
                .labelMapping("CITY", "LOCATION")
                .labelsToIgnore("NAME", "CODE")
                .windowSize(64)
                .build();
        String text = "alice smith moved to seoul city";
        try (OnnxPiiAnalyzer nameAnalyzer = new OnnxPiiAnalyzer(names);
                OnnxPiiAnalyzer cityAnalyzer = new OnnxPiiAnalyzer(cities)) {
            PrivacyService service = new PrivacyService(
                    List.of(nameAnalyzer, cityAnalyzer), PiiAnalysisOptions.defaults());

            assertThat(service.analyze(text))
                    .extracting(span -> span.entityType() + ":" + span.evidence().get(0).provider() + ":"
                            + text.substring(span.start(), span.end()))
                    .containsExactly("PERSON:ONNX_NAMES:alice smith", "LOCATION:ONNX_CITIES:seoul city");
        }
    }

    @Test
    void privacyServiceRejectsTwoAnalyzersThatShareAProviderId() {
        try (OnnxPiiAnalyzer first = new OnnxPiiAnalyzer(SyntheticModel.config().build());
                OnnxPiiAnalyzer second = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new PrivacyService(List.of(first, second), PiiAnalysisOptions.defaults()))
                    .withMessage("Duplicate PII analyzer provider ONNX");
        }
    }

    @Test
    void privacyServiceKeepsAnEntityTypeThatIsNotABuiltInType() {
        // Core reports an unknown entity type as PII unless the analyzer's trustedEntityTypes() lists it.
        OnnxPiiAnalyzerConfig config = SyntheticModel.config().labelMapping("CODE", "EMPLOYEE_ID").build();
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config)) {
            PrivacyService service = new PrivacyService(List.of(analyzer), PiiAnalysisOptions.defaults());

            assertThat(service.analyze("badge code tail belongs to alice"))
                    .extracting(ResolvedPiiSpan::entityType)
                    .containsExactly("EMPLOYEE_ID", "PERSON");
        }
    }

    @Test
    void privacyServiceAnalyzesIndependentTextsInOneBatch() {
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            PrivacyService service = new PrivacyService(List.of(analyzer), PiiAnalysisOptions.defaults());

            List<List<ResolvedPiiSpan>> results = service.analyzeSegments(List.of("alice", "nothing", "in seoul"));

            assertThat(results).hasSize(3);
            assertThat(results.get(0)).extracting(ResolvedPiiSpan::entityType).containsExactly("PERSON");
            assertThat(results.get(1)).isEmpty();
            assertThat(results.get(2)).singleElement().satisfies(span -> {
                assertThat(span.entityType()).isEqualTo("LOCATION");
                assertThat(span.start()).isEqualTo(3);
                assertThat(span.end()).isEqualTo(8);
            });
        }
    }

    private static List<String> describe(String text, List<ResolvedPiiSpan> spans) {
        return spans.stream()
                .map(span -> span.entityType() + ":" + span.start() + ":" + text.substring(span.start(), span.end()))
                .toList();
    }
}
