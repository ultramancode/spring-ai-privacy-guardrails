package io.github.ultramancode.springai.privacy.onnx.autoconfigure;

import io.github.ultramancode.springai.privacy.autoconfigure.PrivacyGuardrailsAutoConfiguration;
import io.github.ultramancode.springai.privacy.onnx.OnnxPiiAnalyzer;
import io.github.ultramancode.springai.privacy.onnx.OnnxPiiAnalyzerConfig;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.nio.file.Path;

/** Auto-configures the ONNX analyzer provider from local model files. */
@AutoConfiguration(before = PrivacyGuardrailsAutoConfiguration.class)
@EnableConfigurationProperties(OnnxPrivacyGuardrailsProperties.class)
public class OnnxPrivacyGuardrailsAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "spring.ai.privacy.onnx", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(OnnxPiiAnalyzer.class)
    OnnxPiiAnalyzer onnxPiiAnalyzer(OnnxPrivacyGuardrailsProperties properties) {
        OnnxPiiAnalyzerConfig.Builder config = OnnxPiiAnalyzerConfig.builder()
                .model(requireFile("model", properties.getModel()))
                .tokenizer(requireFile("tokenizer", properties.getTokenizer()))
                .modelConfig(requireFile("model-config", properties.getModelConfig()))
                .labelsToIgnore(properties.getLabelsToIgnore().toArray(String[]::new))
                .windowSize(properties.getWindowSize())
                .intraOpThreads(properties.getIntraOpThreads())
                .timeout(properties.getTimeout());
        properties.getLabelMapping().forEach(config::labelMapping);
        // When overlap-size is not set, the builder uses a quarter of the window size.
        if (properties.getOverlapSize() != null) {
            config.overlapSize(properties.getOverlapSize());
        }
        return new OnnxPiiAnalyzer(config.build());
    }

    private static Path requireFile(String property, Path file) {
        if (file == null) {
            throw new IllegalStateException("spring.ai.privacy.onnx." + property + " must be set");
        }
        return file;
    }
}
