package io.github.ultramancode.springai.privacy.autoconfigure;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.core.env.Environment;

import java.util.List;

/** Warns when PiiRule beans are registered but spring.ai.privacy.rules.enabled is not set, so the rules do not run. */
final class PiiRuleBeanDiagnostics {

    private static final Log logger = LogFactory.getLog(PiiRuleBeanDiagnostics.class);

    private static final String RULES_ENABLED = "spring.ai.privacy.rules.enabled";

    /** Setting the property to false is a deliberate choice, so only a missing property is reported. */
    PiiRuleBeanDiagnostics(Environment environment, List<String> ruleBeanNames) {
        if (!environment.containsProperty(RULES_ENABLED)) {
            logger.warn("PiiRule beans " + ruleBeanNames + " are registered but '" + RULES_ENABLED
                + "' is not set, so these rules do not run. Set it to true to run them, or to false"
                + " to turn off this warning.");
        }
    }
}
