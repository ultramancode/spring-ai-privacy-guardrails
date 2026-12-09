package io.github.ultramancode.springai.privacy.onnx;

import java.util.ArrayList;
import java.util.List;

/** One model input within a tokenized text. The model reads tokens {@code start} to {@code end - 1}. */
record TokenWindow(int start, int end) {

    /**
     * Plans the windows of a text. Each window after the first starts with the last
     * {@code overlapSize} tokens of the window before it.
     *
     * @param tokenCount number of text tokens, at least one
     * @param windowTokenCount number of text tokens in a full window, greater than {@code overlapSize}
     * @param overlapSize number of tokens shared by consecutive windows
     */
    static List<TokenWindow> plan(int tokenCount, int windowTokenCount, int overlapSize) {
        List<TokenWindow> windows = new ArrayList<>();
        int step = windowTokenCount - overlapSize;
        for (int start = 0; ; start += step) {
            int end = Math.min(start + windowTokenCount, tokenCount);
            windows.add(new TokenWindow(start, end));
            if (end == tokenCount) {
                return windows;
            }
        }
    }
}
