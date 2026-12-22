package io.github.ultramancode.springai.privacy.core;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EntityTypeRegistryTest {

    @Test
    void resolveAnalyzerTypeDowngradesUnknownWellFormedLabelsToGenericPii() {
        EntityTypeRegistry registry = EntityTypeRegistry.defaults();

        assertThat(registry.resolveAnalyzerType("CUSTOM_PERSON_LABEL")).isEqualTo("PII");
        assertThatThrownBy(() -> registry.resolveAnalyzerType("custom-person-label"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("uppercase ASCII");
    }

    @Test
    void toEntityTypeConvertsLabelsReportedInAnotherFormat() {
        assertThat(EntityTypeRegistry.toEntityType("US_SSN")).isEqualTo("US_SSN");
        assertThat(EntityTypeRegistry.toEntityType("custom_id")).isEqualTo("CUSTOM_ID");
        assertThat(EntityTypeRegistry.toEntityType("first-name")).isEqualTo("FIRST_NAME");
        assertThat(EntityTypeRegistry.toEntityType("__First .Name__")).isEqualTo("FIRST_NAME");
    }

    @Test
    void toEntityTypeReturnsPiiForLabelsWithoutEnglishLettersOrDigits() {
        assertThat(EntityTypeRegistry.toEntityType("코드")).isEqualTo("PII");
        assertThat(EntityTypeRegistry.toEntityType(" - ")).isEqualTo("PII");
    }

    @Test
    void toEntityTypeReturnsPiiWhenTheConvertedNameIsTooLong() {
        int maxLength = EntityTypeRegistry.MAX_ENTITY_TYPE_LENGTH;

        assertThat(EntityTypeRegistry.toEntityType("x".repeat(maxLength))).isEqualTo("X".repeat(maxLength));
        assertThat(EntityTypeRegistry.toEntityType("x".repeat(maxLength + 1))).isEqualTo("PII");
        assertThat(EntityTypeRegistry.toEntityType("X".repeat(maxLength + 1))).isEqualTo("PII");
        // A label this long causes a StackOverflowError if the pattern is checked before the length.
        assertThat(EntityTypeRegistry.toEntityType("A_".repeat(100_000) + "A")).isEqualTo("PII");
    }

    @Test
    void toEntityTypeRejectsNull() {
        assertThatThrownBy(() -> EntityTypeRegistry.toEntityType(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("label must not be null");
    }

    @Test
    void resolveAnalyzerTypeKeepsDefaultAndLocallyRegisteredCanonicalTypes() {
        EntityTypeRegistry registry = new EntityTypeRegistry(
                Map.of(),
                Set.of("CUSTOMER_ID")
        );

        assertThat(registry.resolveAnalyzerType("PERSON")).isEqualTo("PERSON");
        assertThat(registry.resolveAnalyzerType("CUSTOMER_ID")).isEqualTo("CUSTOMER_ID");
    }

    @Test
    void defaultsDoNotGuessProviderSpecificAliases() {
        EntityTypeRegistry registry = EntityTypeRegistry.defaults();

        assertThat(registry.resolveAnalyzerType("PER")).isEqualTo("PII");
        assertThat(registry.resolveAnalyzerType("US_SSN")).isEqualTo("PII");
        assertThat(registry.resolveAnalyzerType("CREDIT_CARD_NUMBER")).isEqualTo("PII");
    }

    @Test
    void explicitAliasesResolveToOneTerminalCanonicalType() {
        EntityTypeRegistry registry = new EntityTypeRegistry(Map.of(
                "STAFF_NAME", "NAME",
                "NAME", "PERSON"
        ));

        assertThat(registry.resolveAnalyzerType("STAFF_NAME")).isEqualTo("PERSON");
    }

    @Test
    void constructorRejectsNonCanonicalConfiguredTypesInsteadOfCorrectingThem() {
        assertThatThrownBy(() -> new EntityTypeRegistry(Map.of(" per ", "ORGANIZATION")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("uppercase ASCII");
        assertThatThrownBy(() -> new EntityTypeRegistry(Map.of("PER", "organization")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("uppercase ASCII");
        assertThatThrownBy(() -> new EntityTypeRegistry(Map.of(), Set.of("customer-id")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("uppercase ASCII");
        assertThatThrownBy(() -> EntityTypeRegistry.requireValidEntityType("_PERSON"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("single underscores");
        assertThatThrownBy(() -> EntityTypeRegistry.requireValidEntityType("PERSON_"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("single underscores");
        assertThatThrownBy(() -> EntityTypeRegistry.requireValidEntityType("PERSON__NAME"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("single underscores");
    }

    @Test
    void constructorRejectsAliasCycles() {
        assertThatThrownBy(() -> new EntityTypeRegistry(Map.of(
                "PERSON", "NAME",
                "NAME", "PERSON"
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cycles");
    }
}
