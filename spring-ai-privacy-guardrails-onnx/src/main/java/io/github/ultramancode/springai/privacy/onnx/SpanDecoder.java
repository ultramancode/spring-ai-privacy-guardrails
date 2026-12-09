package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PiiSpan;

/**
 * Turns the per-token predictions of one window into spans.
 *
 * <p>Consecutive tokens with the same label form one region, and a {@code B-} label always
 * starts a new region. A region's score is the mean of its token scores. This matches the
 * {@code simple} aggregation strategy of the Hugging Face token classification pipeline.
 * Whitespace at either end of a region is left out of the span.</p>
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
     * @param firstToken index of the window's first token within the text
     * @param labelIndexes predicted class of each token of the window
     * @param scores probability of the predicted class of each token of the window
     */
    void decodeWindow(
            String text, int[] starts, int[] ends, int firstToken, int[] labelIndexes, double[] scores,
            WindowSpans spans) {
        int tokenCount = labelIndexes.length;
        int regionStart = 0;
        for (int token = 1; token <= tokenCount; token++) {
            boolean continuesRegion = token < tokenCount
                    && !this.modelConfig.begins(labelIndexes[token])
                    && this.modelConfig.tag(labelIndexes[token])
                            .equals(this.modelConfig.tag(labelIndexes[regionStart]));
            if (continuesRegion) {
                continue;
            }
            String entityType = this.modelConfig.entityType(labelIndexes[regionStart]);
            if (entityType != null) {
                int start = starts[firstToken + regionStart];
                int end = ends[firstToken + token - 1];
                while (start < end && isSpace(text.charAt(start))) {
                    start++;
                }
                while (end > start && isSpace(text.charAt(end - 1))) {
                    end--;
                }
                if (end > start) {
                    double scoreSum = 0;
                    for (int index = regionStart; index < token; index++) {
                        scoreSum += scores[index];
                    }
                    // Rounding in the mean must not push the score past the valid range.
                    spans.add(new PiiSpan(entityType, start, end, Math.min(1.0, scoreSum / (token - regionStart))));
                }
            }
            regionStart = token;
        }
    }

    private static boolean isSpace(char character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character);
    }
}
