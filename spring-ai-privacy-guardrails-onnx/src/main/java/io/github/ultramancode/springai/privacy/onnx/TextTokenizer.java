package io.github.ultramancode.springai.privacy.onnx;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.djl.huggingface.tokenizers.jni.CharSpan;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/**
 * Tokenizes a whole text with the model's tokenizer.json.
 * The analyzer splits the tokens into windows and builds each model input itself,
 * so truncation and padding saved in the file are turned off.
 */
final class TextTokenizer implements AutoCloseable {

    private final HuggingFaceTokenizer tokenizer;
    private final int specialTokenCount;

    TextTokenizer(Path tokenizerPath) {
        if (!Files.isRegularFile(tokenizerPath)) {
            throw new IllegalArgumentException("ONNX model tokenizer.json was not found");
        }
        HuggingFaceTokenizer loadedTokenizer = null;
        // Only tokenizer.json is passed to DJL, not tokenizer_config.json. With the latter, DJL can change
        // the text in Java before tokenizing, such as adding a leading space, and the token positions
        // then count characters of the changed text instead of the original.
        try (InputStream input = Files.newInputStream(tokenizerPath)) {
            loadedTokenizer = HuggingFaceTokenizer.newInstance(input, Map.of(
                    "padding", "false",
                    "truncation", "false",
                    "addSpecialTokens", "true"));
            // An empty text gives only the special tokens, such as [CLS] and [SEP].
            this.specialTokenCount = loadedTokenizer.encode("").getIds().length;
            this.tokenizer = loadedTokenizer;
        } catch (IOException | RuntimeException failure) {
            if (loadedTokenizer != null) {
                loadedTokenizer.close();
            }
            throw new IllegalArgumentException("ONNX model tokenizer.json could not be loaded");
        }
    }

    /** Returns the number of special tokens that the tokenizer adds to one model input. */
    int specialTokenCount() {
        return this.specialTokenCount;
    }

    TokenizedText tokenize(String text) {
        Encoding encoding = this.tokenizer.encode(withoutUnpairedSurrogates(text));
        long[] ids = encoding.getIds();
        long[] typeIds = encoding.getTypeIds();
        long[] specialTokenMask = encoding.getSpecialTokenMask();
        CharSpan[] spans = encoding.getCharTokenSpans();

        // Special tokens surround the text tokens, as in [CLS] text [SEP].
        int contentStart = 0;
        while (contentStart < ids.length && specialTokenMask[contentStart] == 1) {
            contentStart++;
        }
        int contentEnd = ids.length;
        while (contentEnd > contentStart && specialTokenMask[contentEnd - 1] == 1) {
            contentEnd--;
        }
        int tokenCount = contentEnd - contentStart;
        int addedSpecialTokenCount = ids.length - tokenCount;
        if (addedSpecialTokenCount != this.specialTokenCount) {
            throw new IllegalStateException("tokenizer added an unexpected number of special tokens");
        }

        // Before tokenizing, each unpaired surrogate was replaced by exactly one U+FFFD.
        // So a position from the tokenizer points to the same character in the original text.
        Utf16Offsets offsets = Utf16Offsets.of(text);
        int[] starts = new int[tokenCount];
        int[] ends = new int[tokenCount];
        for (int index = 0; index < tokenCount; index++) {
            CharSpan span = spans[contentStart + index];
            if (specialTokenMask[contentStart + index] == 1 || span == null) {
                throw new IllegalStateException("tokenizer placed a special token inside the text");
            }
            starts[index] = offsets.toUtf16(span.getStart());
            ends[index] = offsets.toUtf16(span.getEnd());
        }
        return new TokenizedText(
                // Prefix: special tokens before the text, such as [CLS]
                Arrays.copyOfRange(ids, 0, contentStart),
                Arrays.copyOfRange(typeIds, 0, contentStart),
                // Text tokens
                Arrays.copyOfRange(ids, contentStart, contentEnd),
                Arrays.copyOfRange(typeIds, contentStart, contentEnd),
                // Suffix: special tokens after the text, such as [SEP]
                Arrays.copyOfRange(ids, contentEnd, ids.length),
                Arrays.copyOfRange(typeIds, contentEnd, ids.length),
                starts,
                ends
        );
    }

    /**
     * Replaces each surrogate that has no partner with U+FFFD, which keeps every character at its position.
     * The native tokenizer cannot read a text that holds such a surrogate as it is. It would turn every
     * surrogate in the text into several replacement characters, even those of complete emoji, so the
     * positions after them would no longer match the text.
     */
    private static String withoutUnpairedSurrogates(String text) {
        StringBuilder replaced = null;
        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);
            if (Character.isHighSurrogate(current)
                    && index + 1 < text.length() && Character.isLowSurrogate(text.charAt(index + 1))) {
                index++;
            } else if (Character.isSurrogate(current)) {
                if (replaced == null) {
                    replaced = new StringBuilder(text);
                }
                replaced.setCharAt(index, '\uFFFD');
            }
        }
        return replaced == null ? text : replaced.toString();
    }

    @Override
    public void close() {
        this.tokenizer.close();
    }

    /**
     * Tokens of one text. For "alice smith" a BERT tokenizer gives {@code [CLS] alice smith [SEP]}.
     * The prefix holds [CLS], {@code ids} hold alice and smith, and the suffix holds [SEP].
     * Each type id array has one value for each id of the same part.
     * {@code starts} and {@code ends} hold the {@link String} position of each text token, in UTF-16 code units.
     * Here they are [0, 6] and [5, 11]. Each end is the position after the token's last character.
     */
    record TokenizedText(
            long[] prefixIds,
            long[] prefixTypeIds,
            long[] ids,
            long[] typeIds,
            long[] suffixIds,
            long[] suffixTypeIds,
            int[] starts,
            int[] ends
    ) {

        int tokenCount() {
            return this.ids.length;
        }

        /** Returns the input_ids of one model input: the prefix, the window's text tokens and the suffix. */
        long[] inputIds(TokenWindow window) {
            return withSpecialTokens(this.prefixIds, this.ids, window, this.suffixIds);
        }

        /** Returns the token_type_ids of one model input, in the same order as {@link #inputIds}. */
        long[] inputTypeIds(TokenWindow window) {
            return withSpecialTokens(this.prefixTypeIds, this.typeIds, window, this.suffixTypeIds);
        }

        private static long[] withSpecialTokens(long[] prefix, long[] textTokens, TokenWindow window, long[] suffix) {
            long[] input = new long[prefix.length + window.tokenCount() + suffix.length];
            System.arraycopy(prefix, 0, input, 0, prefix.length);
            System.arraycopy(textTokens, window.start(), input, prefix.length, window.tokenCount());
            System.arraycopy(suffix, 0, input, prefix.length + window.tokenCount(), suffix.length);
            return input;
        }
    }
}
