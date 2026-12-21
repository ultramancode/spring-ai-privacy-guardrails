package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PiiSpan;

/**
 * Turns the per-token predictions of one window into spans.
 *
 * <p>Consecutive tokens form one span when their labels are the same after the {@code B-}
 * or {@code I-} prefix is removed, such as {@code B-NAME} followed by {@code I-NAME}.
 * A {@code B-} label always starts a new span. A span's score is the mean of its token
 * scores. This matches the {@code simple} aggregation strategy of the Hugging Face token
 * classification pipeline. A span of {@code O} or of an ignored label is not reported.
 * A reported span does not include whitespace at either end.</p>
 */
final class SpanDecoder {

    private final ModelConfig modelConfig;

    SpanDecoder(ModelConfig modelConfig) {
        this.modelConfig = modelConfig;
    }

    /**
     * Adds the spans of one window to {@code spans}.
     *
     * @param starts UTF-16 start position of each token of the text
     * @param ends UTF-16 end position of each token of the text
     * @param windowFirstToken index of the window's first token within the text
     * @param labelIndexes predicted class of each token of the window
     * @param scores probability of the predicted class of each token of the window
     */
    void decodeWindow(
            String text, int[] starts, int[] ends, int windowFirstToken, int[] labelIndexes, double[] scores,
            WindowSpans spans) {
        int windowTokens = labelIndexes.length;
        int spanFirstToken = 0;
        for (int token = 1; token <= windowTokens; token++) {
            boolean continuesSpan = token < windowTokens
                    && !this.modelConfig.begins(labelIndexes[token])
                    && this.modelConfig.tag(labelIndexes[token])
                            .equals(this.modelConfig.tag(labelIndexes[spanFirstToken]));
            if (continuesSpan) {
                continue;
            }
            String entityType = this.modelConfig.entityType(labelIndexes[spanFirstToken]);
            if (entityType != null) {
                int start = starts[windowFirstToken + spanFirstToken];
                int end = ends[windowFirstToken + token - 1];
                while (start < end && isSpace(text.charAt(start))) {
                    start++;
                }
                while (end > start && isSpace(text.charAt(end - 1))) {
                    end--;
                }
                if (end > start) {
                    double scoreSum = 0;
                    for (int index = spanFirstToken; index < token; index++) {
                        scoreSum += scores[index];
                    }
                    spans.add(new PiiSpan(entityType, start, end, scoreSum / (token - spanFirstToken)));
                }
            }
            spanFirstToken = token;
        }
    }

    private static boolean isSpace(char character) {
        // isWhitespace misses no-break spaces. isSpaceChar misses tabs and line breaks.
        return Character.isWhitespace(character) || Character.isSpaceChar(character);
    }
}
