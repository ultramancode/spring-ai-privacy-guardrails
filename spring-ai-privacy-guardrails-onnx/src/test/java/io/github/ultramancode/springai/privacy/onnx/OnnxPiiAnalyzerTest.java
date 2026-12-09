package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PiiAnalysisOptions;
import io.github.ultramancode.springai.privacy.core.PiiSpan;
import io.github.ultramancode.springai.privacy.core.PrivacyFailureCode;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import io.github.ultramancode.springai.privacy.core.PrivacyPhase;
import io.github.ultramancode.springai.privacy.core.PrivacyProcessingLimits;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class OnnxPiiAnalyzerTest {

    private static final PiiAnalysisOptions OPTIONS = PiiAnalysisOptions.defaults();
    private static final PrivacyProcessingLimits LIMITS = PrivacyProcessingLimits.defaults();

    @Test
    void joinsConsecutiveTokensOfOneLabelAndReportsTheirMeanScore() {
        String text = "Contact Alice Smith in Seoul City today.";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

            assertThat(spans).hasSize(2);
            assertSpan(text, spans.get(0), "PERSON", "Alice Smith",
                    (SyntheticModel.SCORE + SyntheticModel.SMITH_SCORE) / 2);
            assertSpan(text, spans.get(1), "LOCATION", "Seoul City", SyntheticModel.SCORE);
        }
    }

    @Test
    void startsANewSpanAtEveryBeginLabel() {
        String text = "alice bob";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

            assertThat(spans).hasSize(2);
            assertSpan(text, spans.get(0), "PERSON", "alice", SyntheticModel.SCORE);
            assertSpan(text, spans.get(1), "PERSON", "bob", SyntheticModel.SCORE);
        }
    }

    @Test
    void startsASpanAtAnInsideLabelThatDoesNotContinueTheSameLabel() {
        // "smith" is I-NAME. It follows a CITY region in the first text and a CODE region in the second.
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            String afterCity = "seoul smith";
            List<PiiSpan> spans = analyzer.analyze(afterCity, OPTIONS, LIMITS);
            assertThat(spans).hasSize(2);
            assertSpan(afterCity, spans.get(0), "LOCATION", "seoul", SyntheticModel.SCORE);
            assertSpan(afterCity, spans.get(1), "PERSON", "smith", SyntheticModel.SMITH_SCORE);

            String afterCode = "alice code tail orphan";
            spans = analyzer.analyze(afterCode, OPTIONS, LIMITS);
            assertThat(spans).hasSize(3);
            assertSpan(afterCode, spans.get(0), "PERSON", "alice", SyntheticModel.SCORE);
            assertSpan(afterCode, spans.get(1), "CODE", "code tail", SyntheticModel.SCORE);
            assertSpan(afterCode, spans.get(2), "PERSON", "orphan", SyntheticModel.SCORE);
        }
    }

    @Test
    void reportsALabelWithoutAMappingUnderItsOwnName() {
        OnnxPiiAnalyzerConfig codeMapped = OnnxPiiAnalyzerConfig.builder()
                .model(SyntheticModel.file("token-table.onnx"))
                .tokenizer(SyntheticModel.file("tokenizer.json"))
                .modelConfig(SyntheticModel.file("config.json"))
                .labelMapping("CODE", "EMPLOYEE_ID")
                .windowSize(64)
                .overlapSize(16)
                .build();
        String text = "alice has code tail in seoul";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(codeMapped)) {
            List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

            assertThat(spans).hasSize(3);
            assertSpan(text, spans.get(0), "NAME", "alice", SyntheticModel.SCORE);
            assertSpan(text, spans.get(1), "EMPLOYEE_ID", "code tail", SyntheticModel.SCORE);
            assertSpan(text, spans.get(2), "CITY", "seoul", SyntheticModel.SCORE);
            assertThat(analyzer.trustedEntityTypes()).containsExactlyInAnyOrder("NAME", "EMPLOYEE_ID", "CITY");
        }
    }

    @Test
    void leavesIgnoredLabelsOutOfTheResult() {
        String text = "alice code tail orphan in seoul";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().labelsToIgnore("CODE").build())) {
            List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

            // The ignored region still separates "alice" from "orphan".
            assertThat(spans).hasSize(3);
            assertSpan(text, spans.get(0), "PERSON", "alice", SyntheticModel.SCORE);
            assertSpan(text, spans.get(1), "PERSON", "orphan", SyntheticModel.SCORE);
            assertSpan(text, spans.get(2), "LOCATION", "seoul", SyntheticModel.SCORE);
            assertThat(analyzer.trustedEntityTypes()).containsExactlyInAnyOrder("PERSON", "LOCATION");
        }
    }

    @Test
    void exposesTheProviderIdAndTheReportedEntityTypes() {
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build());
                OnnxPiiAnalyzer koreanAnalyzer = new OnnxPiiAnalyzer(
                        SyntheticModel.config().providerId("onnx-ko").build())) {
            assertThat(analyzer.providerId()).isEqualTo("ONNX");
            // The settings map NAME and CITY. CODE keeps its own name.
            assertThat(analyzer.trustedEntityTypes()).containsExactlyInAnyOrder("PERSON", "LOCATION", "CODE");
            assertThat(koreanAnalyzer.providerId()).isEqualTo("ONNX-KO");
        }
    }

    @Test
    void reportsPositionsInUtf16CodeUnitsAfterEmojiAndHangul() {
        // The tokenizer counts an emoji as one position. A String counts it as two.
        String text = "😀 홍길동 lives in 서울 😀😀 with Alice Smith 😀";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

            assertThat(spans).hasSize(3);
            assertSpan(text, spans.get(0), "PERSON", "홍길동", SyntheticModel.SCORE);
            assertThat(spans.get(0).start()).isEqualTo(3);
            assertSpan(text, spans.get(1), "LOCATION", "서울", SyntheticModel.SCORE);
            assertSpan(text, spans.get(2), "PERSON", "Alice Smith",
                    (SyntheticModel.SCORE + SyntheticModel.SMITH_SCORE) / 2);
            assertThat(spans.get(2).start()).isEqualTo(text.indexOf("Alice"));
        }
    }

    @Test
    void reportsPositionsInATextThatHoldsHalfOfAnEmoji() {
        // Half of an emoji remains when a text is cut through it. The spaces at the end keep
        // a shifted position inside the text, where no range check would catch it.
        String half = "\uD83D";
        String emoji = "😀";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            for (String text : List.of(
                    half + " met alice in seoul    ",
                    "\uDE00 met alice in seoul    ",
                    half + " " + emoji + " met alice in seoul          ",
                    "met alice in seoul " + half)) {
                List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

                assertThat(spans).hasSize(2);
                assertSpan(text, spans.get(0), "PERSON", "alice", SyntheticModel.SCORE);
                assertSpan(text, spans.get(1), "LOCATION", "seoul", SyntheticModel.SCORE);
            }
        }
    }

    @Test
    void leavesWhitespaceAtTheEdgesOutOfASpan() {
        // This tokenizer reports the space before a word as part of the word's token.
        OnnxPiiAnalyzerConfig config = SyntheticModel.config()
                .tokenizer(SyntheticModel.file("tokenizer-space-marker.json"))
                .build();
        String text = "contact alice smith in  seoul";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config)) {
            List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

            assertThat(spans).hasSize(2);
            assertSpan(text, spans.get(0), "PERSON", "alice smith",
                    (SyntheticModel.SCORE + SyntheticModel.SMITH_SCORE) / 2);
            assertSpan(text, spans.get(1), "LOCATION", "seoul", SyntheticModel.SCORE);
        }
    }

    @Test
    void analyzesTextWithATokenizerThatAddsNoSpecialTokens() {
        OnnxPiiAnalyzerConfig.Builder config = SyntheticModel.config()
                .tokenizer(SyntheticModel.file("tokenizer-no-special-tokens.json"));
        String text = "today alice smith went to seoul city again";
        try (OnnxPiiAnalyzer oneWindow = new OnnxPiiAnalyzer(config.build());
                OnnxPiiAnalyzer threeTokenWindows = new OnnxPiiAnalyzer(config.windowSize(3).overlapSize(1).build())) {
            List<PiiSpan> spans = oneWindow.analyze(text, OPTIONS, LIMITS);

            assertThat(spans).hasSize(2);
            assertSpan(text, spans.get(0), "PERSON", "alice smith",
                    (SyntheticModel.SCORE + SyntheticModel.SMITH_SCORE) / 2);
            assertSpan(text, spans.get(1), "LOCATION", "seoul city", SyntheticModel.SCORE);
            // Without special tokens a window of three tokens holds three text tokens.
            assertWholeEntitiesAndTheirParts(threeTokenWindows.analyze(text, OPTIONS, LIMITS), spans);
        }
    }

    @ParameterizedTest(name = "model {0}")
    @CsvSource({"int32-inputs.onnx", "token-type-ids.onnx", "single-renamed-output.onnx"})
    void supportsOptionalInputsInt32InputsAndASingleRenamedOutput(String model) {
        String text = "alice smith visited seoul";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config(model).build())) {
            List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

            assertThat(spans).hasSize(2);
            assertSpan(text, spans.get(0), "PERSON", "alice smith",
                    (SyntheticModel.SCORE + SyntheticModel.SMITH_SCORE) / 2);
            assertSpan(text, spans.get(1), "LOCATION", "seoul", SyntheticModel.SCORE);
        }
    }

    @Test
    void reportsAnEntityCutByAWindowInPartsWhenWindowsDoNotOverlap() {
        // Each window holds two text tokens, so "alice" ends one window and "smith" starts the next.
        OnnxPiiAnalyzerConfig config = SyntheticModel.config().windowSize(4).overlapSize(0).build();
        String text = "today alice smith left";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config)) {
            List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

            assertThat(spans).hasSize(2);
            assertSpan(text, spans.get(0), "PERSON", "alice", SyntheticModel.SCORE);
            assertSpan(text, spans.get(1), "PERSON", "smith", SyntheticModel.SMITH_SCORE);
        }
    }

    @Test
    void returnsASpanThatTwoWindowsBothReportOnce() {
        // Windows hold six text tokens and share four, so both windows contain "alice smith".
        OnnxPiiAnalyzerConfig config = SyntheticModel.config().windowSize(8).overlapSize(4).build();
        String text = "we met alice smith near the old bridge";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config)) {
            List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

            assertThat(spans).hasSize(1);
            assertSpan(text, spans.get(0), "PERSON", "alice smith",
                    (SyntheticModel.SCORE + SyntheticModel.SMITH_SCORE) / 2);
        }
    }

    @Test
    void returnsThePartOfAnEntityThatOneWindowSawAlongsideTheWholeEntity() {
        // Windows hold three text tokens and share one. "alice" ends the first window,
        // and the second window holds "alice smith".
        OnnxPiiAnalyzerConfig config = SyntheticModel.config().windowSize(5).overlapSize(1).build();
        String text = "today meet alice smith soon";
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config)) {
            List<PiiSpan> spans = analyzer.analyze(text, OPTIONS, LIMITS);

            assertThat(spans).hasSize(2);
            assertSpan(text, spans.get(0), "PERSON", "alice", SyntheticModel.SCORE);
            assertSpan(text, spans.get(1), "PERSON", "alice smith",
                    (SyntheticModel.SCORE + SyntheticModel.SMITH_SCORE) / 2);
        }
    }

    @ParameterizedTest(name = "windowSize {0} overlapSize {1}")
    @CsvSource({"4,1", "5,1", "5,2", "8,1", "8,2", "8,3", "8,5", "16,7", "16,8", "33,16"})
    void longTextInOverlappingWindowsReportsEveryEntityOfOneWindow(int windowSize, int overlapSize) {
        // Every entity of the text has at most two tokens, so one shared token keeps each entity whole
        // in at least one window.
        String text = SyntheticModel.LONG_TEXT;
        List<PiiSpan> expected;
        try (OnnxPiiAnalyzer singleWindow = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            expected = singleWindow.analyze(text, OPTIONS, LIMITS);
        }
        assertThat(expected).hasSizeGreaterThan(10);

        OnnxPiiAnalyzerConfig config = SyntheticModel.config().windowSize(windowSize).overlapSize(overlapSize).build();
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config)) {
            assertWholeEntitiesAndTheirParts(analyzer.analyze(text, OPTIONS, LIMITS), expected);
        }
    }

    @ParameterizedTest(name = "windowSize {0} overlapSize {1}")
    @CsvSource({"8,3", "8,4", "8,5", "12,6"})
    void findsAnEntityAtAWindowEdgeInTheNeighboringWindow(int windowSize, int overlapSize) {
        // The edge-blind model misses any entity on the first or last text token of a model input.
        // With three or more shared tokens, some window holds each two-token entity away from its edges.
        // The text starts and ends with ordinary words, so only window edges inside the text matter.
        String text = SyntheticModel.LONG_TEXT;
        List<PiiSpan> expected;
        try (OnnxPiiAnalyzer reference = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            expected = reference.analyze(text, OPTIONS, LIMITS);
        }

        OnnxPiiAnalyzerConfig config = SyntheticModel.config("edge-blind.onnx")
                .windowSize(windowSize)
                .overlapSize(overlapSize)
                .build();
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config)) {
            assertWholeEntitiesAndTheirParts(analyzer.analyze(text, OPTIONS, LIMITS), expected);
        }
    }

    @Test
    void missesEntitiesAtWindowEdgesWithoutOverlap() {
        // This shows that the edge-blind model can tell the two window choices apart.
        String text = SyntheticModel.LONG_TEXT;
        OnnxPiiAnalyzerConfig config = SyntheticModel.config("edge-blind.onnx").windowSize(8).overlapSize(0).build();
        try (OnnxPiiAnalyzer reference = new OnnxPiiAnalyzer(SyntheticModel.config().build());
                OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config)) {
            assertThat(analyzer.analyze(text, OPTIONS, LIMITS))
                    .hasSizeLessThan(reference.analyze(text, OPTIONS, LIMITS).size());
        }
    }

    @Test
    void returnsNoSpansForBlankText() {
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            assertThat(analyzer.analyze("", OPTIONS, LIMITS)).isEmpty();
            assertThat(analyzer.analyze(" \t\n", OPTIONS, LIMITS)).isEmpty();
            assertThat(analyzer.analyzeSegments(List.of("", "  "), OPTIONS, LIMITS))
                    .containsExactly(List.of(), List.of());
        }
    }

    @Test
    void rejectsNullArguments() {
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            assertThatNullPointerException().isThrownBy(() -> analyzer.analyze(null, OPTIONS, LIMITS));
            assertThatNullPointerException().isThrownBy(() -> analyzer.analyze("alice", null, LIMITS));
            assertThatNullPointerException().isThrownBy(() -> analyzer.analyze("alice", OPTIONS, null));
            assertThatNullPointerException().isThrownBy(() -> analyzer.analyzeSegments(null, OPTIONS, LIMITS));
            List<String> textsWithNull = new ArrayList<>(List.of("alice"));
            textsWithNull.add(null);
            assertThatNullPointerException()
                    .isThrownBy(() -> analyzer.analyzeSegments(textsWithNull, OPTIONS, LIMITS));
        }
    }

    @Test
    void analyzeSegmentsKeepsInputOrderAndPositionsRelativeToEachText() {
        List<String> texts = List.of("alice smith", "", "😀 in seoul", "nothing here", "  bob");
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            List<List<PiiSpan>> results = analyzer.analyzeSegments(texts, OPTIONS, LIMITS);

            assertThat(results).hasSize(5);
            assertThat(results.get(0)).singleElement().satisfies(span -> assertSpan(
                    texts.get(0), span, "PERSON", "alice smith",
                    (SyntheticModel.SCORE + SyntheticModel.SMITH_SCORE) / 2));
            assertThat(results.get(1)).isEmpty();
            assertThat(results.get(2)).singleElement().satisfies(span -> {
                assertSpan(texts.get(2), span, "LOCATION", "seoul", SyntheticModel.SCORE);
                assertThat(span.start()).isEqualTo(6);
            });
            assertThat(results.get(3)).isEmpty();
            assertThat(results.get(4)).singleElement().satisfies(span -> assertSpan(
                    texts.get(4), span, "PERSON", "bob", SyntheticModel.SCORE));
            for (int index = 0; index < texts.size(); index++) {
                assertThat(results.get(index)).isEqualTo(analyzer.analyze(texts.get(index), OPTIONS, LIMITS));
            }
        }
    }

    @Test
    void analyzeSegmentsRejectsMoreTextsThanTheSegmentLimit() {
        PrivacyProcessingLimits limits = PrivacyProcessingLimits.builder().maxAnalysisSegments(2).build();
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            assertThat(analyzer.analyzeSegments(List.of("alice", "bob"), OPTIONS, limits)).hasSize(2);
            assertFailure(() -> analyzer.analyzeSegments(List.of("alice", "bob", "seoul"), OPTIONS, limits),
                    PrivacyFailureCode.PAYLOAD_LIMIT_EXCEEDED);
        }
    }

    @Test
    void appliesTheSpanLimitToOneTextAndToAWholeBatch() {
        PrivacyProcessingLimits limits = PrivacyProcessingLimits.builder().maxResultSpans(3).build();
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            assertThat(analyzer.analyze("alice bob seoul", OPTIONS, limits)).hasSize(3);
            assertFailure(() -> analyzer.analyze("alice bob seoul alice", OPTIONS, limits),
                    PrivacyFailureCode.PAYLOAD_LIMIT_EXCEEDED);

            assertThat(analyzer.analyzeSegments(List.of("alice bob", "nothing", "seoul"), OPTIONS, limits))
                    .hasSize(3);
            assertFailure(() -> analyzer.analyzeSegments(List.of("alice bob", "seoul", "alice"), OPTIONS, limits),
                    PrivacyFailureCode.PAYLOAD_LIMIT_EXCEEDED);
        }
    }

    @Test
    void stopsRunningTheModelAtTheFirstSpanPastTheLimit() {
        PrivacyProcessingLimits limits = PrivacyProcessingLimits.builder().maxResultSpans(2).build();
        OnnxPiiAnalyzerConfig config = SyntheticModel.config().windowSize(8).overlapSize(2).build();
        AtomicInteger clockReadings = new AtomicInteger();
        LongSupplier countingClock = () -> {
            clockReadings.incrementAndGet();
            return 0L;
        };
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config, countingClock)) {
            assertFailure(() -> analyzer.analyze(SyntheticModel.LONG_TEXT, OPTIONS, limits),
                    PrivacyFailureCode.PAYLOAD_LIMIT_EXCEEDED);
            // The clock is read once at the start and once before the tokenizer call and each model call.
            // The first window reports "alice smith". The second reports "smith" and then "seoul city",
            // which is the third span, so no later window runs.
            assertThat(clockReadings).hasValue(4);
        }
    }

    @Test
    void failsWithATimeoutWhenTheDeadlinePassesBetweenWindows() {
        // Each clock reading is one second later. An analysis reads the clock once at the start
        // and once before the tokenizer call and each model call.
        OnnxPiiAnalyzerConfig config = SyntheticModel.config()
                .windowSize(8)
                .overlapSize(2)
                .timeout(Duration.ofMillis(2500))
                .build();
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config, secondsPerReading())) {
            // One window needs two calls, which start one and two seconds after the analysis.
            assertThat(analyzer.analyze("alice smith in seoul", OPTIONS, LIMITS)).hasSize(2);
            // The second window would start three seconds after the analysis.
            assertFailure(() -> analyzer.analyze(SyntheticModel.LONG_TEXT, OPTIONS, LIMITS),
                    PrivacyFailureCode.ANALYZER_TIMEOUT);
        }
    }

    @Test
    void analyzeSegmentsSharesOneTimeoutAcrossAllTexts() {
        OnnxPiiAnalyzerConfig config = SyntheticModel.config().timeout(Duration.ofMillis(4500)).build();
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config, secondsPerReading())) {
            // Two texts need four calls, which start one to four seconds after the analysis.
            assertThat(analyzer.analyzeSegments(List.of("alice", "seoul"), OPTIONS, LIMITS)).hasSize(2);
            // The third text would start five seconds after the analysis.
            assertFailure(() -> analyzer.analyzeSegments(List.of("alice", "seoul", "bob"), OPTIONS, LIMITS),
                    PrivacyFailureCode.ANALYZER_TIMEOUT);
            // Blank texts need no calls.
            assertThat(analyzer.analyzeSegments(List.of("alice", "", " ", "seoul", ""), OPTIONS, LIMITS))
                    .hasSize(5);
        }
    }

    @Test
    void stopsWithAnInterruptedFailureAndKeepsTheInterruptFlag() {
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            Thread.currentThread().interrupt();
            try {
                assertFailure(() -> analyzer.analyze("alice", OPTIONS, LIMITS),
                        PrivacyFailureCode.ANALYSIS_INTERRUPTED);
                assertThat(Thread.currentThread().isInterrupted()).isTrue();
                assertFailure(() -> analyzer.analyzeSegments(List.of("alice", "bob"), OPTIONS, LIMITS),
                        PrivacyFailureCode.ANALYSIS_INTERRUPTED);
                assertThat(Thread.currentThread().isInterrupted()).isTrue();
            } finally {
                Thread.interrupted();
            }
            assertThat(analyzer.analyze("alice", OPTIONS, LIMITS)).hasSize(1);
        }
    }

    @Test
    void reportsANonFiniteModelScoreAsAnInvalidResponse() {
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build())) {
            assertFailure(() -> analyzer.analyze("alice is broken", OPTIONS, LIMITS),
                    PrivacyFailureCode.ANALYZER_RESPONSE_INVALID);
            assertThat(analyzer.analyze("alice", OPTIONS, LIMITS)).hasSize(1);
        }
    }

    @Test
    void failsAfterCloseAndAllowsRepeatedClose() {
        OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(SyntheticModel.config().build());
        assertThat(analyzer.analyze("alice", OPTIONS, LIMITS)).hasSize(1);

        analyzer.close();
        analyzer.close();

        assertFailure(() -> analyzer.analyze("alice", OPTIONS, LIMITS), PrivacyFailureCode.ANALYZER_EXECUTION_FAILED);
        assertFailure(() -> analyzer.analyzeSegments(List.of("alice"), OPTIONS, LIMITS),
                PrivacyFailureCode.ANALYZER_EXECUTION_FAILED);
    }

    @Test
    void concurrentCallsReturnTheSameResultsAsSequentialCalls() throws Exception {
        List<String> texts = List.of(
                "alice smith in seoul city",
                "😀 홍길동 and bob",
                "nothing to find here",
                SyntheticModel.LONG_TEXT);
        OnnxPiiAnalyzerConfig config = SyntheticModel.config().windowSize(8).overlapSize(2).build();
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try (OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config)) {
            List<List<PiiSpan>> expected = texts.stream().map(text -> analyzer.analyze(text, OPTIONS, LIMITS)).toList();
            List<Future<List<List<PiiSpan>>>> futures = new ArrayList<>();
            for (int worker = 0; worker < 8; worker++) {
                boolean segmented = worker % 2 == 0;
                futures.add(executor.submit(() -> {
                    List<List<PiiSpan>> last = null;
                    for (int round = 0; round < 25; round++) {
                        last = segmented
                                ? analyzer.analyzeSegments(texts, OPTIONS, LIMITS)
                                : texts.stream().map(text -> analyzer.analyze(text, OPTIONS, LIMITS)).toList();
                        if (!last.equals(expected)) {
                            return last;
                        }
                    }
                    return last;
                }));
            }
            for (Future<List<List<PiiSpan>>> future : futures) {
                assertThat(future.get(60, TimeUnit.SECONDS)).isEqualTo(expected);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void closeDuringConcurrentCallsFailsLaterCallsWithoutCrashing() throws Exception {
        OnnxPiiAnalyzerConfig config = SyntheticModel.config().windowSize(8).overlapSize(2).build();
        ExecutorService executor = Executors.newFixedThreadPool(4);
        OnnxPiiAnalyzer analyzer = new OnnxPiiAnalyzer(config);
        try {
            String text = SyntheticModel.LONG_TEXT;
            List<PiiSpan> expected = analyzer.analyze(text, OPTIONS, LIMITS);
            List<Future<PrivacyFailureCode>> futures = new ArrayList<>();
            for (int worker = 0; worker < 4; worker++) {
                futures.add(executor.submit(() -> {
                    while (true) {
                        try {
                            assertThat(analyzer.analyze(text, OPTIONS, LIMITS)).isEqualTo(expected);
                        } catch (PrivacyGuardrailException failure) {
                            return failure.code();
                        }
                    }
                }));
            }
            Thread.sleep(100);
            analyzer.close();
            for (Future<PrivacyFailureCode> future : futures) {
                assertThat(future.get(60, TimeUnit.SECONDS)).isEqualTo(PrivacyFailureCode.ANALYZER_EXECUTION_FAILED);
            }
        } finally {
            analyzer.close();
            executor.shutdownNow();
        }
    }

    private static LongSupplier secondsPerReading() {
        AtomicLong readings = new AtomicLong();
        return () -> TimeUnit.SECONDS.toNanos(readings.getAndIncrement());
    }

    private static void assertWholeEntitiesAndTheirParts(List<PiiSpan> actual, List<PiiSpan> wholeEntities) {
        // At least one window reports each entity whole, with the score that one window gives it.
        assertThat(actual).containsAll(wholeEntities);
        // Every other span is a part of one of those entities, reported by a window that cut it.
        assertThat(actual).allSatisfy(span -> assertThat(wholeEntities).anySatisfy(entity -> {
            assertThat(entity.entityType()).isEqualTo(span.entityType());
            assertThat(entity.start()).isLessThanOrEqualTo(span.start());
            assertThat(entity.end()).isGreaterThanOrEqualTo(span.end());
        }));
        assertThat(actual).doesNotHaveDuplicates();
        assertThat(actual).isSortedAccordingTo(
                Comparator.comparingInt(PiiSpan::start).thenComparingInt(PiiSpan::end));
    }

    private static void assertSpan(String text, PiiSpan span, String entityType, String value, double score) {
        assertThat(span.entityType()).isEqualTo(entityType);
        assertThat(text.substring(span.start(), span.end())).isEqualTo(value);
        assertThat(span.score()).isCloseTo(score, within(1e-6));
    }

    private static void assertFailure(Runnable call, PrivacyFailureCode code) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(PrivacyGuardrailException.class, failure -> {
                    assertThat(failure.code()).isEqualTo(code);
                    assertThat(failure.phase()).isEqualTo(PrivacyPhase.ANALYSIS);
                    assertThat(failure.getCause()).isNull();
                });
    }
}
