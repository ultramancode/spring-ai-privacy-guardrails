# Changelog

## [0.6.0]

This release adds per-tool policy builders and inspector observations, and changes the opaque token format so that models copy tokens into tool calls more accurately.

### Added

- Added `ToolAuthorizationPolicy` to give each tool its own authorization rule.
- Added `ToolDisclosurePolicy.builder()` to list the entity types each tool may receive as original values.
- Added a Micrometer observation named `spring.ai.inspector` for each inspector execution, with the inspector ID, phase, decision and failure code.
- Added `OpaquePiiTokenFormat.pattern()` to match the opaque tokens of every entity type.
- Added a startup warning when registered `PiiRule` beans do not run because `spring.ai.privacy.rules.enabled` is not set.

### Changed

- Changed the opaque token format from `[PII_EMAIL_ADDRESS_1:<nonce>]` to `PII-EMAIL_ADDRESS_1-<nonce>`.
- Ran registered `PiiRule` beans without requiring their IDs in `spring.ai.privacy.rules.include` when `spring.ai.privacy.rules.enabled=true`.
- Ran streaming guardrail callbacks under the caller's Micrometer observation, so observers, tool authorization policies and tools can find the request from the current observation. Reactor's automatic context propagation is not required.
- Reported the request number and field in the failure message of `PrivacyTestProbeAssert.modelRequestsDoNotContainRawValues(...)`.

### Documentation

- Added "Relate Events to a Request" to the observability guide.

### Compatibility

- Removed `ToolDisclosurePolicy.allowEntityTypesByToolName(...)`. Replace `allowEntityTypesByToolName(Map.of("sendEmail", List.of("EMAIL_ADDRESS")))` with `ToolDisclosurePolicy.builder().tool("sendEmail", "EMAIL_ADDRESS").build()`. ([#90](https://github.com/ultramancode/spring-ai-privacy-guardrails/pull/90))
- Code that finds tokens with its own regular expression must follow the new token format. Use `OpaquePiiTokenFormat.pattern()` or `patternForEntityType(...)` instead. ([#84](https://github.com/ultramancode/spring-ai-privacy-guardrails/pull/84))
- Applications that registered a `PiiRule` bean without selecting it now run that rule. Add its ID to `spring.ai.privacy.rules.exclude` to keep it off. ([#86](https://github.com/ultramancode/spring-ai-privacy-guardrails/pull/86))
- Removed `PrivacySecurityChatClientFactory` and its auto-configuration. Use `GuardrailsChatClientFactory` instead. ([#82](https://github.com/ultramancode/spring-ai-privacy-guardrails/pull/82))
- Made the `PrivacyOutputAdvisor` constructors package-private. Configure output protection through `PrivacyChatClientConfigurer` or `GuardrailsPolicy`, and create a separate client for requests that need different output protection. ([#78](https://github.com/ultramancode/spring-ai-privacy-guardrails/pull/78))
- Removed `PrivacyChatClientConfigurer.apply(int)`, and the configurer no longer implements `IntFunction`. Use `forToolAdvisorOrder(int)`, or `privacy::forToolAdvisorOrder` where an `IntFunction` is required. ([#82](https://github.com/ultramancode/spring-ai-privacy-guardrails/pull/82))

## [0.5.0]

This release expands the built-in PII rules and adds excluded values, simplified tokens in final responses and user question context for output inspection.

### Added

- Added a `US` preset with `us-phone`, `us-ssn`, `us-itin` and `us-mbi`, and added `kr-frn`, `kr-brn` and `kr-driver-license` to the `KR` preset.
- Added the `iban` rule to the `COMMON` preset.
- Added `spring.ai.privacy.analysis.excluded-values` to remove detections that exactly match a listed value.
- Added `outputProtection().simplifyTokens(true)` to show tokens in final responses as markers such as `[PERSON_1]`.
- Passed the latest user message to output inspection and added `KananaSafeguardOutputProtocol` for Kanana Safeguard 8B.

### Changed

- Updated the default Spring AI baseline to 2.0.2, the OpenAI Java SDK to 4.80.0 and Jackson to 3.1.7.
- Removed the `PII_` prefix from simplified inspection tokens, as in `[EMAIL_ADDRESS_1]`.

### Fixed

- Counted `java.net.URL` media by its address text in response limits, like `String` and `URI` media.

### Documentation

- Added demo previews and a runtime observation guide, and explained Presidio confidence scores and the `PRESIDIO` floor.

### Compatibility

- Renamed the `KOREAN_RRN` entity type to `KR_RRN`. Allowlists that still use it fail at startup, but entity aliases and tool disclosure policies do not, so check them as well.
- Changed `InspectionFinding.score()` to return `OptionalDouble` instead of a nullable `Double`. Use the three-argument constructor for findings without a score.
- Made the `PrivacyLifecycleAdvisor`, `PrivacyInputAdvisor`, `PrivacyToolContextAdvisor` and `PrivacyToolCallValidationAdvisor` constructors package-private because they work only when `PrivacyChatClientConfigurer` registers them.
- Applications that use the `COMMON` preset now also detect IBANs.

## [0.4.0]

This release adds content inspection and unifies client configuration for privacy protection, tool authorization and inspection.

### Added

- Added rule-based, ONNX and HTTP inspection for model input and optional final output.
- Added `GuardrailsChatClientFactory` and `GuardrailsPolicy` for independent or combined feature setup.
- Added built-in PII rules with `COMMON` and `KR` presets.

### Changed

- Limited PII detection and transformation to runtime values, preserving JSON keys, map keys, tool definitions and output schemas.
- Reused successful analysis and completed tokenization within a privacy session.

### Fixed

- Fixed JSON output protection and output-size limit enforcement.

### Compatibility

Unifying the three features introduces breaking changes to public APIs and configuration.

- Reorganized client integration and analyzer APIs. Moved output protection, tool disclosure and response-limit settings to client policies.
- Replaced regex analyzer APIs and properties with rule-based APIs and `spring.ai.privacy.rules.*`. Changed the provider ID from `REGEX` to `RULES`.
- Changed the opaque PII token format.

## [0.3.0]

This release adds optional Spring Security-based tool authorization and improves PII analysis for structured inputs.

### Added

- Added optional Spring Security tool authorization and a Spring Boot starter.
- Added a Security scenario to the Privacy Boundary Inspector.

### Fixed

- Fixed PII detection in structured JSON by analyzing keys and values independently.
- Applied the existing input-size limit to direct core text operations.

### Documentation

- Added tool authorization guides. Updated the English and Korean documentation and demo visuals.

### Compatibility

- Removed the `spring.ai.privacy.enabled` property. Privacy components are now configured based on registered analyzer or service beans.

### New Contributors

- Thanks to [@NewChoBo](https://github.com/NewChoBo) for the contribution in [#36](https://github.com/ultramancode/spring-ai-privacy-guardrails/pull/36).

## [0.2.1]

This maintenance release refreshes upstream compatibility baselines and CI coverage without changing public APIs or privacy-enforcement behavior.

### Changed

- Updated the default Spring AI baseline to 2.0.1 and Spring Boot to 4.1.1.
- Updated Presidio Analyzer to 2.2.364 and Apache OpenNLP to 2.5.11.

### Documentation

- Improved navigation across the English and Korean documentation, including a Korean documentation home.
- Documented the project's mention in the official Spring Blog post [This Week in Spring — August 18, 2026](https://spring.io/blog/2026/08/18/this-week-in-spring-august-18-2026/).

### Compatibility

- Retained Java 17 CI verification for Spring AI 2.0.0 alongside the default 2.0.1 baseline.
- Verified the live Presidio integration on Java 17.
- No breaking changes.

## [0.2.0]

This release lowers the Java baseline to 17 and adds privacy-safe runtime observation for supported Spring AI privacy boundaries.

### Added

- Added `PrivacyEnforcementObserver` for model, tool-input, tool-result, and application-output boundaries with privacy-safe `PROTECTED`, `DISCLOSED`, and `BLOCKED` outcomes.

### Changed

- Lowered the minimum Java baseline from 21 to 17 while retaining compatibility verification on Java 17, 21, and 25.

### Documentation

- Added Getting Started guides, demo videos, and screenshots.

### Compatibility

- Existing applications do not need to configure a `PrivacyEnforcementObserver`; privacy enforcement behavior remains unchanged when no observer is registered.
- No breaking changes.

## [0.1.1]

This release adds runnable privacy-boundary demos and expands integration-test coverage.

### Added

- Added runnable RAG and Streamable HTTP MCP demos that show privacy boundaries at runtime.
- Added an English and Korean Privacy Boundary Inspector covering Local Tool, RAG, and MCP scenarios.
- Expanded integration-test coverage for PII protection in VectorStore RAG flows and cleanup after stream cancellation.
- Added English and Korean sample guides and refreshed Inspector demo GIFs.

### Compatibility

- Public APIs and runtime behavior of the published library modules remain unchanged.
- No breaking changes.

## [0.1.0]

Initial public release.
