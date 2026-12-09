package io.github.ultramancode.springai.privacy.onnx;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Test files written by scripts/onnx/write_synthetic_models.py.
 *
 * <p>Each model predicts a label from the word alone. With the labels of config.json:
 * {@code alice}, {@code bob} and {@code 홍길동} are {@code B-NAME}, {@code smith} and {@code orphan}
 * are {@code I-NAME}, {@code seoul} and {@code 서울} are {@code B-CITY}, {@code city} is {@code I-CITY},
 * {@code code} is {@code B-CODE} and {@code tail} is {@code I-CODE}. {@code broken} yields a NaN score.
 * Every other word is {@code O}.</p>
 */
final class SyntheticModel {

    /** Score of a word whose label has logit 4 while the other six labels have logit 0. */
    static final double SCORE = Math.exp(4) / (Math.exp(4) + 6);
    /** Score of {@code smith}, whose label has logit 2. */
    static final double SMITH_SCORE = Math.exp(2) / (Math.exp(2) + 6);

    /**
     * Fifty-four words that start and end with ordinary words. Its entities have one or two words
     * and fall on every position of a small window.
     */
    static final String LONG_TEXT =
            "today we met alice smith near seoul city and then bob called from the office while "
                    + "홍길동 stayed in 서울 for a week because alice wanted to see seoul again and "
                    + "smith said orphan would join bob at noon before alice smith left seoul city "
                    + "for good and nobody else came by that day";

    private SyntheticModel() {
    }

    static Path file(String name) {
        try {
            return Path.of(SyntheticModel.class.getResource("/synthetic/" + name).toURI());
        } catch (URISyntaxException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /**
     * Settings for the word-table model that report NAME as PERSON and CITY as LOCATION.
     * CODE is not mapped, so it is reported as CODE.
     */
    static OnnxPiiAnalyzerConfig.Builder config() {
        return config("token-table.onnx");
    }

    static OnnxPiiAnalyzerConfig.Builder config(String model) {
        return OnnxPiiAnalyzerConfig.builder()
                .model(file(model))
                .tokenizer(file("tokenizer.json"))
                .modelConfig(file("config.json"))
                .labelMapping("NAME", "PERSON")
                .labelMapping("CITY", "LOCATION")
                .windowSize(64)
                .overlapSize(16)
                .timeout(Duration.ofSeconds(30));
    }
}
