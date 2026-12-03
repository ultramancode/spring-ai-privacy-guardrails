package io.github.ultramancode.springai.privacy.core.rules;

import io.github.ultramancode.springai.privacy.core.PatternPiiRule;
import io.github.ultramancode.springai.privacy.core.PatternPiiRule.PatternDefinition;
import io.github.ultramancode.springai.privacy.core.PiiEntityTypes;
import io.github.ultramancode.springai.privacy.core.PiiRule;

/**
 * Korean driver's license number candidates with hyphens or spaces between the groups, checked
 * for a known region code.
 */
final class KoreanDriverLicensePiiRule {
    // \1 repeats the first separator, so all three separators are the same.
    private static final String LICENSE_NUMBER_EXPRESSION =
            "(?<![A-Za-z0-9])[0-9]{2}([- ])[0-9]{2}\\1[0-9]{6}\\1[0-9]{2}(?![A-Za-z0-9])";
    private static final PatternDefinition LICENSE_NUMBER_PATTERN = PatternDefinition.builder()
        .expression(LICENSE_NUMBER_EXPRESSION)
        .score(0.85)
        .validator(KoreanDriverLicensePiiRule::isValidCandidate)
        .build();

    private KoreanDriverLicensePiiRule() {
    }

    static PiiRule create() {
        return PatternPiiRule.builder()
            .id(BuiltInPiiRuleIds.KR_DRIVER_LICENSE)
            .entityType(PiiEntityTypes.KR_DRIVER_LICENSE)
            .addPattern(LICENSE_NUMBER_PATTERN)
            .build();
    }

    /** Validates the leading region code, which is 11 through 26 or 28. */
    private static boolean isValidCandidate(String candidate) {
        int regionCode = Integer.parseInt(candidate.substring(0, 2));
        return regionCode >= 11 && regionCode <= 28 && regionCode != 27;
    }
}
