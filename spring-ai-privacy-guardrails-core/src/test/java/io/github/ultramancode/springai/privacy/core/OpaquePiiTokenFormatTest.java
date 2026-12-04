package io.github.ultramancode.springai.privacy.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpaquePiiTokenFormatTest {

    @Test
    void patternForEntityUsesTheRuntimeTokenGrammarAndRejectsNonCanonicalTypes() {
        String token = OpaquePiiTokenFormat.format(
                "EMAIL_ADDRESS",
                "a7Kp2xQ9mR4vT8zB",
                3
        );

        assertThat(token).isEqualTo("PII-EMAIL_ADDRESS_3-a7Kp2xQ9mR4vT8zB");
        assertThat(OpaquePiiTokenFormat.patternForEntityType("EMAIL_ADDRESS").matcher(token).matches()).isTrue();
        assertThat(OpaquePiiTokenFormat.isCanonicalToken(token)).isTrue();
        assertThat(OpaquePiiTokenFormat.isCanonicalToken(null)).isFalse();
        assertThatThrownBy(() -> OpaquePiiTokenFormat.patternForEntityType("email-address"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("uppercase ASCII");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "PII-PERSON_0-a7Kp2xQ9mR4vT8zB",
            "PII-PERSON_01-a7Kp2xQ9mR4vT8zB",
            "PII-PERSON_-1-a7Kp2xQ9mR4vT8zB",
            "PII-PERSON_1_a7Kp2xQ9mR4vT8zB",
            "PII-PERSON_1-",
            "PII-PERSON_1-a7Kp2xQ9mR4vT8zBX",
            "PII-PERSON_1-a7Kp2xQ9mR4vT8z",
            "PII-PERSON_1-a7Kp2xQ9mR4vT8z+",
            "PII-PERSON_1-a7Kp2xQ9mR4vT8z=",
            "PII-PERSON_1-a7Kp2xQ9mR4vT8z/",
            "PII-PERSON__NAME_1-a7Kp2xQ9mR4vT8zB",
            "[PERSON_1]",
            "[PII_PERSON_1:a7Kp2xQ9mR4vT8zB]"
    })
    void rejectsNonCanonicalTokens(String token) {
        assertThat(OpaquePiiTokenFormat.isCanonicalToken(token)).isFalse();
        assertThat(OpaquePiiTokenFormat.patternForEntityType("PERSON").matcher(token).matches()).isFalse();
    }

    @Test
    void grammarPreservesEntityTypeBoundariesAndBase64UrlCharacters() {
        String nonce = "_-0123456789aBcD";
        String first = OpaquePiiTokenFormat.format("EMPLOYEE_ID_2", nonce, 12);
        String longestType = "A".repeat(EntityTypeRegistry.MAX_ENTITY_TYPE_LENGTH);
        String second = OpaquePiiTokenFormat.format(longestType, nonce, 1);

        assertThat(OpaquePiiTokenFormat.patternForEntityType("EMPLOYEE_ID_2").matcher(first).matches()).isTrue();
        assertThat(OpaquePiiTokenFormat.patternForEntityType("EMPLOYEE_ID").matcher(first).matches()).isFalse();
        assertThat(OpaquePiiTokenFormat.canonicalTokenPattern().matcher("before " + first + second + " after")
                .results().map(result -> result.group()).toList()).containsExactly(first, second);
        assertThat(OpaquePiiTokenFormat.isCanonicalToken("PII-" + longestType + "A_1-" + nonce))
                .isFalse();
    }

    @Test
    void findsOnlyCurrentTokensInTextWithoutConsumingNeighboringCharacters() {
        String nonce = "-0_bCDeF0123456-";
        String type = "ORDER_1_END_PII_ID_2";
        String current = OpaquePiiTokenFormat.format(type, nonce, 12);
        String legacy = "[PII_" + type + "_12:" + nonce + "]";
        String text = "PII-ABC_" + current + legacy + current + "suffix";
        for (var pattern : List.of(OpaquePiiTokenFormat.patternForEntityType(type),
                OpaquePiiTokenFormat.canonicalTokenPattern())) {
            assertThat(pattern.matcher(text).results().map(result -> result.group()).toList())
                    .containsExactly(current, current);
        }
        assertThat(OpaquePiiTokenFormat.patternForEntityType("ORDER").matcher(text).find()).isFalse();
        assertThat(OpaquePiiTokenFormat.displayToken(current)).isEqualTo("[" + type + "_12]");
    }

    @Test
    void generatedNonceEncodesTwelveBytesWithoutPadding() {
        String nonce = OpaquePiiTokenFormat.randomNonce();

        assertThat(nonce).matches("[A-Za-z0-9_-]{16}");
        assertThat(Base64.getUrlDecoder().decode(nonce)).hasSize(12);
    }
}
