package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PiiSpan;
import io.github.ultramancode.springai.privacy.core.PrivacyFailureCode;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import io.github.ultramancode.springai.privacy.core.PrivacyPhase;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spans collected from the windows of one text.
 *
 * <p>Windows share tokens, so two windows can report the same span. Such a span is kept once,
 * with its highest score. Spans that only overlap are all kept, with their own scores.
 * {@code PrivacyService} applies score floors to each of them and then resolves the overlap,
 * as it does for overlapping spans of any analyzer.</p>
 */
final class WindowSpans {

    private static final Comparator<PiiSpan> BY_POSITION =
            Comparator.comparingInt(PiiSpan::start).thenComparingInt(PiiSpan::end);

    private final Map<SpanKey, PiiSpan> spans = new LinkedHashMap<>();
    private final int maxSpans;

    /**
     * @param maxSpans number of distinct spans that may be collected
     */
    WindowSpans(int maxSpans) {
        this.maxSpans = maxSpans;
    }

    /**
     * Adds a span unless the same entity type and range is already present with a higher score.
     *
     * @throws PrivacyGuardrailException if the span would be one more than {@code maxSpans}
     */
    void add(PiiSpan span) {
        SpanKey key = new SpanKey(span.entityType(), span.start(), span.end());
        PiiSpan existing = this.spans.get(key);
        if (existing == null && this.spans.size() >= this.maxSpans) {
            throw new PrivacyGuardrailException(
                    PrivacyFailureCode.PAYLOAD_LIMIT_EXCEEDED,
                    PrivacyPhase.ANALYSIS,
                    "ONNX analyzer result exceeded the configured span limit"
            );
        }
        if (existing == null || span.score() > existing.score()) {
            this.spans.put(key, span);
        }
    }

    /** Returns the spans ordered by start and then end. Spans with the same range keep the order they were added in. */
    List<PiiSpan> inTextOrder() {
        List<PiiSpan> ordered = new ArrayList<>(this.spans.values());
        ordered.sort(BY_POSITION);
        return ordered;
    }

    private record SpanKey(String entityType, int start, int end) {
    }
}
