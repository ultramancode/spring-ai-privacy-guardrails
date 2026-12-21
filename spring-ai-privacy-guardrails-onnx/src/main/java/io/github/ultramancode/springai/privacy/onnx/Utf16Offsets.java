package io.github.ultramancode.springai.privacy.onnx;

/**
 * Converts positions counted in Unicode code points to {@link String} positions.
 * The tokenizer counts code points, while a {@link String} counts UTF-16 code units.
 * The two differ after a character outside the Basic Multilingual Plane, such as an emoji.
 */
final class Utf16Offsets {

    private final int codePointCount;
    /** UTF-16 position of each code point position up to the end of the text, or null when the two are equal. */
    private final int[] utf16Positions;

    private Utf16Offsets(int codePointCount, int[] utf16Positions) {
        this.codePointCount = codePointCount;
        this.utf16Positions = utf16Positions;
    }

    static Utf16Offsets of(String text) {
        int codePointCount = text.codePointCount(0, text.length());
        if (codePointCount == text.length()) {
            return new Utf16Offsets(codePointCount, null);
        }
        int[] utf16Positions = new int[codePointCount + 1];
        int utf16Position = 0;
        for (int codePointPosition = 0; codePointPosition < codePointCount; codePointPosition++) {
            utf16Positions[codePointPosition] = utf16Position;
            utf16Position += Character.charCount(text.codePointAt(utf16Position));
        }
        utf16Positions[codePointCount] = utf16Position;
        return new Utf16Offsets(codePointCount, utf16Positions);
    }

    int toUtf16(int codePointPosition) {
        if (codePointPosition < 0 || codePointPosition > this.codePointCount) {
            throw new IllegalStateException("tokenizer returned a position outside the text");
        }
        return this.utf16Positions == null ? codePointPosition : this.utf16Positions[codePointPosition];
    }
}
