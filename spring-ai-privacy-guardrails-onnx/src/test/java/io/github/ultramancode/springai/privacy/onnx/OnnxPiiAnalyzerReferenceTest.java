package io.github.ultramancode.springai.privacy.onnx;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

/**
 * Compares the analyzer with the official Python stack on the pinned models that the default test
 * task downloads. Their revisions are pinned in scripts/onnx/models.
 */
class OnnxPiiAnalyzerReferenceTest {

    private static ModelReference englishModel;
    private static ModelReference koreanModel;

    // JUnit calls these methods through @MethodSource before it runs the tests.
    static Stream<Arguments> englishCases() {
        englishModel = ModelReference.load("gravitee-bert-small-pii-detection");
        return englishModel.cases();
    }

    static Stream<Arguments> koreanCases() {
        koreanModel = ModelReference.load("koelectra-ko-pii-ner");
        return koreanModel.cases();
    }

    @AfterAll
    static void closeModels() {
        if (englishModel != null) {
            englishModel.close();
        }
        if (koreanModel != null) {
            koreanModel.close();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("englishCases")
    void englishBertModelMatchesThePythonReference(String caseName, JsonObject referenceCase) {
        englishModel.verify(referenceCase);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("koreanCases")
    void koreanElectraModelMatchesThePythonReference(String caseName, JsonObject referenceCase) {
        koreanModel.verify(referenceCase);
    }
}
