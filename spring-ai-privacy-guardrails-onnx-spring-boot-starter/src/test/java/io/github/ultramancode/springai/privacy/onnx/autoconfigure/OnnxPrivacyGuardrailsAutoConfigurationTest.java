package io.github.ultramancode.springai.privacy.onnx.autoconfigure;

import io.github.ultramancode.springai.privacy.autoconfigure.PrivacyGuardrailsAutoConfiguration;
import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import io.github.ultramancode.springai.privacy.core.PrivacyProcessingLimits;
import io.github.ultramancode.springai.privacy.core.PrivacyService;
import io.github.ultramancode.springai.privacy.onnx.OnnxPiiAnalyzer;
import io.github.ultramancode.springai.privacy.onnx.OnnxPiiAnalyzerConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * Loads token-table.onnx of the ONNX analyzer module, which predicts a label from the word alone.
 * {@code alice} is NAME, {@code seoul} is CITY and {@code code} is CODE.
 */
class OnnxPrivacyGuardrailsAutoConfigurationTest {

    private static final Path MODELS = Path.of(System.getProperty("onnx.test.synthetic-models"));
    private static final Path MODEL = MODELS.resolve("token-table.onnx");
    private static final Path TOKENIZER = MODELS.resolve("tokenizer.json");
    private static final Path MODEL_CONFIG = MODELS.resolve("config.json");
    private static final String TEXT = "alice left seoul with code";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    OnnxPrivacyGuardrailsAutoConfiguration.class,
                    PrivacyGuardrailsAutoConfiguration.class
            ));

    /** The model accepts at most 64 tokens, so the default window size of 512 does not fit it. */
    private final ApplicationContextRunner enabledRunner = this.contextRunner.withPropertyValues(
            "spring.ai.privacy.onnx.enabled=true",
            "spring.ai.privacy.onnx.model=" + MODEL,
            "spring.ai.privacy.onnx.tokenizer=" + TOKENIZER,
            "spring.ai.privacy.onnx.model-config=" + MODEL_CONFIG,
            "spring.ai.privacy.onnx.window-size=64"
    );

    @Test
    void doesNotCreateAnalyzerUnlessEnabled() {
        this.contextRunner
                .withPropertyValues("spring.ai.privacy.onnx.model=" + MODEL)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(OnnxPiiAnalyzer.class)
                        .doesNotHaveBean(PrivacyService.class));
    }

    @Test
    void privacyServiceDetectsWithTheConfiguredModelAndLabels() {
        this.enabledRunner
                .withPropertyValues(
                        "spring.ai.privacy.onnx.label-mapping.NAME=PERSON",
                        "spring.ai.privacy.onnx.labels-to-ignore=CITY"
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(OnnxPiiAnalyzer.class);
                    assertThat(context.getBean(OnnxPiiAnalyzer.class).providerId()).isEqualTo("ONNX");
                    assertThat(detections(context.getBean(PrivacyService.class)))
                            .containsExactly("PERSON:alice", "CODE:code");
                });
    }

    @Test
    void mapsLabelWithSpaceWrittenInBrackets(@TempDir Path directory) throws IOException {
        Path modelConfig = directory.resolve("config.json");
        Files.writeString(modelConfig, Files.readString(MODEL_CONFIG).replace("-NAME", "-full name"));

        this.enabledRunner
                .withPropertyValues(
                        "spring.ai.privacy.onnx.model-config=" + modelConfig,
                        "spring.ai.privacy.onnx.label-mapping.[full name]=PERSON"
                )
                .run(context -> assertThat(detections(context.getBean(PrivacyService.class)))
                        .containsExactly("PERSON:alice", "CITY:seoul", "CODE:code"));
    }

    @Test
    void readsFilesFromPathsRelativeToTheWorkingDirectoryAndFromFileUris() {
        Path workingDirectory = Path.of("").toAbsolutePath();
        this.enabledRunner
                .withPropertyValues(
                        "spring.ai.privacy.onnx.model=" + workingDirectory.relativize(MODEL),
                        "spring.ai.privacy.onnx.tokenizer=" + TOKENIZER.toUri()
                )
                .run(context -> assertThat(context).hasSingleBean(OnnxPiiAnalyzer.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"model", "tokenizer", "model-config"})
    void failsAtStartupWhenFileIsNotSet(String property) {
        this.enabledRunner
                .withPropertyValues("spring.ai.privacy.onnx." + property + "=")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("spring.ai.privacy.onnx." + property + " must be set"));
    }

    @ParameterizedTest
    @CsvSource({
            "window-size=65, windowSize 65 exceeds",
            "overlap-size=64, overlapSize must be between",
            "intra-op-threads=0, intraOpThreads must be positive",
            "timeout=0s, timeout must be positive"
    })
    void passesExecutionSettingsToTheAnalyzer(String invalidSetting, String expectedMessage) {
        this.enabledRunner
                .withPropertyValues("spring.ai.privacy.onnx." + invalidSetting)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining(expectedMessage));
    }

    @Test
    void doesNotCreateAnalyzerWhenTheApplicationRegistersItsOwn() {
        this.enabledRunner
                .withBean("applicationAnalyzer", OnnxPiiAnalyzer.class,
                        () -> new OnnxPiiAnalyzer(OnnxPiiAnalyzerConfig.builder()
                                .providerId("APPLICATION")
                                .model(MODEL)
                                .tokenizer(TOKENIZER)
                                .modelConfig(MODEL_CONFIG)
                                .windowSize(64)
                                .build()))
                .run(context -> {
                    assertThat(context).hasSingleBean(OnnxPiiAnalyzer.class);
                    assertThat(context.getBean(OnnxPiiAnalyzer.class).providerId()).isEqualTo("APPLICATION");
                });
    }

    @Test
    void closesAnalyzerWithTheApplicationContext() {
        AtomicReference<OnnxPiiAnalyzer> analyzer = new AtomicReference<>();
        this.enabledRunner.run(context -> analyzer.set(context.getBean(OnnxPiiAnalyzer.class)));

        assertThatExceptionOfType(PrivacyGuardrailException.class).isThrownBy(() -> analyzer.get().analyze(
                TEXT, PiiAnalysisOptions.defaults(), PrivacyProcessingLimits.defaults()));
    }

    private static List<String> detections(PrivacyService service) {
        return service.analyze(TEXT).stream()
                .map(span -> span.entityType() + ":" + TEXT.substring(span.start(), span.end()))
                .toList();
    }
}
