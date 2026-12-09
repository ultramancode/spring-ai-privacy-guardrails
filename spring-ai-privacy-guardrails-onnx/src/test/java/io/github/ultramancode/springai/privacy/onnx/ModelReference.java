package io.github.ultramancode.springai.privacy.onnx;

import ai.djl.util.JsonUtils;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PiiSpan;
import io.github.ultramancode.springai.privacy.core.PrivacyProcessingLimits;
import io.github.ultramancode.springai.privacy.onnx.TextTokenizer.TokenizedText;
import org.junit.jupiter.params.provider.Arguments;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Reference outputs that scripts/onnx/write_onnx_pii_reference.py recorded for one pinned model
 * with the official tokenizer, ONNX Runtime for Python and the transformers pipeline.
 *
 * <p>The analyzers map no label, so every model label is reported under its own name in
 * uppercase. {@code first_name} becomes the entity type {@code FIRST_NAME}.</p>
 */
final class ModelReference implements AutoCloseable {

    private static final double TOLERANCE = 1e-4;

    private final JsonObject reference;
    private final Path directory;
    /** Entity type that each model label is expected to be reported as. */
    private final Map<String, String> expectedEntityTypes;
    private final int labelCount;
    private final TextTokenizer tokenizer;
    private final TokenClassifier classifier;
    private final Map<String, OnnxPiiAnalyzer> analyzers = new LinkedHashMap<>();

    private ModelReference(String modelName) {
        this.reference = readReference(modelName);
        this.directory = revisionDirectory(modelName, this.reference);

        JsonArray labels = this.reference.getAsJsonArray("labels");
        this.labelCount = labels.size();
        this.expectedEntityTypes = new LinkedHashMap<>();
        for (JsonElement label : labels) {
            String name = label.getAsString();
            String tag = name.startsWith("B-") || name.startsWith("I-") ? name.substring(2) : name;
            if (!tag.equals("O")) {
                this.expectedEntityTypes.put(tag, tag.toUpperCase(Locale.ROOT));
            }
        }
        this.tokenizer = new TextTokenizer(this.directory.resolve("tokenizer.json"));
        this.classifier = new TokenClassifier(this.directory.resolve("model.onnx"), 2, this.labelCount);
    }

    static ModelReference load(String modelName) {
        return new ModelReference(modelName);
    }

    /**
     * Returns the directory that holds model.onnx, tokenizer.json and config.json of the pinned
     * revision. This does not load the model.
     */
    static Path directoryOf(String modelName) {
        return revisionDirectory(modelName, readReference(modelName));
    }

    private static JsonObject readReference(String modelName) {
        try (InputStreamReader reader = new InputStreamReader(
                ModelReference.class.getResourceAsStream("/reference/" + modelName + ".json"),
                StandardCharsets.UTF_8)) {
            return JsonUtils.GSON.fromJson(reader, JsonObject.class);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static Path revisionDirectory(String modelName, JsonObject reference) {
        // Gradle downloads the revision that scripts/onnx/models/<name>.properties pins
        // into a directory named after that revision.
        Path directory = Path.of(System.getProperty("onnx.test.model." + modelName));
        assertThat(directory.getFileName().toString())
                .as("revision pinned for %s. Record its reference again after changing the manifest", modelName)
                .isEqualTo(reference.get("revision").getAsString());
        return directory;
    }

    Stream<Arguments> cases() {
        List<Arguments> cases = new ArrayList<>();
        for (JsonElement entry : this.reference.getAsJsonArray("cases")) {
            JsonObject referenceCase = entry.getAsJsonObject();
            cases.add(Arguments.of(referenceCase.get("name").getAsString(), referenceCase));
        }
        return cases.stream();
    }

    /** Compares token positions, model inputs, token predictions and the analyzer's spans with one case. */
    void verify(JsonObject referenceCase) {
        String text = referenceCase.get("text").getAsString();
        int windowSize = referenceCase.get("windowSize").getAsInt();
        int overlapSize = referenceCase.get("overlapSize").getAsInt();

        TokenizedText tokens = this.tokenizer.tokenize(text);
        JsonArray expectedOffsets = referenceCase.getAsJsonArray("offsets");
        assertThat(tokens.tokenCount()).as("token count").isEqualTo(expectedOffsets.size());
        for (int token = 0; token < tokens.tokenCount(); token++) {
            JsonArray expectedOffset = expectedOffsets.get(token).getAsJsonArray();
            assertThat(tokens.starts()[token]).as("start of token %s", token)
                    .isEqualTo(expectedOffset.get(0).getAsInt());
            assertThat(tokens.ends()[token]).as("end of token %s", token)
                    .isEqualTo(expectedOffset.get(1).getAsInt());
        }

        JsonArray expectedWindows = referenceCase.getAsJsonArray("windows");
        List<TokenWindow> windows = TokenWindow.plan(
                tokens.tokenCount(), windowSize - this.tokenizer.specialTokenCount(), overlapSize);
        assertThat(windows).as("window count").hasSize(expectedWindows.size());
        for (int index = 0; index < windows.size(); index++) {
            TokenWindow window = windows.get(index);
            JsonObject expectedWindow = expectedWindows.get(index).getAsJsonObject();
            assertThat(modelInputIds(tokens, window)).as("input_ids of window %s", index)
                    .isEqualTo(toLongs(expectedWindow.getAsJsonArray("inputIds")));

            float[] logits = this.classifier.classify(tokens, window.start(), window.end());
            JsonArray expectedLabels = expectedWindow.getAsJsonArray("labelIndexes");
            JsonArray expectedScores = expectedWindow.getAsJsonArray("scores");
            assertThat(window.end() - window.start()).isEqualTo(expectedLabels.size());
            for (int token = 0; token < expectedLabels.size(); token++) {
                int bestIndex = 0;
                double exponentialSum = 0;
                for (int label = 0; label < this.labelCount; label++) {
                    if (logits[token * this.labelCount + label] > logits[token * this.labelCount + bestIndex]) {
                        bestIndex = label;
                    }
                }
                for (int label = 0; label < this.labelCount; label++) {
                    exponentialSum += Math.exp(
                            logits[token * this.labelCount + label] - logits[token * this.labelCount + bestIndex]);
                }
                assertThat(bestIndex).as("class of token %s in window %s", token, index)
                        .isEqualTo(expectedLabels.get(token).getAsInt());
                assertThat(1 / exponentialSum).as("score of token %s in window %s", token, index)
                        .isCloseTo(expectedScores.get(token).getAsDouble(), within(TOLERANCE));
            }
        }

        List<PiiSpan> spans = analyzer(windowSize, overlapSize).analyze(
                text, PiiAnalysisOptions.defaults(), PrivacyProcessingLimits.defaults());
        JsonArray expectedEntities = referenceCase.getAsJsonArray("entities");
        assertThat(spans).as("spans").hasSize(expectedEntities.size());
        for (int index = 0; index < spans.size(); index++) {
            JsonObject expected = expectedEntities.get(index).getAsJsonObject();
            PiiSpan span = spans.get(index);
            // The reference counts positions in Unicode code points, as Python strings do.
            int expectedStart = text.offsetByCodePoints(0, expected.get("start").getAsInt());
            int expectedEnd = text.offsetByCodePoints(0, expected.get("end").getAsInt());
            assertThat(span.entityType()).as("entity type of span %s", index)
                    .isEqualTo(this.expectedEntityTypes.get(expected.get("label").getAsString()));
            assertThat(text.substring(span.start(), span.end())).as("text of span %s", index)
                    .isEqualTo(text.substring(expectedStart, expectedEnd));
            assertThat(span.start()).as("start of span %s", index).isEqualTo(expectedStart);
            assertThat(span.end()).as("end of span %s", index).isEqualTo(expectedEnd);
            assertThat(span.score()).as("score of span %s", index)
                    .isCloseTo(expected.get("score").getAsDouble(), within(TOLERANCE));
        }
    }

    /** Returns settings that load this model without mapped or ignored labels. */
    OnnxPiiAnalyzerConfig.Builder analyzerConfig() {
        return OnnxPiiAnalyzerConfig.builder()
                .model(this.directory.resolve("model.onnx"))
                .tokenizer(this.directory.resolve("tokenizer.json"))
                .modelConfig(this.directory.resolve("config.json"))
                .timeout(Duration.ofMinutes(5));
    }

    /** Returns one analyzer for each window size and overlap, so that cases with the same settings share a model. */
    private OnnxPiiAnalyzer analyzer(int windowSize, int overlapSize) {
        return this.analyzers.computeIfAbsent(windowSize + "/" + overlapSize, key ->
                new OnnxPiiAnalyzer(analyzerConfig().windowSize(windowSize).overlapSize(overlapSize).build()));
    }

    private static long[] modelInputIds(TokenizedText tokens, TokenWindow window) {
        int prefixLength = tokens.prefixIds().length;
        int windowLength = window.end() - window.start();
        long[] ids = new long[prefixLength + windowLength + tokens.suffixIds().length];
        System.arraycopy(tokens.prefixIds(), 0, ids, 0, prefixLength);
        System.arraycopy(tokens.ids(), window.start(), ids, prefixLength, windowLength);
        System.arraycopy(tokens.suffixIds(), 0, ids, prefixLength + windowLength, tokens.suffixIds().length);
        return ids;
    }

    private static long[] toLongs(JsonArray values) {
        long[] result = new long[values.size()];
        for (int index = 0; index < result.length; index++) {
            result[index] = values.get(index).getAsLong();
        }
        return result;
    }

    @Override
    public void close() {
        try {
            this.analyzers.values().forEach(OnnxPiiAnalyzer::close);
            this.classifier.close();
        } finally {
            this.tokenizer.close();
        }
    }
}
