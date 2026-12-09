package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PiiAnalyzer;
import io.github.ultramancode.springai.privacy.core.PiiSpan;
import io.github.ultramancode.springai.privacy.core.PrivacyFailureCode;
import io.github.ultramancode.springai.privacy.core.PrivacyFailureSanitizer;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import io.github.ultramancode.springai.privacy.core.PrivacyPhase;
import io.github.ultramancode.springai.privacy.core.PrivacyProcessingLimits;
import io.github.ultramancode.springai.privacy.onnx.TextTokenizer.TokenizedText;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * In-process PII analyzer backed by an ONNX token classification model.
 *
 * <p>The model labels each token with the BIO scheme, and the analyzer joins consecutive
 * tokens of one label into a span. A span is reported under its label's own name unless
 * {@link OnnxPiiAnalyzerConfig#labelMapping()} names another entity type. Labels in
 * {@link OnnxPiiAnalyzerConfig#labelsToIgnore()} are not reported. The analysis language is not used.</p>
 *
 * <p>A text that does not fit in one model input is analyzed in overlapping windows. A span
 * that several windows report is returned once, with its highest score. Spans of different
 * windows can still overlap when the windows disagree about a range or an entity type.
 * {@link io.github.ultramancode.springai.privacy.core.PrivacyService} resolves them as it
 * resolves overlapping spans of any analyzer.</p>
 *
 * <p>Instances are thread-safe. Tokenization and model runs execute one at a time, and time
 * spent waiting counts against the timeout. Timeout and interruption checks stop further
 * work but do not cancel a model run that has already started. Call {@link #close()} to
 * release the tokenizer and the ONNX session.</p>
 */
public final class OnnxPiiAnalyzer implements PiiAnalyzer, AutoCloseable {

    private final String providerId;
    private final ModelConfig modelConfig;
    private final SpanDecoder spanDecoder;
    private final TextTokenizer tokenizer;
    private final TokenClassifier classifier;
    private final CallGate callGate;
    private final Set<String> trustedEntityTypes;
    /** Number of text tokens in a full window, which excludes the tokenizer's special tokens. */
    private final int windowTokenCount;
    private final int overlapSize;

    /**
     * Loads the model, its tokenizer and its labels.
     *
     * @param config local model files and execution settings
     * @throws IllegalArgumentException if a file cannot be loaded, the model's inputs or outputs
     *                                  are not supported, or the settings do not fit the model
     */
    public OnnxPiiAnalyzer(OnnxPiiAnalyzerConfig config) {
        this(config, System::nanoTime);
    }

    OnnxPiiAnalyzer(OnnxPiiAnalyzerConfig config, LongSupplier nanoClock) {
        Objects.requireNonNull(config, "config must not be null");
        this.providerId = config.providerId();
        this.callGate = new CallGate(config.timeout(), nanoClock);
        this.overlapSize = config.overlapSize();
        this.modelConfig = ModelConfig.load(
                config.modelConfig(), config.labelMapping(), config.labelsToIgnore());
        this.spanDecoder = new SpanDecoder(this.modelConfig);
        this.trustedEntityTypes = this.modelConfig.reportedEntityTypes();
        if (this.modelConfig.maxPositions().isPresent()
                && config.windowSize() > this.modelConfig.maxPositions().getAsInt()) {
            throw new IllegalArgumentException("windowSize " + config.windowSize()
                    + " exceeds the model's max_position_embeddings of "
                    + this.modelConfig.maxPositions().getAsInt());
        }
        this.tokenizer = new TextTokenizer(config.tokenizer());
        try {
            this.windowTokenCount = config.windowSize() - this.tokenizer.specialTokenCount();
            // Each window must hold at least one token beyond the overlap.
            if (this.windowTokenCount <= this.overlapSize) {
                throw new IllegalArgumentException("windowSize must exceed overlapSize plus the "
                        + this.tokenizer.specialTokenCount() + " special tokens that the tokenizer adds");
            }
            this.classifier = new TokenClassifier(config.model(), config.intraOpThreads(), this.modelConfig.size());
        } catch (RuntimeException | Error failure) {
            this.tokenizer.close();
            throw failure;
        }
    }

    @Override
    public String providerId() {
        return this.providerId;
    }

    @Override
    public Set<String> trustedEntityTypes() {
        return this.trustedEntityTypes;
    }

    @Override
    public List<PiiSpan> analyze(
            String text,
            PiiAnalysisOptions options,
            PrivacyProcessingLimits limits
    ) {
        Objects.requireNonNull(text, "text must not be null");
        Objects.requireNonNull(options, "options must not be null");
        Objects.requireNonNull(limits, "limits must not be null");
        if (text.isBlank()) {
            return List.of();
        }
        long deadline = this.callGate.newDeadline();
        try {
            return List.copyOf(analyzeText(text, limits.maxResultSpans(), deadline));
        } catch (PrivacyGuardrailException failure) {
            throw failure;
        } catch (Throwable failure) {
            throw executionFailure(failure);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p><strong>Implementation note:</strong> This implementation analyzes each text
     * independently. The timeout and the span limit apply to the whole batch.</p>
     */
    @Override
    public List<List<PiiSpan>> analyzeSegments(
            List<String> texts,
            PiiAnalysisOptions options,
            PrivacyProcessingLimits limits
    ) {
        Objects.requireNonNull(texts, "texts must not be null");
        Objects.requireNonNull(options, "options must not be null");
        Objects.requireNonNull(limits, "limits must not be null");
        if (texts.size() > limits.maxAnalysisSegments()) {
            throw new PrivacyGuardrailException(
                    PrivacyFailureCode.PAYLOAD_LIMIT_EXCEEDED,
                    PrivacyPhase.ANALYSIS,
                    "PII analysis exceeded the configured segment limit"
            );
        }
        for (String text : texts) {
            Objects.requireNonNull(text, "texts must not contain null values");
        }
        long deadline = this.callGate.newDeadline();
        try {
            List<List<PiiSpan>> results = new ArrayList<>(texts.size());
            int spanCount = 0;
            for (String text : texts) {
                if (text.isBlank()) {
                    results.add(List.of());
                    continue;
                }
                List<PiiSpan> spans = analyzeText(text, limits.maxResultSpans() - spanCount, deadline);
                spanCount += spans.size();
                results.add(List.copyOf(spans));
            }
            return List.copyOf(results);
        } catch (PrivacyGuardrailException failure) {
            throw failure;
        } catch (Throwable failure) {
            throw executionFailure(failure);
        }
    }

    private List<PiiSpan> analyzeText(String text, int maxSpans, long deadline) {
        TokenizedText tokens = this.callGate.run(deadline, () -> this.tokenizer.tokenize(text));
        int tokenCount = tokens.tokenCount();
        if (tokenCount == 0) {
            return List.of();
        }
        Utf16Offsets offsets = Utf16Offsets.of(text);
        int[] starts = new int[tokenCount];
        int[] ends = new int[tokenCount];
        for (int token = 0; token < tokenCount; token++) {
            starts[token] = offsets.toUtf16(tokens.starts()[token]);
            ends[token] = offsets.toUtf16(tokens.ends()[token]);
        }

        int labelCount = this.modelConfig.size();
        // Collecting stops with a failure as soon as one window adds a span past the limit.
        WindowSpans spans = new WindowSpans(maxSpans);
        for (TokenWindow window : TokenWindow.plan(tokenCount, this.windowTokenCount, this.overlapSize)) {
            float[] logits = this.callGate.run(
                    deadline, () -> this.classifier.classify(tokens, window.start(), window.end()));
            int windowTokens = window.end() - window.start();
            int[] labelIndexes = new int[windowTokens];
            double[] scores = new double[windowTokens];
            for (int token = 0; token < windowTokens; token++) {
                readPrediction(logits, token * labelCount, labelCount, token, labelIndexes, scores);
            }
            this.spanDecoder.decodeWindow(text, starts, ends, window.start(), labelIndexes, scores, spans);
        }
        return spans.inTextOrder();
    }

    /** Stores the most probable class of one token and that class's softmax probability. */
    private static void readPrediction(
            float[] logits, int offset, int labelCount, int token, int[] labelIndexes, double[] scores) {
        int bestIndex = 0;
        for (int index = 0; index < labelCount; index++) {
            float logit = logits[offset + index];
            if (!Float.isFinite(logit)) {
                throw new PrivacyGuardrailException(
                        PrivacyFailureCode.ANALYZER_RESPONSE_INVALID,
                        PrivacyPhase.ANALYSIS,
                        "ONNX model returned a non-finite score"
                );
            }
            if (logit > logits[offset + bestIndex]) {
                bestIndex = index;
            }
        }
        // Subtracting the largest logit prevents overflow without changing the softmax result.
        double exponentialSum = 0;
        for (int index = 0; index < labelCount; index++) {
            exponentialSum += Math.exp(logits[offset + index] - logits[offset + bestIndex]);
        }
        labelIndexes[token] = bestIndex;
        scores[token] = 1.0 / exponentialSum;
    }

    private static PrivacyGuardrailException executionFailure(Throwable failure) {
        return PrivacyFailureSanitizer.sanitize(
                failure,
                PrivacyFailureCode.ANALYZER_EXECUTION_FAILED,
                PrivacyPhase.ANALYSIS,
                "ONNX analyzer execution failed"
        );
    }

    /** Releases the tokenizer and the ONNX session. A later analysis call fails unless its text is blank. */
    @Override
    public void close() {
        this.callGate.close(() -> {
            try {
                this.classifier.close();
            } finally {
                this.tokenizer.close();
            }
        });
    }
}
