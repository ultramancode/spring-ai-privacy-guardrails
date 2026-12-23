package io.github.ultramancode.springai.privacy.inspection.springai;

import io.github.ultramancode.springai.privacy.inspection.core.ContentInspector;
import io.github.ultramancode.springai.privacy.inspection.core.ContentSegment;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionDecision;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionException;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionFailureCode;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionFailurePolicy;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionFinding;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionLimits;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionReport;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionRequest;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionResult;
import io.github.ultramancode.springai.privacy.inspection.core.InspectionService;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class InspectionEnforcementTest {

    @Test
    void observerExceptionsAreLoggedAndDoNotChangeTheDecision(CapturedOutput output) {
        InspectionObserver observer = new InspectionObserver() {
            @Override
            public void onInspection(InspectionReport report, InspectionExecution execution) {
                throw sneakyThrow(new IOException("report not recorded"));
            }

            @Override
            public void onFailure(InspectionException failure, InspectionExecution execution) {
                throw sneakyThrow(new IOException("failure not recorded"));
            }
        };
        InspectionEnforcement enforcement = new InspectionEnforcement(InspectionTestSupport.attackBlockingService(),
            InspectionLimits.defaults(), observer, ObservationRegistry.NOOP, null);
        InspectionExecution execution = new InspectionExecution(InspectionExecution.Phase.MODEL_REQUEST, false);
        ContentSegment attack = new ContentSegment("segment", ContentSegment.Role.USER,
            ContentSegment.PrivacyProcessingStatus.UNKNOWN, "attack");

        assertThatThrownBy(() -> enforcement.inspectAndEnforce(() -> List.of(attack), null, execution))
            .isInstanceOf(InspectionBlockedException.class);
        assertThatThrownBy(() -> enforcement.inspectAndEnforce(() -> {
            throw new IllegalStateException("content unavailable");
        }, null, execution)).isInstanceOf(InspectionException.class);

        assertThat(output).contains("WARN", "InspectionObserver threw an exception",
            "IOException: report not recorded", "IOException: failure not recorded");
    }

    @ParameterizedTest
    @EnumSource(InspectionResult.Status.class)
    void interruptionDuringObserverPreservesResultsAndNotifiesFailure(InspectionResult.Status resultStatus) {
        ContentSegment segment = new ContentSegment("segment", ContentSegment.Role.USER,
                ContentSegment.PrivacyProcessingStatus.UNKNOWN, "synthetic-private-text");
        List<InspectionFinding> findings = List.of(new InspectionFinding(
                segment.id(), InspectionFinding.Category.PROMPT_INJECTION, "test.detected", 0.9));
        InspectionResult inspectorResult;
        if (resultStatus == InspectionResult.Status.COMPLETED) {
            inspectorResult = InspectionResult.completed(Set.of(segment.id()), findings);
        } else {
            inspectorResult = InspectionResult.failed(
                    InspectionFailureCode.MODEL_ERROR, Set.of(segment.id()), findings);
        }
        ContentInspector inspector = new ContentInspector() {
            @Override
            public InspectionResult inspect(InspectionRequest request) {
                return inspectorResult;
            }

            @Override
            public String inspectorId() {
                return "test";
            }

            @Override
            public boolean requiresPrivacyProcessedContent() {
                return false;
            }
        };
        List<InspectionReport> observedReports = new ArrayList<>();
        List<InspectionException> observedFailures = new ArrayList<>();
        InspectionObserver observer = new InspectionObserver() {
            @Override
            public void onInspection(InspectionReport report, InspectionExecution execution) {
                observedReports.add(report);
                Thread.currentThread().interrupt();
            }

            @Override
            public void onFailure(InspectionException failure, InspectionExecution execution) {
                observedFailures.add(failure);
            }
        };
        InspectionService inspectionService = new InspectionService(List.of(inspector),
                (inspectorId, inspectedFindings) -> InspectionDecision.ALLOW, InspectionFailurePolicy.FAIL_OPEN);
        InspectionEnforcement enforcement = new InspectionEnforcement(
            inspectionService, InspectionLimits.defaults(), observer, ObservationRegistry.NOOP, null);
        List<InspectionReport.Outcome> expectedOutcomes =
                List.of(new InspectionReport.Outcome(inspector.inspectorId(), true, inspectorResult));

        try {
            assertThatThrownBy(() -> enforcement.inspectAndEnforce(() -> List.of(segment), null,
                new InspectionExecution(InspectionExecution.Phase.MODEL_REQUEST, false)))
                .isInstanceOfSatisfying(InspectionException.class, failure -> {
                    assertThat(failure.code()).isEqualTo(InspectionFailureCode.CANCELLED);
                    assertThat(failure).hasNoCause();
                    assertThat(failure.report()).contains(
                        new InspectionReport(InspectionDecision.BLOCK, expectedOutcomes));
                    assertThat(observedFailures).containsExactly(failure);
                });
            assertThat(observedReports).containsExactly(
                    new InspectionReport(InspectionDecision.ALLOW, expectedOutcomes));
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    /** Throws a checked exception without declaring it, as Kotlin code and Lombok's {@code @SneakyThrows} can. */
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException sneakyThrow(Throwable exception) throws T {
        throw (T) exception;
    }
}
