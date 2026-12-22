package io.github.ultramancode.springai.privacy.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrivacyServiceResolutionTest {

    @Test
    void observerReceivesSafeMetadataForToleratedProviderFailure() {
        class RetriedTimeout extends PrivacyGuardrailException implements PiiAnalyzerFailureMetadata {
            RetriedTimeout() {
                super(
                    PrivacyFailureCode.ANALYZER_TIMEOUT,
                    PrivacyPhase.ANALYSIS,
                    "safe timeout"
                );
            }

            @Override
            public int attemptCount() {
                return 3;
            }
        }
        PiiAnalyzer timedOut = new PiiAnalyzer() {
            @Override
            public List<PiiSpan> analyze(
                String text,
                PiiAnalysisOptions options,
                PrivacyProcessingLimits limits
            ) {
                throw new RetriedTimeout();
            }

            @Override
            public String providerId() {
                return "PRESIDIO";
            }
        };
        List<PiiAnalyzerFailure> observed = new ArrayList<>();
        PrivacyService service = new PrivacyService(
            List.of(timedOut, namedAnalyzer("RULES", List.of())),
            PiiAnalysisOptions.defaults(),
            EntityTypeRegistry.defaults(),
            PiiResolutionPolicy.builder()
                .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
                .build(),
            observed::add,
            PrivacyProcessingLimits.defaults()
        );

        PiiAnalysisResult result = service.analyzeDetailed("Alice");

        PiiAnalyzerFailure expected = new PiiAnalyzerFailure(
            "PRESIDIO",
            PrivacyFailureCode.ANALYZER_TIMEOUT,
            PrivacyPhase.ANALYSIS,
            3
        );
        assertThat(result.failures()).containsExactly(expected);
        assertThat(observed).containsExactly(expected);
        assertThat(observed.toString()).doesNotContain("Alice");
    }

    @Test
    void observerExceptionIsLoggedAndDoesNotChangeTheAnalysis() {
        IllegalStateException observerFailure = new IllegalStateException("metrics unavailable");
        PrivacyService service = new PrivacyService(
            List.of(
                namedAnalyzer("BROKEN", null),
                namedAnalyzer("RULES", List.of(new PiiSpan("PERSON", 0, 5, 0.9)))
            ),
            PiiAnalysisOptions.defaults(),
            EntityTypeRegistry.defaults(),
            PiiResolutionPolicy.builder()
                .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
                .build(),
            failure -> {
                throw observerFailure;
            },
            PrivacyProcessingLimits.defaults()
        );
        List<LogRecord> logs = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                logs.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger logger = Logger.getLogger(PiiAnalysisCoordinator.class.getName());
        logger.addHandler(handler);
        try {
            PiiAnalysisResult result = service.analyzeDetailed("Alice");

            assertThat(result.spans()).extracting(ResolvedPiiSpan::entityType).containsExactly("PERSON");
            assertThat(result.failures()).extracting(PiiAnalyzerFailure::provider).containsExactly("BROKEN");
        } finally {
            logger.removeHandler(handler);
        }
        assertThat(logs).singleElement().satisfies(log -> {
            assertThat(log.getLevel()).isEqualTo(Level.WARNING);
            assertThat(log.getMessage()).contains("PiiAnalyzerFailureObserver");
            assertThat(log.getThrown()).isSameAs(observerFailure);
        });
    }

    @Test
    void analysisBoundaryPreservesSafeTypedAnalyzerFailureCode() {
        PrivacyGuardrailException typedFailure = new PrivacyGuardrailException(
                PrivacyFailureCode.ANALYZER_CONTRACT_VIOLATION,
                PrivacyPhase.ANALYSIS,
                "safe adapter contract failure"
        );

        PiiAnalyzerFailure failure = PiiAnalyzerFailure.executionFailure("OPENNLP", typedFailure);

        assertThat(failure.code()).isEqualTo(PrivacyFailureCode.ANALYZER_CONTRACT_VIOLATION);
        assertThat(failure.attemptCount()).isEqualTo(1);
    }

    @Test
    void invalidOptionalFailureMetadataFallsBackWithoutRepairingIndividualFields() {
        class InvalidMetadata extends RuntimeException implements PiiAnalyzerFailureMetadata {

            @Override
            public PrivacyFailureCode code() {
                return PrivacyFailureCode.ANALYZER_TIMEOUT;
            }

            @Override
            public int attemptCount() {
                return 0;
            }
        }

        PiiAnalyzerFailure failure = PiiAnalyzerFailure.executionFailure(
                "CUSTOM",
                new InvalidMetadata()
        );

        assertThat(failure.code()).isEqualTo(PrivacyFailureCode.ANALYZER_EXECUTION_FAILED);
        assertThat(failure.attemptCount()).isEqualTo(1);
    }

    @Test
    void analyzerReceivesCanonicalEntityFilter() {
        List<PiiAnalysisOptions> received = new ArrayList<>();
        PiiAnalyzer analyzer = new PiiAnalyzer() {
            @Override
            public List<PiiSpan> analyze(
                    String text,
                    PiiAnalysisOptions options,
                    PrivacyProcessingLimits limits
            ) {
                received.add(options);
                return List.of(new PiiSpan("PERSON", 0, 5, 0.9));
            }
        };
        PrivacyService service = new PrivacyService(
                List.of(analyzer),
                PiiAnalysisOptions.builder().includedEntityTypes(List.of("PER")).build(),
                new EntityTypeRegistry(Map.of("PER", "PERSON")),
                PiiResolutionPolicy.defaults()
        );

        assertThat(service.analyze("Alice")).hasSize(1);
        assertThat(received).singleElement()
                .extracting(PiiAnalysisOptions::includedEntityTypes)
                .isEqualTo(List.of("PERSON"));
    }

    @Test
    void excludedValuesApplyToSingleSegmentedAndSessionAnalysis() {
        Pattern email = Pattern.compile("[a-z]+@example\\.com");
        Pattern domain = Pattern.compile("example\\.com");
        PiiAnalyzer analyzer = (text, options, limits) -> {
            List<PiiSpan> spans = new ArrayList<>();
            email.matcher(text).results().forEach(match ->
                    spans.add(new PiiSpan("EMAIL_ADDRESS", match.start(), match.end(), 1.0)));
            domain.matcher(text).results().forEach(match ->
                    spans.add(new PiiSpan("URL", match.start(), match.end(), 0.5)));
            return spans;
        };
        PrivacyService service = new PrivacyService(
                List.of(analyzer),
                PiiAnalysisOptions.defaults(),
                EntityTypeRegistry.defaults(),
                PiiResolutionPolicy.builder()
                        .excludedValues(List.of("support@example.com", "example.com"))
                        .build()
        );

        assertThat(service.analyze("Contact support@example.com")).isEmpty();
        assertThat(service.analyzeSegments(List.of(
                "Contact support@example.com",
                "Ask alice@example.com, not support@example.com"
        ))).satisfiesExactly(
                first -> assertThat(first).isEmpty(),
                second -> assertThat(second).singleElement()
                        .extracting(ResolvedPiiSpan::start, ResolvedPiiSpan::end)
                        .containsExactly(4, 21)
        );
        try (PrivacySession session = service.openSession()) {
            assertThat(service.tokenize(session.handle(), "Contact support@example.com or alice@example.com"))
                    .startsWith("Contact support@example.com or ")
                    .doesNotContain("alice@example.com");
        }
    }

    @Test
    void analyzeDetailedReportsPartialProviderFailureWithoutLosingEvidence() {
        PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
            .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
            .build();
        PrivacyService service = service(policy, namedAnalyzer("RULES", List.of(
            new PiiSpan("EMAIL_ADDRESS", 0, 17, 0.95)
        )), failingAnalyzer("PRESIDIO"));

        PiiAnalysisResult result = service.analyzeDetailed("alice@example.com");

        assertThat(result.successfulProviders()).containsExactly("RULES");
        assertThat(result.failures()).singleElement().satisfies(failure -> {
            assertThat(failure.provider()).isEqualTo("PRESIDIO");
            assertThat(failure.code()).isEqualTo(PrivacyFailureCode.ANALYZER_EXECUTION_FAILED);
            assertThat(failure.phase()).isEqualTo(PrivacyPhase.ANALYSIS);
            assertThat(failure.attemptCount()).isEqualTo(1);
            assertThat(failure.toString()).doesNotContain("alice@example.com");
        });
        assertThat(result.spans()).singleElement().satisfies(span -> {
            assertThat(span.entityType()).isEqualTo("EMAIL_ADDRESS");
            assertThat(span.evidence()).singleElement()
                .extracting(PiiEvidence::provider)
                .isEqualTo("RULES");
        });
    }

    @Test
    void analyzeDetailedFailsWhenRequiredPrimaryProviderFails() {
        PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
            .primaryProvider("PRESIDIO")
            .failurePolicy(PiiAnalyzerFailurePolicy.REQUIRE_PRIMARY)
            .build();
        PrivacyService service = service(policy,
            namedAnalyzer("RULES", List.of()),
            failingAnalyzer("PRESIDIO"));

        assertThatThrownBy(() -> service.analyzeDetailed("Alice"))
            .isInstanceOfSatisfying(PrivacyGuardrailException.class, failure -> {
                assertThat(failure.getMessage())
                    .contains("PRESIDIO", "ANALYZER_EXECUTION_FAILED")
                    .doesNotContain("Alice");
                assertThat(failure.getCause()).isNull();
                assertThat(failure.getStackTrace())
                    .anyMatch(element -> element.getClassName()
                        .startsWith(PrivacyServiceResolutionTest.class.getName()));
            });
    }

    @Test
    void analyzeDetailedUsesFallbackWhenPrimaryFailureIsAllowed() {
        PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
            .mode(PiiResolutionMode.PRIMARY_WITH_FALLBACK)
            .primaryProvider("PRESIDIO")
            .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
            .build();
        PrivacyService service = service(
            policy,
            failingAnalyzer("PRESIDIO"),
            namedAnalyzer("RULES", List.of(
                new PiiSpan("PERSON", 0, 5, 0.95)
            ))
        );

        PiiAnalysisResult result = service.analyzeDetailed("Alice");

        assertThat(result.successfulProviders()).containsExactly("RULES");
        assertThat(result.failures()).singleElement()
            .extracting(PiiAnalyzerFailure::provider)
            .isEqualTo("PRESIDIO");
        assertThat(result.spans()).singleElement().satisfies(span -> {
            assertThat(span.start()).isZero();
            assertThat(span.end()).isEqualTo(5);
        });
    }

    @Test
    void analyzeSegmentsUsesFallbackWithoutSharingOffsetsBetweenTexts() {
        PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
            .mode(PiiResolutionMode.PRIMARY_WITH_FALLBACK)
            .primaryProvider("PRESIDIO")
            .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
            .build();
        AtomicInteger primaryBatchCalls = new AtomicInteger();
        AtomicInteger fallbackBatchCalls = new AtomicInteger();
        PiiAnalyzer primary = segmentedAnalyzer("PRESIDIO", (texts, options) -> {
            primaryBatchCalls.incrementAndGet();
            throw new IllegalStateException("unavailable segmented provider");
        });
        PiiAnalyzer fallback = segmentedAnalyzer("RULES", (texts, options) -> {
            fallbackBatchCalls.incrementAndGet();
            return List.of(
                List.of(),
                List.of(new PiiSpan("PERSON", 0, 5, 0.95))
            );
        });
        PrivacyService service = service(policy, primary, fallback);

        List<List<ResolvedPiiSpan>> results = service.analyzeSegments(
            List.of("safe", "Alice")
        );

        assertThat(primaryBatchCalls).hasValue(1);
        assertThat(fallbackBatchCalls).hasValue(1);
        assertThat(results.get(0)).isEmpty();
        assertThat(results.get(1)).singleElement().satisfies(span -> {
            assertThat(span.start()).isZero();
            assertThat(span.end()).isEqualTo(5);
        });
    }

    @Test
    void analyzeDetailedDoesNotCallFallbackOnlyProviderWhenPrimarySucceeds() {
        PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
                .mode(PiiResolutionMode.PRIMARY_WITH_FALLBACK)
                .primaryProvider("PRESIDIO")
                .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
                .build();
        AtomicInteger fallbackCalls = new AtomicInteger();
        PiiAnalyzer fallback = new PiiAnalyzer() {
            @Override
            public List<PiiSpan> analyze(
                    String text,
                    PiiAnalysisOptions options,
                    PrivacyProcessingLimits limits
            ) {
                fallbackCalls.incrementAndGet();
                return List.of(new PiiSpan("PERSON", 0, 5, 0.95));
            }

            @Override
            public String providerId() {
                return "OPENNLP";
            }
        };
        PrivacyService service = service(
                policy,
                namedAnalyzer("PRESIDIO", List.of()),
                fallback
        );

        PiiAnalysisResult result = service.analyzeDetailed("Alice");

        assertThat(result.successfulProviders()).containsExactly("PRESIDIO");
        assertThat(result.spans()).isEmpty();
        assertThat(fallbackCalls).hasValue(0);
    }

    @Test
    void analyzeDetailedStopsFallbackWhenThePrimaryAnalyzerIsInterrupted() {
        PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
            .mode(PiiResolutionMode.PRIMARY_WITH_FALLBACK)
            .primaryProvider("PRESIDIO")
            .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
            .build();
        AtomicInteger fallbackCalls = new AtomicInteger();
        PiiAnalyzer interruptedPrimary = new PiiAnalyzer() {
            @Override
            public List<PiiSpan> analyze(
                String text,
                PiiAnalysisOptions options,
                PrivacyProcessingLimits limits
            ) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Alice leaked from an interrupted provider");
            }

            @Override
            public String providerId() {
                return "PRESIDIO";
            }
        };
        PiiAnalyzer fallback = new PiiAnalyzer() {
            @Override
            public List<PiiSpan> analyze(
                String text,
                PiiAnalysisOptions options,
                PrivacyProcessingLimits limits
            ) {
                fallbackCalls.incrementAndGet();
                return List.of();
            }

            @Override
            public String providerId() {
                return "RULES";
            }
        };
        PrivacyService service = service(policy, interruptedPrimary, fallback);

        try {
            assertThatThrownBy(() -> service.analyzeDetailed("Alice"))
                .isInstanceOf(PrivacyGuardrailException.class)
                .hasMessage("PII analysis interrupted")
                .hasMessageNotContaining("Alice")
                .hasNoCause();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            assertThat(fallbackCalls).hasValue(0);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void analyzeDetailedSanitizesFailureWhenEveryAnalyzerFails() {
        PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
                .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
                .build();
        PrivacyService service = service(policy, failingAnalyzer("PRESIDIO"));

        assertThatThrownBy(() -> service.analyzeDetailed("Alice"))
                .isInstanceOfSatisfying(PrivacyGuardrailException.class, failure -> {
                    assertThat(failure.getMessage())
                            .contains("PRESIDIO", "ANALYZER_EXECUTION_FAILED")
                            .doesNotContain("Alice");
                    assertThat(failure.getCause()).isNull();
                    assertThat(failure.getStackTrace())
                            .anyMatch(element -> element.getClassName()
                                    .startsWith(PrivacyServiceResolutionTest.class.getName()));
                });
    }

    @Test
    void analyzeDetailedTreatsNullAnalyzerResultsAsProviderFailures() {
        PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
            .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
            .build();
        PrivacyService service = service(
            policy,
            namedAnalyzer("BROKEN", null),
            namedAnalyzer("RULES", List.of(
                new PiiSpan("PERSON", 0, 5, 0.95)
            ))
        );

        PiiAnalysisResult result = service.analyzeDetailed("Alice");

        assertThat(result.successfulProviders()).containsExactly("RULES");
        assertThat(result.failures()).containsExactly(new PiiAnalyzerFailure(
            "BROKEN",
            PrivacyFailureCode.ANALYZER_CONTRACT_VIOLATION,
            PrivacyPhase.ANALYSIS,
            1
        ));
        assertThat(result.spans()).singleElement().satisfies(span -> {
            assertThat(span.start()).isZero();
            assertThat(span.end()).isEqualTo(5);
        });
    }

    @Test
    void analyzeDetailedRejectsNullAndOutOfBoundsSpans() {
        PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
                .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
                .build();
        PrivacyService nullSpanService = service(
                policy,
                namedAnalyzer("NULL_SPAN", Collections.singletonList(null))
        );
        PrivacyService outOfBoundsService = service(
                policy,
                namedAnalyzer("OUT_OF_BOUNDS", List.of(
                        new PiiSpan("PERSON", 0, 99, 0.95)
                ))
        );

        assertThatThrownBy(() -> nullSpanService.analyzeDetailed("Alice"))
                .isInstanceOf(PrivacyGuardrailException.class)
                .hasMessageContaining("NULL_SPAN")
                .hasMessageContaining("ANALYZER_CONTRACT_VIOLATION")
                .hasMessageNotContaining("Alice");
        assertThatThrownBy(() -> outOfBoundsService.analyzeDetailed("Alice"))
                .isInstanceOf(PrivacyGuardrailException.class)
                .hasMessageContaining("OUT_OF_BOUNDS")
                .hasMessageContaining("ANALYZER_CONTRACT_VIOLATION")
                .hasMessageNotContaining("Alice");
    }

    @Test
    void constructorFailsFastWhenPrimaryProviderIsNotConfigured() {
        PiiResolutionPolicy policy = PiiResolutionPolicy.builder()
            .mode(PiiResolutionMode.PRIMARY)
            .primaryProvider("PRESIDIO")
            .build();

        assertThatThrownBy(() -> service(policy, namedAnalyzer("RULES", List.of())))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("PRESIDIO")
            .hasMessageContaining("not configured");
    }

    @Test
    void constructorFailsFastForUnknownSupplementalAndThresholdProviders() {
        PiiResolutionPolicy supplementalPolicy = PiiResolutionPolicy.builder()
            .mode(PiiResolutionMode.PRIMARY)
            .primaryProvider("RULES")
            .supplementalProviders(Set.of("PRESIDIO"))
            .build();
        PiiResolutionPolicy thresholdPolicy = PiiResolutionPolicy.builder()
            .providerMinimumScores(Map.of("PRESIDIO", 0.8))
            .build();

        assertThatThrownBy(() -> service(supplementalPolicy, namedAnalyzer("RULES", List.of())))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Supplemental", "PRESIDIO", "not configured");
        assertThatThrownBy(() -> service(thresholdPolicy, namedAnalyzer("RULES", List.of())))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("threshold", "PRESIDIO", "no configured analyzer");
    }

    @Test
    void constructorRejectsProvidersThatTheSelectedModeCanNeverUse() {
        PiiResolutionPolicy primaryPolicy = PiiResolutionPolicy.builder()
            .mode(PiiResolutionMode.PRIMARY)
            .primaryProvider("RULES")
            .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
            .build();
        PiiResolutionPolicy fallbackWithoutCandidate = PiiResolutionPolicy.builder()
            .mode(PiiResolutionMode.PRIMARY_WITH_FALLBACK)
            .primaryProvider("RULES")
            .failurePolicy(PiiAnalyzerFailurePolicy.ALLOW_PARTIAL)
            .build();

        assertThatThrownBy(() -> service(
            primaryPolicy,
            namedAnalyzer("RULES", List.of()),
            namedAnalyzer("PRESIDIO", List.of())
        )).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("does not select", "PRESIDIO");
        assertThatThrownBy(() -> service(
            fallbackWithoutCandidate,
            namedAnalyzer("RULES", List.of())
        )).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("requires at least one configured non-primary provider");
    }

    @Test
    void tokenizeCanonicalizesAliasesForCallerProvidedSpans() {
        PrivacyService service = new PrivacyService(
            List.of(namedAnalyzer("RULES", List.of())),
            PiiAnalysisOptions.defaults(),
            new EntityTypeRegistry(Map.of("PER", "PERSON")),
            PiiResolutionPolicy.defaults()
        );

        try (PrivacySession session = service.openSession()) {
            assertThat(service.tokenize(session.handle(), "Alice", List.of(
                new PiiSpan("PER", 0, 5, 0.9)
            ))).matches(OpaquePiiTokenFormat.patternForEntityType("PERSON"));
        }
    }

    private PrivacyService service(PiiResolutionPolicy policy, PiiAnalyzer... analyzers) {
        return new PrivacyService(
                List.of(analyzers),
                PiiAnalysisOptions.defaults(),
                EntityTypeRegistry.defaults(),
                policy
        );
    }

    private PiiAnalyzer namedAnalyzer(String providerId, List<PiiSpan> spans) {
        return new PiiAnalyzer() {
            @Override
            public List<PiiSpan> analyze(
                    String text,
                    PiiAnalysisOptions options,
                    PrivacyProcessingLimits limits
            ) {
                return spans;
            }

            @Override
            public String providerId() {
                return providerId;
            }
        };
    }

    private PiiAnalyzer segmentedAnalyzer(
            String providerId,
            BiFunction<List<String>, PiiAnalysisOptions, List<List<PiiSpan>>> operation
    ) {
        return new PiiAnalyzer() {
            @Override
            public List<PiiSpan> analyze(
                    String text,
                    PiiAnalysisOptions options,
                    PrivacyProcessingLimits limits
            ) {
                return List.of();
            }

            @Override
            public List<List<PiiSpan>> analyzeSegments(
                    List<String> texts,
                    PiiAnalysisOptions options,
                    PrivacyProcessingLimits limits
            ) {
                return operation.apply(texts, options);
            }

            @Override
            public String providerId() {
                return providerId;
            }
        };
    }

    private PiiAnalyzer failingAnalyzer(String providerId) {
        return new PiiAnalyzer() {
            @Override
            public List<PiiSpan> analyze(
                    String text,
                    PiiAnalysisOptions options,
                    PrivacyProcessingLimits limits
            ) {
                throw new IllegalStateException("unavailable for " + text);
            }

            @Override
            public String providerId() {
                return providerId;
            }
        };
    }
}
