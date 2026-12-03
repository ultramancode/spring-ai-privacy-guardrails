package io.github.ultramancode.springai.privacy.springai;

import io.github.ultramancode.springai.privacy.core.PrivacyService;

final class TestPrivacyAdvisors {

    private TestPrivacyAdvisors() {
    }

    static PrivacyLifecycleAdvisor lifecycle(PrivacyService service) {
        return new PrivacyLifecycleAdvisor(service, null);
    }

    static PrivacyOutputAdvisor output(PrivacyService service) {
        return output(service, PrivacyOutputAdvisor.DEFAULT_ACTION, PrivacyOutputAdvisor.DEFAULT_BLOCK_EXCEPTION_MESSAGE);
    }

    static PrivacyOutputAdvisor output(PrivacyService service, PrivacyOutputAction action, String blockMessage) {
        return output(service, action, blockMessage, PrivacyResponseInspectionLimits.defaults());
    }

    static PrivacyOutputAdvisor output(PrivacyService service, PrivacyOutputAction action, String blockMessage,
            PrivacyResponseInspectionLimits limits) {
        return output(service, action, blockMessage, limits, PrivacyEnforcementObserver.noop());
    }

    static PrivacyOutputAdvisor output(PrivacyService service, PrivacyOutputAction action, String blockMessage,
            PrivacyResponseInspectionLimits limits, PrivacyEnforcementObserver observer) {
        return new PrivacyOutputAdvisor(service, action, blockMessage, limits, observer,
                PrivacyOutputAdvisor.DEFAULT_ORDER, false);
    }

    static PrivacyToolContextAdvisor toolContext(PrivacyService service) {
        return toolContext(service, null);
    }

    static PrivacyToolContextAdvisor toolContext(PrivacyService service, PrivacyToolCallbackFactory expectedFactory) {
        return new PrivacyToolContextAdvisor(service, expectedFactory, PrivacyToolContextAdvisor.DEFAULT_ORDER);
    }

    static PrivacyToolCallValidationAdvisor toolCallValidation(PrivacyService service) {
        return toolCallValidation(service, PrivacyToolCallValidationAdvisor.DEFAULT_ORDER);
    }

    static PrivacyToolCallValidationAdvisor toolCallValidation(PrivacyService service, int order) {
        return new PrivacyToolCallValidationAdvisor(service, PrivacyResponseInspectionLimits.defaults(), order);
    }

    static PrivacyToolCallValidationAdvisor toolCallValidation(PrivacyService service, PrivacyResponseInspectionLimits limits) {
        return new PrivacyToolCallValidationAdvisor(service, limits, PrivacyToolCallValidationAdvisor.DEFAULT_ORDER);
    }
}
