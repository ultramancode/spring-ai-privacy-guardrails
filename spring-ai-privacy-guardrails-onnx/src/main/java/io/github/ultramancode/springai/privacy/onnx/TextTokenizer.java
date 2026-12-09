package io.github.ultramancode.springai.privacy.onnx;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.djl.huggingface.tokenizers.jni.CharSpan;
import ai.djl.util.JsonUtils;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/**
 * Tokenizes a whole text with the model's tokenizer.json.
 * Truncation and padding saved in the file are turned off because the analyzer builds its own model inputs.
 */
final class TextTokenizer implements AutoCloseable {

    private final HuggingFaceTokenizer tokenizer;
    private final int specialTokenCount;

    TextTokenizer(Path tokenizerPath) {
        if (!Files.isRegularFile(tokenizerPath)) {
            throw new IllegalArgumentException("ONNX model tokenizer.json was not found");
        }
        HuggingFaceTokenizer loadedTokenizer = null;
        try (Reader reader = Files.newBufferedReader(tokenizerPath)) {
            JsonObject tokenizerJson = JsonUtils.GSON.fromJson(reader, JsonObject.class);
            tokenizerJson.add("truncation", JsonNull.INSTANCE);
            tokenizerJson.add("padding", JsonNull.INSTANCE);
            // Loading the JSON directly keeps its normalization rules without DJL's Java preprocessing.
            try (InputStream input = new ByteArrayInputStream(
                    tokenizerJson.toString().getBytes(StandardCharsets.UTF_8))) {
                loadedTokenizer = HuggingFaceTokenizer.newInstance(input, Map.of(
                        "padding", "false",
                        "truncation", "false",
                        "addSpecialTokens", "true"));
            }
            // An empty text yields only the special tokens that every model input carries.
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
        if (contentStart + ids.length - contentEnd != this.specialTokenCount) {
            throw new IllegalStateException("tokenizer added an unexpected number of special tokens");
        }

        int tokenCount = contentEnd - contentStart;
        int[] starts = new int[tokenCount];
        int[] ends = new int[tokenCount];
        for (int index = 0; index < tokenCount; index++) {
            CharSpan span = spans[contentStart + index];
            if (specialTokenMask[contentStart + index] == 1 || span == null) {
                throw new IllegalStateException("tokenizer placed a special token inside the text");
            }
            starts[index] = span.getStart();
            ends[index] = span.getEnd();
        }
        return new TokenizedText(
                Arrays.copyOfRange(ids, 0, contentStart),
                Arrays.copyOfRange(typeIds, 0, contentStart),
                Arrays.copyOfRange(ids, contentStart, contentEnd),
                Arrays.copyOfRange(typeIds, contentStart, contentEnd),
                Arrays.copyOfRange(ids, contentEnd, ids.length),
                Arrays.copyOfRange(typeIds, contentEnd, ids.length),
                starts,
                ends
        );
    }

    /**
     * Replaces each surrogate that has no partner with U+FFFD, which keeps every character at its position.
     * The native tokenizer cannot read such a text as it is. It would read the whole text with
     * replacement characters and report positions that do not belong to the text.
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
                replaced.setCharAt(index, '�');
            }
        }
        return replaced == null ? text : replaced.toString();
    }

    @Override
    public void close() {
        this.tokenizer.close();
    }

    /**
     * Tokens of one text. The prefix and suffix hold the special tokens added around the text tokens.
     * {@code starts} and {@code ends} give each text token's position in Unicode code points.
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
    }
}
