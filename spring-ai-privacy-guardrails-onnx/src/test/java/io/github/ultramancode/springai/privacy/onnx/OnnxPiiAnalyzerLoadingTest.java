package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PiiSpan;
import io.github.ultramancode.springai.privacy.core.PrivacyProcessingLimits;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class OnnxPiiAnalyzerLoadingTest {

    @TempDir Path tempPath;

    @Test
    void rejectsAModelWithAFixedSequenceLength() {
        assertLoadFailure(SyntheticModel.config("fixed-sequence.onnx"),
                "ONNX model input 'input_ids' has a fixed sequence length of 8. "
                        + "Export the model with a dynamic sequence axis");
    }

    @Test
    void rejectsAModelWithAFixedBatchSizeOtherThanOne() {
        assertLoadFailure(SyntheticModel.config("fixed-batch.onnx"),
                "ONNX model input 'input_ids' has a fixed batch size of 2. The batch size must be 1 or dynamic");
    }

    @Test
    void rejectsAModelInputThatTheAnalyzerCannotFill() {
        assertLoadFailure(SyntheticModel.config("unsupported-input.onnx"),
                "ONNX model input 'position_ids' is not supported. "
                        + "Supported inputs are input_ids, attention_mask and token_type_ids");
    }

    @Test
    void rejectsAModelWithoutAnInputIdsInput() {
        assertLoadFailure(SyntheticModel.config("missing-input-ids.onnx"),
                "ONNX model must have an input named input_ids");
    }

    @Test
    void rejectsAnOutputWithoutASequenceAxis() {
        // A text classification model returns one row of scores for the whole text, not one for each token.
        assertLoadFailure(SyntheticModel.config("sequence-classification.onnx"),
                "ONNX model output 'logits' must have the shape [batch, sequence, labels]");
    }

    @Test
    void rejectsSeveralOutputsWhenNoneIsNamedLogits() {
        assertLoadFailure(SyntheticModel.config("two-unnamed-outputs.onnx"),
                "ONNX model must have an output named logits or exactly one output");
    }

    @Test
    void rejectsALabelCountThatDiffersFromTheModelOutput() throws IOException {
        Path config = writeConfig("""
                {"id2label": {"0": "O", "1": "B-NAME", "2": "I-NAME"}}
                """);
        // SyntheticModel.config() maps CITY, which this config.json does not have.
        OnnxPiiAnalyzerConfig.Builder nameOnly = OnnxPiiAnalyzerConfig.builder()
                .model(SyntheticModel.file("token-table.onnx"))
                .tokenizer(SyntheticModel.file("tokenizer.json"))
                .modelConfig(config);
        assertLoadFailure(nameOnly, "ONNX model output 'logits' has 7 classes but config.json id2label names 3");
    }

    @Test
    void rejectsALabelSettingForALabelThatTheModelDoesNotHave() {
        assertLoadFailure(SyntheticModel.config().labelMapping("PERSON_NAME", "PERSON"),
                "labelMapping contains 'PERSON_NAME', which is not a label of the ONNX model"
                        + ". The model's labels are CITY, CODE, NAME");
        // A label is written without its prefix.
        assertLoadFailure(SyntheticModel.config().labelMapping("B-NAME", "PERSON"),
                "labelMapping contains 'B-NAME', which is not a label of the ONNX model"
                        + ". The model's labels are CITY, CODE, NAME");
        assertLoadFailure(SyntheticModel.config().labelMapping("O", "PERSON"),
                "labelMapping contains 'O', which is not a label of the ONNX model"
                        + ". The model's labels are CITY, CODE, NAME");
        assertLoadFailure(SyntheticModel.config().labelsToIgnore("TIME"),
                "labelsToIgnore contains 'TIME', which is not a label of the ONNX model"
                        + ". The model's labels are CITY, CODE, NAME");
    }

    @Test
    void rejectsLabelsThatDoNotUseTheBioScheme() throws IOException {
        Path config = writeConfig("""
                {"id2label": {"0": "O", "1": "B-NAME", "2": "I-NAME", "3": "E-NAME", "4": "S-NAME",
                              "5": "B-CITY", "6": "I-CITY"}}
                """);
        assertLoadFailure(SyntheticModel.config().modelConfig(config),
                "ONNX model labels must use the BIO scheme. 'E-NAME' has an unsupported prefix");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "not json|ONNX model config.json could not be read",
            "{}|ONNX model config.json must contain an id2label map",
            "{\"id2label\": []}|ONNX model config.json must contain an id2label map",
            "{\"id2label\": {}}|ONNX model config.json has an empty id2label map",
            "{\"id2label\": {\"0\": \"O\", \"2\": \"B-NAME\"}}"
                    + "|ONNX model config.json id2label must name every class index from 0 to 1",
            "{\"id2label\": {\"0\": \"O\", \"1\": 7}}"
                    + "|ONNX model config.json id2label must name every class index from 0 to 1",
            "{\"id2label\": {\"0\": \"O\", \"1\": \"B-\"}}|ONNX model config.json id2label contains an empty label"
    })
    void rejectsAConfigFileWithoutUsableLabels(String content, String message) throws IOException {
        assertLoadFailure(SyntheticModel.config().modelConfig(writeConfig(content)), message);
    }

    @Test
    void rejectsAWindowLargerThanTheModelsPositionLimit() {
        // config.json of the synthetic model declares max_position_embeddings of 64.
        assertLoadFailure(SyntheticModel.config().windowSize(65),
                "windowSize 65 exceeds the model's max_position_embeddings of 64");
    }

    @Test
    void rejectsAWindowThatLeavesNoRoomBeyondTheOverlapAndSpecialTokens() {
        // The tokenizer adds [CLS] and [SEP], so a window of 6 tokens holds 4 text tokens.
        assertLoadFailure(SyntheticModel.config().windowSize(6).overlapSize(4),
                "windowSize must exceed overlapSize plus the 2 special tokens that the tokenizer adds");
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(
                SyntheticModel.config().windowSize(6).overlapSize(3).build())) {
            assertThat(analyzer.providerId()).isEqualTo("ONNX");
        }
    }

    @Test
    void rejectsMissingOrUnreadableFiles() throws IOException {
        Path missing = this.tempPath.resolve("missing");
        assertLoadFailure(SyntheticModel.config().model(missing), "ONNX model file was not found");
        assertLoadFailure(SyntheticModel.config().tokenizer(missing), "ONNX model tokenizer.json was not found");
        assertLoadFailure(SyntheticModel.config().modelConfig(missing), "ONNX model config.json was not found");

        Path notAModel = Files.writeString(this.tempPath.resolve("model.onnx"), "not a model");
        assertLoadFailure(SyntheticModel.config().model(notAModel), "ONNX model file could not be loaded");
        Path notATokenizer = Files.writeString(this.tempPath.resolve("tokenizer.json"), "{\"model\": 1}");
        assertLoadFailure(SyntheticModel.config().tokenizer(notATokenizer),
                "ONNX model tokenizer.json could not be loaded");
    }

    @Test
    void failureMessagesDoNotContainFilePaths() {
        Path missing = this.tempPath.resolve("secret-directory").resolve("model.onnx");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new OnnxPiiAnalyzer(SyntheticModel.config().model(missing).build()))
                .withMessageNotContaining("secret-directory")
                .withNoCause();
    }

    @Test
    void readsLabelsWithoutAPrefixAsContinuingTheSameLabel() throws IOException {
        // A label without a B- prefix continues the span before it when the label is the same.
        // So the second alice joins "alice smith", and tail (I-CODE) joins code (CODE).
        Path config = writeConfig("""
                {"id2label": {"0": "O", "1": "NAME", "2": "NAME", "3": "CITY", "4": "CITY",
                              "5": "CODE", "6": "I-CODE"}}
                """);
        String text = "alice smith alice code tail seoul city";
        OnnxPiiAnalyzerConfig analyzerConfig = SyntheticModel.config()
                .modelConfig(config)
                .labelMapping("CODE", "EMPLOYEE_ID")
                .build();
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(analyzerConfig)) {
            List<PiiSpan> spans = analyzer.analyze(
                    text, PiiAnalysisOptions.defaults(), PrivacyProcessingLimits.defaults());

            assertThat(spans).extracting(span -> span.entityType() + ":" + text.substring(span.start(), span.end()))
                    .containsExactly("PERSON:alice smith alice", "EMPLOYEE_ID:code tail", "LOCATION:seoul city");
        }
    }

    @Test
    void convertsALabelWithoutAMappingIntoAnEntityType() throws IOException {
        // English letters and digits are kept in uppercase, and anything between them becomes one underscore.
        // A label without an English letter or digit, like the Korean one here, is reported as PII.
        Path config = writeConfig("""
                {"id2label": {"0": "O", "1": "B-first-name", "2": "I-first-name", "3": "B-city.name",
                              "4": "I-city.name", "5": "B-\ucf54\ub4dc", "6": "I-\ucf54\ub4dc"}}
                """);
        String text = "alice smith went to seoul city with code tail";
        OnnxPiiAnalyzerConfig analyzerConfig = OnnxPiiAnalyzerConfig.builder()
                .model(SyntheticModel.file("token-table.onnx"))
                .tokenizer(SyntheticModel.file("tokenizer.json"))
                .modelConfig(config)
                .build();
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(analyzerConfig)) {
            List<PiiSpan> spans = analyzer.analyze(
                    text, PiiAnalysisOptions.defaults(), PrivacyProcessingLimits.defaults());

            assertThat(spans).extracting(span -> span.entityType() + ":" + text.substring(span.start(), span.end()))
                    .containsExactly("FIRST_NAME:alice smith", "CITY_NAME:seoul city", "PII:code tail");
        }
    }

    private Path writeConfig(String content) throws IOException {
        return Files.writeString(Files.createTempFile(this.tempPath, "config", ".json"), content);
    }

    private static void assertLoadFailure(OnnxPiiAnalyzerConfig.Builder config, String message) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new OnnxPiiAnalyzer(config.build()))
                .withMessage(message)
                .withNoCause();
    }
}
