package io.github.ultramancode.springai.privacy.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IncludedEntityTypesTest {

    private final Logger logger = Logger.getLogger(PiiAnalysisCoordinator.class.getName());
    private final RecordingHandler logs = new RecordingHandler();

    @BeforeEach
    void recordLogs() {
        this.logger.addHandler(this.logs);
    }

    @AfterEach
    void stopRecordingLogs() {
        this.logger.removeHandler(this.logs);
    }

    @Test
    void unknownNameIsRejectedWhenEveryAnalyzerDeclaresItsTypes() {
        PiiAnalyzer analyzer = analyzer("RULES", "CUSTOMER_ID", Set.of("CUSTOMER_ID"));

        assertThatThrownBy(() -> service(List.of("CUSTOMER_IDD"), analyzer))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("includedEntityTypes contains [CUSTOMER_IDD], which no configured analyzer reports");
        assertThatThrownBy(() -> service(List.of("US_SSN"), analyzer))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("[US_SSN]");
    }

    @Test
    void unknownNameIsLoggedAndStillMatchedWhenAnAnalyzerDoesNotDeclareItsTypes() {
        PiiAnalyzer rules = analyzer("RULES", "EMAIL_ADDRESS", Set.of("EMAIL_ADDRESS"));
        PiiAnalyzer remote = analyzer("REMOTE", "US_BANK_NUMBER", Set.of());

        PrivacyService service = service(List.of("US_BANK_NUMBER"), rules, remote);

        assertThat(this.logs.messages).singleElement().asString()
                .contains("[US_BANK_NUMBER]", "[REMOTE]")
                .doesNotContain("RULES");
        assertThat(service.analyze("12345678")).extracting(ResolvedPiiSpan::entityType)
                .containsExactly("US_BANK_NUMBER");
    }

    @Test
    void knownNamesAreNotLogged() {
        PiiAnalyzer rules = analyzer("RULES", "CUSTOMER_ID", Set.of("CUSTOMER_ID"));
        PiiAnalyzer remote = analyzer("REMOTE", "US_SSN", Set.of());

        service(List.of("PERSON", "US_SSN", "CUSTOMER_ID"), rules, remote);

        assertThat(this.logs.messages).isEmpty();
    }

    @Test
    void valueMissedByTheDeclaringAnalyzerIsProtectedWhenAnotherAnalyzerReportsIt() {
        PiiAnalyzer rules = analyzer("RULES", null, Set.of("US_SSN"));
        PiiAnalyzer remote = analyzer("REMOTE", "US_SSN", Set.of());

        PrivacyService service = service(List.of("US_SSN"), rules, remote);

        assertThat(service.analyze("536-90-4399")).extracting(ResolvedPiiSpan::entityType)
                .containsExactly("US_SSN");
    }

    @Test
    void aliasNamesAreAccepted() {
        PiiAnalyzer analyzer = analyzer("RULES", "STAFF_NO", Set.of("STAFF_NO"));
        EntityTypeRegistry aliases = new EntityTypeRegistry(Map.of("STAFF_NO", "EMPLOYEE_ID"));

        for (String name : List.of("STAFF_NO", "EMPLOYEE_ID")) {
            PrivacyService service = new PrivacyService(
                    List.of(analyzer), included(List.of(name)), aliases, PiiResolutionPolicy.defaults());

            assertThat(service.analyze("E-17")).extracting(ResolvedPiiSpan::entityType)
                    .containsExactly("EMPLOYEE_ID");
        }
    }

    @Test
    void onlyListedTypesAreProtectedEvenWhenPiiIsListed() {
        PiiAnalyzer remote = analyzer("REMOTE", "US_SSN", Set.of());

        assertThat(service(List.of("PERSON", "PII"), remote).analyze("536-90-4399")).isEmpty();
        assertThat(service(List.of("PERSON", "US_SSN"), remote).analyze("536-90-4399"))
                .extracting(ResolvedPiiSpan::entityType)
                .containsExactly("US_SSN");
    }

    @Test
    void allowlistAcceptsAnyNameWithoutAnalyzers() {
        PrivacyService service = service(List.of("CONTRACT_ID"));

        try (PrivacySession session = service.openSession()) {
            String protectedText = service.tokenize(
                    session.handle(), "C-17", List.of(new PiiSpan("CONTRACT_ID", 0, 4, 1.0)));

            assertThat(protectedText).matches(OpaquePiiTokenFormat.patternForEntityType("CONTRACT_ID"));
        }
        assertThat(this.logs.messages).isEmpty();
    }

    private static PrivacyService service(List<String> includedEntityTypes, PiiAnalyzer... analyzers) {
        return new PrivacyService(List.of(analyzers), included(includedEntityTypes));
    }

    private static PiiAnalysisOptions included(List<String> entityTypes) {
        return PiiAnalysisOptions.builder().includedEntityTypes(entityTypes).build();
    }

    /** Reports the whole text as {@code reportedType}, or nothing when it is null. */
    private static PiiAnalyzer analyzer(String providerId, String reportedType, Set<String> supportedEntityTypes) {
        return new PiiAnalyzer() {
            @Override
            public List<PiiSpan> analyze(String text, PiiAnalysisOptions options, PrivacyProcessingLimits limits) {
                if (reportedType == null) {
                    return List.of();
                }
                return List.of(new PiiSpan(reportedType, 0, text.length(), 0.95));
            }

            @Override
            public String providerId() {
                return providerId;
            }

            @Override
            public Set<String> supportedEntityTypes() {
                return supportedEntityTypes;
            }
        };
    }

    private static final class RecordingHandler extends Handler {

        private final List<String> messages = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            this.messages.add(record.getMessage());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
