package io.github.ultramancode.springai.privacy.core;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

/** Provides syntax checks for opaque PII tokens. */
public final class OpaquePiiTokenFormat {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder NONCE_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final int NONCE_BYTE_COUNT = 12;
    private static final int NONCE_CHARACTER_COUNT = 16;
    private static final String PREFIX = "pii_";
    private static final String NONCE_MARKER = "_r";
    private static final String END = "_end";
    private static final String NONCE_REGEX = "[A-Za-z0-9_-]{" + NONCE_CHARACTER_COUNT + "}";
    private static final String INDEX_REGEX = "[1-9]\\d*";
    private static final String BOUNDED_TYPE = "(?=[A-Z0-9_]{1," + EntityTypeRegistry.MAX_ENTITY_TYPE_LENGTH
            + "}_" + INDEX_REGEX + "(?:" + NONCE_MARKER + "|:))" + EntityTypeRegistry.ENTITY_TYPE_REGEX;
    private static final Pattern CANONICAL_TOKEN_PATTERN = tokenPattern(BOUNDED_TYPE);

    private OpaquePiiTokenFormat() {
    }

    /**
     * Returns a pattern that finds current and legacy bracketed tokens for one entity type in arbitrary text.
     *
     * @param entityType entity type whose tokens should be matched
     * @return a compiled pattern restricted to canonical tokens of that entity type
     */
    public static Pattern patternForEntityType(String entityType) {
        String canonicalType = EntityTypeRegistry.requireValidEntityType(entityType);
        return tokenPattern(Pattern.quote(canonicalType));
    }

    private static Pattern tokenPattern(String entityTypePattern) {
        String label = entityTypePattern + "_" + INDEX_REGEX;
        return Pattern.compile("(?:" + PREFIX + label + NONCE_MARKER + NONCE_REGEX + END
                + "|\\[PII_" + label + ":" + NONCE_REGEX + "\\])");
    }

    /**
     * Returns whether the complete value uses the canonical opaque-token grammar.
     *
     * @param value value to inspect
     * @return {@code true} only for one complete canonical opaque token
     */
    public static boolean isCanonicalToken(String value) {
        return value != null && CANONICAL_TOKEN_PATTERN.matcher(value).matches();
    }

    static Pattern canonicalTokenPattern() {
        return CANONICAL_TOKEN_PATTERN;
    }

    static int minimumGeneratedTokenLength(String entityType) {
        String canonicalType = EntityTypeRegistry.requireValidEntityType(entityType);
        // The shortest generated token has a one-digit index.
        return PREFIX.length() + canonicalType.length() + "_1".length()
                + NONCE_MARKER.length() + NONCE_CHARACTER_COUNT + END.length();
    }

    static String format(String entityType, String nonce, int index) {
        if (index <= 0) {
            throw new IllegalArgumentException("index must be positive");
        }
        return PREFIX + EntityTypeRegistry.requireValidEntityType(entityType)
                + "_" + index + NONCE_MARKER + nonce + END;
    }

    static String displayToken(String issuedToken) {
        int labelEnd = issuedToken.length() - END.length() - NONCE_CHARACTER_COUNT - NONCE_MARKER.length();
        return "[" + issuedToken.substring(PREFIX.length(), labelEnd) + "]";
    }

    static String randomNonce() {
        byte[] bytes = new byte[NONCE_BYTE_COUNT];
        RANDOM.nextBytes(bytes);
        return NONCE_ENCODER.encodeToString(bytes);
    }

}
