package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.EntityTypeRegistry;
import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PiiEvidence;
import io.github.ultramancode.springai.privacy.core.PiiResolutionPolicy;
import io.github.ultramancode.springai.privacy.core.PrivacyService;
import io.github.ultramancode.springai.privacy.core.ResolvedPiiSpan;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs the pinned English and Korean models together, each under its own provider ID. */
class OnnxPiiAnalyzerTwoModelsTest {

    @Test
    void privacyServiceCombinesAnEnglishAndAKoreanModel() {
        String text = "Contact John Smith at john.smith@example.com. 김민준 씨한테 010-1234-5678로 연락해줘.";
        Path englishModel = ModelReference.directoryOf("gravitee-bert-small-pii-detection");
        Path koreanModel = ModelReference.directoryOf("koelectra-ko-pii-ner");
        // The English model's labels are entity types already. The Korean model's labels are mapped to them.
        try (OnnxPiiAnalyzer englishAnalyzer = new OnnxPiiAnalyzer(config(englishModel)
                        .providerId("ONNX_EN")
                        .build());
                OnnxPiiAnalyzer koreanAnalyzer = new OnnxPiiAnalyzer(config(koreanModel)
                        .providerId("ONNX_KO")
                        .labelMapping("NAME", "PERSON")
                        .labelMapping("EMAIL", "EMAIL_ADDRESS")
                        .labelMapping("PHONE", "PHONE_NUMBER")
                        .build())) {
            // The English model also reports detections in Korean text, some under labels such as
            // LOCATION. The list of entity types keeps the three that this application protects,
            // and a score floor for the English model leaves Korean text to the Korean model.
            PiiAnalysisOptions options = PiiAnalysisOptions.builder()
                    .includedEntityTypes(List.of("PERSON", "EMAIL_ADDRESS", "PHONE_NUMBER"))
                    .build();
            PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
                    .providerMinimumScores(Map.of("ONNX_EN", 0.9))
                    .build();
            PrivacyService service = new PrivacyService(
                    List.of(englishAnalyzer, koreanAnalyzer), options, EntityTypeRegistry.defaults(), policy);

            List<ResolvedPiiSpan> spans = service.analyze(text);

            assertThat(spans)
                    .extracting(span -> span.entityType() + ":" + text.substring(span.start(), span.end()))
                    .contains("EMAIL_ADDRESS:john.smith@example.com", "PERSON:김민준", "PHONE_NUMBER:010-1234-5678");
            // Both models find the email address. Only the Korean model finds the Korean name.
            assertThat(providersOf(spans, text, "john.smith@example.com")).containsExactly("ONNX_EN", "ONNX_KO");
            assertThat(providersOf(spans, text, "김민준")).containsExactly("ONNX_KO");
        }
    }

    private static List<String> providersOf(List<ResolvedPiiSpan> spans, String text, String value) {
        return spans.stream()
                .filter(span -> text.substring(span.start(), span.end()).equals(value))
                .flatMap(span -> span.evidence().stream())
                .map(PiiEvidence::provider)
                .sorted()
                .toList();
    }

    private static OnnxPiiAnalyzerConfig.Builder config(Path directory) {
        return OnnxPiiAnalyzerConfig.builder()
                .model(directory.resolve("model.onnx"))
                .tokenizer(directory.resolve("tokenizer.json"))
                .modelConfig(directory.resolve("config.json"));
    }
}
