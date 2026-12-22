package io.github.ultramancode.springai.privacy.springai;

import io.github.ultramancode.springai.privacy.core.PrivacyFailureSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

/** Isolates optional enforcement observers from the privacy boundary. */
final class PrivacyEnforcementNotifier {

    private static final Logger logger = LoggerFactory.getLogger(PrivacyEnforcementNotifier.class);

    private final PrivacyEnforcementObserver observer;

    PrivacyEnforcementNotifier(PrivacyEnforcementObserver observer) {
        this.observer = Objects.requireNonNull(observer, "observer must not be null");
    }

    void notify(
            PrivacyEnforcementBoundary boundary,
            PrivacyEnforcementOutcome outcome
    ) {
        PrivacyEnforcementEvent event = new PrivacyEnforcementEvent(boundary, outcome);
        try {
            this.observer.onEnforcement(event);
        } catch (Throwable observerFailure) {
            PrivacyFailureSanitizer.rethrowIfFatal(observerFailure);
            logger.warn("PrivacyEnforcementObserver threw an exception. Privacy enforcement is not affected.",
                    observerFailure);
        }
    }
}
