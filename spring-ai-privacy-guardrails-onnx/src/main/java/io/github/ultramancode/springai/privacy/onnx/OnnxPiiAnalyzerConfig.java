package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.EntityTypeRegistry;
import io.github.ultramancode.springai.privacy.core.PiiProviderId;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Local model files and execution settings for {@link OnnxPiiAnalyzer}.
 *
 * <p>The three files come from one token classification model. {@code config.json}
 * must contain the {@code id2label} map that names each output class.</p>
 *
 * @param providerId provider ID of the analyzer, stored in its uppercase form. Analyzers that
 *                   run together need different provider IDs
 * @param model path to the ONNX model file
 * @param tokenizer path to the model's {@code tokenizer.json}
 * @param modelConfig path to the model's {@code config.json}
 * @param labelMapping entity type for each model label that is reported under another name.
 *                     A model label is written without its {@code B-} or {@code I-} prefix,
 *                     such as {@code NAME} for {@code B-NAME}. A label without an entry is
 *                     reported under its own name in uppercase. English letters and digits
 *                     are kept, and anything between them becomes one underscore. For example,
 *                     {@code first-name} is reported as {@code FIRST_NAME}. A label without an
 *                     English letter or digit is reported as {@code PII}
 * @param labelsToIgnore model labels whose detections are not reported
 * @param windowSize maximum number of tokens in one model input, including special tokens
 * @param overlapSize number of tokens shared by consecutive model inputs when a text needs
 *                    more than one
 * @param intraOpThreads number of CPU threads used within a model operation
 * @param timeout time after which one {@code analyze} or {@code analyzeSegments} call fails
 *                instead of starting another model run. Time spent waiting for another call to
 *                finish counts. A model run that has started is not cancelled. If it is the
 *                last one, the call returns its result even after this time
 */
public record OnnxPiiAnalyzerConfig(
        String providerId,
        Path model,
        Path tokenizer,
        Path modelConfig,
        Map<String, String> labelMapping,
        Set<String> labelsToIgnore,
        int windowSize,
        int overlapSize,
        int intraOpThreads,
        Duration timeout
) {

    /** Default provider ID. */
    public static final String DEFAULT_PROVIDER_ID = "ONNX";

    /** Default maximum number of tokens in one model input. */
    public static final int DEFAULT_WINDOW_SIZE = 512;

    /** Default number of CPU threads used within a model operation. */
    public static final int DEFAULT_INTRA_OP_THREADS = 2;

    /** Default timeout of one analysis call. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    /**
     * Validates the settings.
     *
     * @throws NullPointerException if a file, the label mapping, the labels to ignore or the
     *                              timeout is null
     * @throws IllegalArgumentException if the provider ID is not valid, a value is out of range,
     *                                  a label is blank, a label is both mapped and ignored,
     *                                  or an entity type is not a valid entity label
     */
    public OnnxPiiAnalyzerConfig {
        providerId = PiiProviderId.canonicalize(providerId);
        Objects.requireNonNull(model, "model must not be null");
        Objects.requireNonNull(tokenizer, "tokenizer must not be null");
        Objects.requireNonNull(modelConfig, "modelConfig must not be null");
        labelMapping = copyLabelMapping(labelMapping);
        labelsToIgnore = copyLabelsToIgnore(labelsToIgnore, labelMapping);
        if (windowSize < 1) {
            throw new IllegalArgumentException("windowSize must be positive");
        }
        if (overlapSize < 0 || overlapSize >= windowSize) {
            throw new IllegalArgumentException("overlapSize must be between 0 and windowSize - 1");
        }
        if (intraOpThreads < 1) {
            throw new IllegalArgumentException("intraOpThreads must be positive");
        }
        Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /**
     * Creates a builder initialized with the default execution settings.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    private static Map<String, String> copyLabelMapping(Map<String, String> labelMapping) {
        Objects.requireNonNull(labelMapping, "labelMapping must not be null");
        Map<String, String> copy = new LinkedHashMap<>();
        labelMapping.forEach((label, entityType) -> {
            if (label == null || label.isBlank()) {
                throw new IllegalArgumentException("labelMapping must not contain a blank model label");
            }
            copy.put(label, EntityTypeRegistry.requireValidEntityType(entityType));
        });
        return Collections.unmodifiableMap(copy);
    }

    private static Set<String> copyLabelsToIgnore(Set<String> labelsToIgnore, Map<String, String> labelMapping) {
        Objects.requireNonNull(labelsToIgnore, "labelsToIgnore must not be null");
        Set<String> copy = new LinkedHashSet<>();
        for (String label : labelsToIgnore) {
            if (label == null || label.isBlank()) {
                throw new IllegalArgumentException("labelsToIgnore must not contain a blank model label");
            }
            if (labelMapping.containsKey(label)) {
                throw new IllegalArgumentException("model label '" + label + "' is both mapped and ignored");
            }
            copy.add(label);
        }
        return Collections.unmodifiableSet(copy);
    }

    @Override
    public String toString() {
        return "OnnxPiiAnalyzerConfig[providerId=" + providerId
                + ", model=<local>, tokenizer=<local>, modelConfig=<local>, labelMapping="
                + labelMapping + ", labelsToIgnore=" + labelsToIgnore
                + ", windowSize=" + windowSize + ", overlapSize=" + overlapSize
                + ", intraOpThreads=" + intraOpThreads + ", timeout=" + timeout + "]";
    }

    /** Builds immutable {@link OnnxPiiAnalyzerConfig} instances. */
    public static final class Builder {

        private String providerId = DEFAULT_PROVIDER_ID;
        private Path model;
        private Path tokenizer;
        private Path modelConfig;
        private final Map<String, String> labelMapping = new LinkedHashMap<>();
        private final Set<String> labelsToIgnore = new LinkedHashSet<>();
        private int windowSize = DEFAULT_WINDOW_SIZE;
        /** Null when not set. In that case {@link #build()} uses a quarter of the window size. */
        private Integer overlapSize;
        private int intraOpThreads = DEFAULT_INTRA_OP_THREADS;
        private Duration timeout = DEFAULT_TIMEOUT;

        private Builder() {
        }

        /**
         * Sets the provider ID. Give each analyzer its own ID when several run together.
         *
         * @param providerId provider ID accepted by {@link PiiProviderId#canonicalize(String)}.
         *                   Defaults to {@value OnnxPiiAnalyzerConfig#DEFAULT_PROVIDER_ID}
         * @return this builder
         */
        public Builder providerId(String providerId) {
            this.providerId = providerId;
            return this;
        }

        /**
         * Sets the ONNX model file.
         *
         * @param model path to the ONNX model file
         * @return this builder
         */
        public Builder model(Path model) {
            this.model = model;
            return this;
        }

        /**
         * Sets the tokenizer file.
         *
         * @param tokenizer path to the model's {@code tokenizer.json}
         * @return this builder
         */
        public Builder tokenizer(Path tokenizer) {
            this.tokenizer = tokenizer;
            return this;
        }

        /**
         * Sets the model configuration file.
         *
         * @param modelConfig path to the model's {@code config.json}
         * @return this builder
         */
        public Builder modelConfig(Path modelConfig) {
            this.modelConfig = modelConfig;
            return this;
        }

        /**
         * Reports detections of one model label under the given entity type.
         * Each call adds one label. A label that is not mapped is reported under its own name.
         *
         * @param label model label without its {@code B-} or {@code I-} prefix
         * @param entityType entity type reported for that label
         * @return this builder
         */
        public Builder labelMapping(String label, String entityType) {
            this.labelMapping.put(label, entityType);
            return this;
        }

        /**
         * Adds model labels whose detections are not reported.
         * Labels from earlier calls are kept.
         *
         * @param labels model labels without their {@code B-} or {@code I-} prefix
         * @return this builder
         */
        public Builder labelsToIgnore(String... labels) {
            Collections.addAll(this.labelsToIgnore, Objects.requireNonNull(labels, "labels must not be null"));
            return this;
        }

        /**
         * Sets the maximum number of tokens in one model input, including special tokens.
         *
         * @param windowSize positive token count that the model accepts
         * @return this builder
         */
        public Builder windowSize(int windowSize) {
            this.windowSize = windowSize;
            return this;
        }

        /**
         * Sets the number of tokens shared by consecutive model inputs.
         * Without this call the value is a quarter of the window size.
         *
         * @param overlapSize token count from 0 to {@code windowSize - 1}. Creating the analyzer also
         *                    requires it to be smaller than {@code windowSize} minus the special tokens
         *                    that the tokenizer adds, usually two
         * @return this builder
         */
        public Builder overlapSize(int overlapSize) {
            this.overlapSize = overlapSize;
            return this;
        }

        /**
         * Sets the number of CPU threads used within a model operation.
         *
         * @param intraOpThreads positive thread count
         * @return this builder
         */
        public Builder intraOpThreads(int intraOpThreads) {
            this.intraOpThreads = intraOpThreads;
            return this;
        }

        /**
         * Sets the timeout of one analysis call. A model run that has started is not cancelled.
         *
         * @param timeout positive duration
         * @return this builder
         */
        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        /**
         * Validates the accumulated values and creates immutable settings.
         *
         * @return validated settings
         * @throws NullPointerException if a file is not set or the timeout is null
         * @throws IllegalArgumentException if the provider ID is not valid, a value is out of range,
         *                                  a label is blank, a label is both mapped and ignored,
         *                                  or an entity type is not a valid entity label
         */
        public OnnxPiiAnalyzerConfig build() {
            return new OnnxPiiAnalyzerConfig(
                    this.providerId,
                    this.model,
                    this.tokenizer,
                    this.modelConfig,
                    this.labelMapping,
                    this.labelsToIgnore,
                    this.windowSize,
                    this.overlapSize != null ? this.overlapSize : this.windowSize / 4,
                    this.intraOpThreads,
                    this.timeout
            );
        }
    }
}
