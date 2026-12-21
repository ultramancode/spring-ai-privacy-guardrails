package io.github.ultramancode.springai.privacy.onnx;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

/**
 * Compares the analyzer with the official Python stack on a pinned model that is too large to
 * download in the default test task. Run it with
 * {@code ./gradlew :spring-ai-privacy-guardrails-onnx:largeModelTest}.
 */
@Tag("large-model")
class OnnxPiiAnalyzerLargeModelReferenceTest {

    private static ModelReference debertaModel;

    // JUnit calls this method through @MethodSource before it runs the tests.
    static Stream<Arguments> debertaCases() {
        debertaModel = ModelReference.load("openmed-pii-superclinical-small");
        return debertaModel.cases();
    }

    @AfterAll
    static void closeModels() {
        if (debertaModel != null) {
            debertaModel.close();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("debertaCases")
    void englishDebertaModelMatchesThePythonReference(String caseName, JsonObject referenceCase) {
        debertaModel.verify(referenceCase);
    }
}
