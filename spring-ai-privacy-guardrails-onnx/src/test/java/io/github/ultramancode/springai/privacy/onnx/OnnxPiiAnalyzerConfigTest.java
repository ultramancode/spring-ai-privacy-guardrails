package io.github.ultramancode.springai.privacy.onnx;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OnnxPiiAnalyzerConfigTest {

    private static final Path MODEL = Path.of("private-directory", "model.onnx");
    private static final Path TOKENIZER = Path.of("private-directory", "tokenizer.json");
    private static final Path MODEL_CONFIG = Path.of("private-directory", "config.json");

    @Test
    void builderAppliesDefaults() {
        OnnxPiiAnalyzerConfig config = builder().build();

        assertThat(config.providerId()).isEqualTo("ONNX");
        assertThat(config.model()).isEqualTo(MODEL);
        assertThat(config.tokenizer()).isEqualTo(TOKENIZER);
        assertThat(config.modelConfig()).isEqualTo(MODEL_CONFIG);
        assertThat(config.labelMapping()).isEmpty();
        assertThat(config.labelsToIgnore()).isEmpty();
        assertThat(config.windowSize()).isEqualTo(512);
        assertThat(config.overlapSize()).isEqualTo(128);
        assertThat(config.intraOpThreads()).isEqualTo(2);
        assertThat(config.timeout()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void overlapDefaultsToAQuarterOfTheWindowSize() {
        assertThat(builder().windowSize(256).build().overlapSize()).isEqualTo(64);
        assertThat(builder().windowSize(130).build().overlapSize()).isEqualTo(32);
        assertThat(builder().windowSize(3).build().overlapSize()).isZero();
        // The order of the two calls does not matter, and an explicit value is kept, even 0.
        assertThat(builder().overlapSize(10).windowSize(256).build().overlapSize()).isEqualTo(10);
        assertThat(builder().windowSize(256).overlapSize(0).build().overlapSize()).isZero();
    }

    @Test
    void providerIdIsStoredInUppercase() {
        assertThat(builder().providerId("onnx-ko").build().providerId()).isEqualTo("ONNX-KO");
        assertThat(builder().providerId("Onnx_En2").build().providerId()).isEqualTo("ONNX_EN2");
    }

    @Test
    void rejectsAProviderIdThatCoreWouldReject() {
        for (String invalid : new String[] {null, "", " ", "onnx ko", "-onnx", "onnx-", "onnx--ko", "onnx.ko",
                "a".repeat(129)}) {
            assertThatIllegalArgumentException()
                    .as("provider ID %s", invalid)
                    .isThrownBy(() -> builder().providerId(invalid).build());
        }
        assertThat(builder().providerId("a".repeat(128)).build().providerId()).hasSize(128);
    }

    @Test
    void labelMappingKeepsInsertionOrderAndIsImmutable() {
        OnnxPiiAnalyzerConfig config = builder()
                .labelMapping("first_name", "PERSON")
                .labelMapping("city", "LOCATION")
                .build();

        assertThat(config.labelMapping()).containsExactly(
                Map.entry("first_name", "PERSON"), Map.entry("city", "LOCATION"));
        assertThatThrownBy(() -> config.labelMapping().put("email", "EMAIL_ADDRESS"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aBuiltConfigKeepsItsLabelsWhenTheBuilderChangesLater() {
        OnnxPiiAnalyzerConfig.Builder builder = builder().labelMapping("NAME", "PERSON").labelsToIgnore("time");
        OnnxPiiAnalyzerConfig config = builder.build();
        builder.labelMapping("email", "EMAIL_ADDRESS").labelsToIgnore("date");

        assertThat(config.labelMapping()).containsExactly(Map.entry("NAME", "PERSON"));
        assertThat(config.labelsToIgnore()).containsExactly("time");
    }

    @Test
    void rejectsMissingFilesAndTimeout() {
        assertThatNullPointerException().isThrownBy(() -> builder().model(null).build())
                .withMessage("model must not be null");
        assertThatNullPointerException().isThrownBy(() -> builder().tokenizer(null).build())
                .withMessage("tokenizer must not be null");
        assertThatNullPointerException().isThrownBy(() -> builder().modelConfig(null).build())
                .withMessage("modelConfig must not be null");
        assertThatNullPointerException().isThrownBy(() -> builder().timeout(null).build())
                .withMessage("timeout must not be null");
    }

    @Test
    void labelsToIgnoreKeepInsertionOrderAndAreImmutable() {
        // Calling it again keeps the earlier labels and does not repeat time.
        OnnxPiiAnalyzerConfig config = builder().labelsToIgnore("time", "quantity").labelsToIgnore("time").build();

        assertThat(config.labelsToIgnore()).containsExactly("time", "quantity");
        assertThatThrownBy(() -> config.labelsToIgnore().add("date"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsInvalidLabelSettings() {
        assertThatIllegalArgumentException().isThrownBy(() -> builder().labelMapping(" ", "PERSON").build())
                .withMessage("labelMapping must not contain a blank model label");
        // Entity types are uppercase. Model labels keep the model's spelling.
        assertThatIllegalArgumentException().isThrownBy(() -> builder().labelMapping("city", "location").build());
        assertThatIllegalArgumentException().isThrownBy(() -> builder().labelMapping("city", null).build());
        assertThatIllegalArgumentException().isThrownBy(() -> builder().labelsToIgnore("city", " ").build())
                .withMessage("labelsToIgnore must not contain a blank model label");
        assertThatNullPointerException().isThrownBy(() -> builder().labelsToIgnore((String[]) null))
                .withMessage("labels must not be null");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> builder().labelMapping("NAME", "PERSON").labelsToIgnore("NAME").build())
                .withMessage("model label 'NAME' is both mapped and ignored");
    }

    @Test
    void rejectsOutOfRangeExecutionSettings() {
        assertThatIllegalArgumentException().isThrownBy(() -> builder().windowSize(0).build())
                .withMessage("windowSize must be positive");
        assertThatIllegalArgumentException().isThrownBy(() -> builder().overlapSize(-1).build())
                .withMessage("overlapSize must be between 0 and windowSize - 1");
        assertThatIllegalArgumentException().isThrownBy(() -> builder().windowSize(16).overlapSize(16).build())
                .withMessage("overlapSize must be between 0 and windowSize - 1");
        assertThatIllegalArgumentException().isThrownBy(() -> builder().intraOpThreads(0).build())
                .withMessage("intraOpThreads must be positive");
        assertThatIllegalArgumentException().isThrownBy(() -> builder().timeout(Duration.ZERO).build())
                .withMessage("timeout must be positive");
        assertThatIllegalArgumentException().isThrownBy(() -> builder().timeout(Duration.ofMillis(-1)).build())
                .withMessage("timeout must be positive");
    }

    @Test
    void toStringHidesFilePaths() {
        assertThat(builder().labelMapping("NAME", "PERSON").build().toString())
                .doesNotContain("private-directory")
                .contains("providerId=ONNX", "windowSize=512", "NAME=PERSON");
    }

    private static OnnxPiiAnalyzerConfig.Builder builder() {
        return OnnxPiiAnalyzerConfig.builder()
                .model(MODEL)
                .tokenizer(TOKENIZER)
                .modelConfig(MODEL_CONFIG);
    }
}
