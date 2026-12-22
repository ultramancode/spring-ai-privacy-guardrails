package io.github.ultramancode.springai.privacy.onnx.autoconfigure;

import io.github.ultramancode.springai.privacy.onnx.OnnxPiiAnalyzerConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Configuration for the ONNX analyzer provider. */
@ConfigurationProperties("spring.ai.privacy.onnx")
public class OnnxPrivacyGuardrailsProperties {

    /** Whether the ONNX analyzer is enabled. */
    private boolean enabled = false;
    /** Path to the ONNX model file. */
    private Path model;
    /** Path to the model's tokenizer.json. */
    private Path tokenizer;
    /** Path to the model's config.json. */
    private Path modelConfig;
    /** Model label to entity type mappings. A label without a mapping is reported under its own name. */
    private Map<String, String> labelMapping = new LinkedHashMap<>();
    /** Model labels whose detections are not reported. */
    private Set<String> labelsToIgnore = new LinkedHashSet<>();
    /** Maximum number of tokens in one model input, including special tokens. */
    private int windowSize = OnnxPiiAnalyzerConfig.DEFAULT_WINDOW_SIZE;
    /** Number of tokens shared by consecutive model inputs. Defaults to a quarter of the window size. */
    private Integer overlapSize;
    /** Number of CPU threads used within a model operation. */
    private int intraOpThreads = OnnxPiiAnalyzerConfig.DEFAULT_INTRA_OP_THREADS;
    /** Timeout of one analysis call. A model run that has started is not cancelled. */
    private Duration timeout = OnnxPiiAnalyzerConfig.DEFAULT_TIMEOUT;

    public boolean isEnabled() {
        return this.enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Path getModel() {
        return this.model;
    }

    public void setModel(Path model) {
        this.model = model;
    }

    public Path getTokenizer() {
        return this.tokenizer;
    }

    public void setTokenizer(Path tokenizer) {
        this.tokenizer = tokenizer;
    }

    public Path getModelConfig() {
        return this.modelConfig;
    }

    public void setModelConfig(Path modelConfig) {
        this.modelConfig = modelConfig;
    }

    public Map<String, String> getLabelMapping() {
        return this.labelMapping;
    }

    public void setLabelMapping(Map<String, String> labelMapping) {
        this.labelMapping = labelMapping;
    }

    public Set<String> getLabelsToIgnore() {
        return this.labelsToIgnore;
    }

    public void setLabelsToIgnore(Set<String> labelsToIgnore) {
        this.labelsToIgnore = labelsToIgnore;
    }

    public int getWindowSize() {
        return this.windowSize;
    }

    public void setWindowSize(int windowSize) {
        this.windowSize = windowSize;
    }

    public Integer getOverlapSize() {
        return this.overlapSize;
    }

    public void setOverlapSize(Integer overlapSize) {
        this.overlapSize = overlapSize;
    }

    public int getIntraOpThreads() {
        return this.intraOpThreads;
    }

    public void setIntraOpThreads(int intraOpThreads) {
        this.intraOpThreads = intraOpThreads;
    }

    public Duration getTimeout() {
        return this.timeout;
    }

    public void setTimeout(Duration timeout) {
        this.timeout = timeout;
    }
}
