package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PiiSpan;
import io.github.ultramancode.springai.privacy.core.PrivacyFailureCode;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WindowSpansTest {

    @Test
    void keepsASpanThatSeveralWindowsReportOnceWithItsHighestScore() {
        WindowSpans spans = new WindowSpans(10);
        spans.add(new PiiSpan("PERSON", 8, 19, 0.6));
        spans.add(new PiiSpan("PERSON", 8, 19, 0.9));
        spans.add(new PiiSpan("PERSON", 8, 19, 0.7));

        assertThat(spans.inTextOrder()).containsExactly(new PiiSpan("PERSON", 8, 19, 0.9));
    }

    @Test
    void keepsOverlappingSpansThatDifferInRangeOrEntityType() {
        // One window saw only the first word of a name. Another window read the same range as a place.
        PiiSpan part = new PiiSpan("PERSON", 8, 13, 0.99);
        PiiSpan whole = new PiiSpan("PERSON", 8, 19, 0.6);
        PiiSpan otherType = new PiiSpan("LOCATION", 8, 19, 0.5);
        WindowSpans spans = new WindowSpans(10);
        spans.add(whole);
        spans.add(part);
        spans.add(otherType);

        assertThat(spans.inTextOrder()).containsExactly(part, whole, otherType);
    }

    @Test
    void returnsSpansInTextOrder() {
        PiiSpan later = new PiiSpan("PERSON", 10, 15, 0.9);
        PiiSpan earlier = new PiiSpan("LOCATION", 0, 5, 0.8);
        PiiSpan longerAtSameStart = new PiiSpan("LOCATION", 0, 9, 0.7);
        WindowSpans spans = new WindowSpans(10);
        spans.add(later);
        spans.add(longerAtSameStart);
        spans.add(earlier);

        assertThat(spans.inTextOrder()).containsExactly(earlier, longerAtSameStart, later);
    }

    @Test
    void failsAtTheFirstSpanPastTheLimit() {
        WindowSpans spans = new WindowSpans(2);
        spans.add(new PiiSpan("PERSON", 0, 5, 0.9));
        spans.add(new PiiSpan("PERSON", 6, 9, 0.9));
        // A span that is already present does not count again.
        spans.add(new PiiSpan("PERSON", 0, 5, 0.95));

        assertThatThrownBy(() -> spans.add(new PiiSpan("LOCATION", 0, 5, 0.9)))
                .isInstanceOfSatisfying(PrivacyGuardrailException.class, failure ->
                        assertThat(failure.code()).isEqualTo(PrivacyFailureCode.PAYLOAD_LIMIT_EXCEEDED));
        assertThat(spans.inTextOrder()).containsExactly(
                new PiiSpan("PERSON", 0, 5, 0.95),
                new PiiSpan("PERSON", 6, 9, 0.9));
    }
}
