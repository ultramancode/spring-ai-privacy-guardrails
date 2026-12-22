---
description: >-
  Configure PII detection, tokenization, per-tool disclosure, output protection
  and processing limits.
---

# Privacy Protection

**English** | [한국어](ko/privacy.md)

Privacy protection replaces detected PII with request-scoped opaque tokens before
sending it to a model. Tools receive only the original values allowed by policy,
and their results are protected before reaching the model or application.

Choose analyzers for your data, then select `privacy()` in the client policy.
See [Configuration](configuration.md) for dependencies, client creation and feature selection.

Standard Spring AI messages and `DeepSeekAssistantMessage` are supported. Other
provider-specific or custom messages are rejected to prevent PII in unknown fields
from passing through unprotected.

[Getting started](getting-started.md) · [Rules and presets](#local-rules-and-presets) · [Tool disclosure](#per-tool-original-disclosure) · [Output protection](#output-policy-and-streaming) · [Troubleshooting](troubleshooting.md)

## Choose an Analyzer

The following analyzers provide detection results to the same protection flow.
You can also [combine analyzers](#detection-and-resolution).

| Analyzer | Detection |
| --- | --- |
| [Presidio](#presidio-analyzer) | PII detection through a Presidio service |
| [OpenNLP](#opennlp-analyzer) | Named entity recognition with models in the application JVM |
| [ONNX](#onnx-analyzer) | Named entity recognition with ONNX token classification models in the application JVM |
| [Local rules](#local-rules-and-presets) | Built-in rules or application-defined patterns and validation logic |

To connect another detection model or service, implement `PiiAnalyzer` and register it
as a [custom analyzer](#custom-analyzers).

## Configuration Properties

Unless a full path is shown, all properties in the following table are
configured under `spring.ai.privacy`.

| Property | Default | Meaning |
| --- | --- | --- |
| `analysis.language` | `en` | Case-insensitive ASCII language code, canonicalized to lowercase before it is passed to analyzers. |
| `analysis.included-entity-types` | empty | Detection allowlist. Only the entity types in the list are protected. If the list is empty, every detected type is protected. |
| `analysis.minimum-score` | `0.0` | Minimum confidence for accepting a detection, applied to all analyzers. |
| `analysis.excluded-values` | empty | Values removed from detection results when a detection matches them exactly. |
| `analysis.mode` | `UNION` | How analyzers run and their results are combined. See [Detection and Resolution](#detection-and-resolution). |
| `analysis.primary-provider` | unset | Case-insensitive ID of the primary analyzer used by `PRIMARY` and `PRIMARY_WITH_FALLBACK` modes and the `REQUIRE_PRIMARY` failure policy. |
| `analysis.supplemental-providers` | empty | IDs of supplemental analyzers that run with the primary analyzer to extend detection coverage. |
| `analysis.failure-policy` | `REQUIRE_ALL` | Failure policy for analyzer availability. |
| `analysis.provider-minimum-scores` | empty | Confidence floor by provider ID. The effective floor is the greater of the global and provider-specific values. |
| `analysis.entity-aliases` | empty | Explicit mappings from analyzer entity labels to canonical types. |
| `analysis.type-conflict-fallback` | `PII` | Type used when an overlap type conflict cannot be resolved. |
| `rules.enabled` | `false` | Enables automatic configuration of a local RULES analyzer. |
| `rules.presets` | `[]` | Selected preset names. COMMON is not implicit. |
| `rules.include` | `[]` | Additional registered rule IDs to execute. |
| `rules.exclude` | `[]` | Registered rule IDs to exclude. |
| `processing.max-text-characters` | `1000000` | Maximum length of one text or JSON document. Batch analysis uses the combined length of all texts. |
| `processing.max-output-characters` | `8000000` | Maximum output length per transformation, including unchanged text. |
| `processing.max-value-tree-characters` | `1000000` | Maximum combined length of string values, map keys, and numeric representations in one value tree or JSON document. Direct value-tree tokenization also bounds combined `BigDecimal` analysis text by this value. |
| `processing.max-value-tree-nodes` | `100000` | Maximum node count in a value tree or JSON document, including containers, scalar values, and map keys. |
| `processing.max-depth` | `128` | Maximum nesting depth in a value tree or JSON document. |
| `processing.max-analysis-segments` | `100000` | Maximum number of texts in one batch analysis. |
| `processing.max-result-spans` | `100000` | Maximum raw spans accepted from analyzers or callers in one analysis. Newly produced analyzer spans are summed across session batches. Reused results are not counted again. |
| `presidio.enabled` | `false` | Enables the Presidio analyzer. |
| `presidio.analyzer-url` | `http://localhost:5002` | Base analyzer URI. |
| `presidio.timeout` | `5s` | Timeout for each HTTP attempt, including response-body completion, and for each health check. |
| `presidio.max-retries` | `1` | Number of retries after the initial attempt. |
| `presidio.retry-backoff` | `300ms` | Delay between attempts. |
| `presidio.max-response-bytes` | `8388608` | Maximum Presidio response-body size in bytes. |
| `presidio.max-response-depth` | `64` | Maximum JSON nesting depth in a Presidio response. |
| `presidio.headers` | empty | Additional HTTP headers sent with Presidio requests. `Content-Type` is managed by the library and cannot be configured here. |
| `opennlp.enabled` | `false` | Enables user-supplied local OpenNLP models. |
| `opennlp.tokenizer-model` | unset | Optional tokenizer-model resource. If omitted, `SimpleTokenizer` is used. |
| `opennlp.entity-models` | empty | Canonical entity types mapped to required name-finder model resources. |
| `onnx.enabled` | `false` | Enables the ONNX analyzer. |
| `onnx.model` | unset | Required path to the ONNX model file. |
| `onnx.tokenizer` | unset | Required path to the model's `tokenizer.json`. |
| `onnx.model-config` | unset | Required path to the model's `config.json`. |
| `onnx.label-mapping` | empty | Entity types for model labels that are reported under another name. |
| `onnx.labels-to-ignore` | empty | Model labels whose detections are not reported. |
| `onnx.window-size` | `512` | Maximum number of tokens that the model reads at once. See [Analyzer Settings](#analyzer-settings). |
| `onnx.overlap-size` | a quarter of `onnx.window-size` | Number of tokens shared by neighboring parts of a long text. |
| `onnx.intra-op-threads` | `2` | Number of CPU threads that one model run uses. |
| `onnx.timeout` | `30s` | Time allowed for one analysis. |

Rule selection lists (`rules.presets`, `rules.include`, and `rules.exclude`), Presidio
`headers`, OpenNLP `entity-models`, and ONNX `label-mapping` and `labels-to-ignore` are
empty by default. Spring Boot configuration metadata provides IDE completion.

`analysis.language` accepts a 1-to-64-character ASCII identifier made of
alphanumeric segments separated by single hyphens or underscores. Letter case
is ignored, and `core` passes the lowercase canonical form to every analyzer.
Whitespace, punctuation outside that grammar, and empty or repeated separators
are rejected rather than trimmed or repaired.

The starter provides `PrivacyService` from configured `PiiAnalyzer` beans.
For manual client integration with a `PrivacyService`, it also provides
`PrivacyChatClientConfigurer` and `PrivacyToolCallbackFactory`.

### Configuration Typo Diagnostics

The base Spring Boot starter warns when it encounters an unknown property name
inside the fixed `spring.ai.privacy` configuration defined by this library.
Warnings do not prevent application startup.

For example, the following misspelling records a warning suggesting `rules.enabled`:

```yaml
spring:
  ai:
    privacy:
      rules:
        enabledd: true
```

Diagnostics check property names within `processing`, `analysis`, and `rules`.
Unknown top-level sections, analyzer-specific settings, dynamic map keys and list
values are outside this check.

Diagnostic messages never include configuration values, credentials, or dynamic
map keys.

## Detection and Resolution

Analyzers return the positions, types, and confidence scores of detected PII.
PII categories such as `PERSON` and `EMAIL_ADDRESS` are called entity types in
configuration and APIs. The library applies entity aliases, detection allowlists,
confidence floors, excluded values, analyzer selection, and rules for overlapping
ranges to these results. Positions always refer to the original source text. Local rules,
Presidio, OpenNLP, ONNX, and custom `PiiAnalyzer` Spring beans may be combined.

`UNION` mode runs every configured analyzer and merges their detection results.
When one overlapping range fully contains another, the containing range keeps
its type. Partial overlaps are merged so that no substring of the sensitive
value is exposed. If a type conflict cannot be resolved, the result becomes the
generic `PII` type.

A detection whose text exactly matches a value listed in `analysis.excluded-values`
is removed from the results. The value is therefore not tokenized or redacted,
and it does not cause output to be blocked.

Analyzer execution failures are handled according to
`analysis.failure-policy`. With `REQUIRE_ALL`, request processing fails if any
analyzer fails. `REQUIRE_PRIMARY` requires the primary analyzer to succeed but
tolerates other analyzer failures. `ALLOW_PARTIAL` uses results from the
analyzers that succeeded, which may reduce protection coverage. The request
still fails when every analyzer fails.

The following configuration runs Presidio alongside the built-in COMMON and KR rules
and merges their results in the default `UNION` mode.

```yaml
spring:
  ai:
    privacy:
      analysis:
        entity-aliases:
          US_SSN: NATIONAL_ID
      presidio:
        enabled: true
      rules:
        enabled: true
        presets: [COMMON, KR]
```

`PRIMARY` mode runs only the primary analyzer and supplemental analyzers and
treats any configured analyzer outside that set as a configuration error.
`PRIMARY_WITH_FALLBACK` requires the `ALLOW_PARTIAL` failure policy, a primary
analyzer, and at least one configured non-primary analyzer. Supplemental
analyzers always run with the primary analyzer. Fallback analyzers run only
after the primary analyzer fails.

Adding a provider ID to `analysis.provider-minimum-scores` does not register or
enable an analyzer. It only sets the confidence floor applied to detection
results from an analyzer that is already registered. To use an analyzer,
configure `presidio.enabled` or `rules.enabled` as shown above, or register an
analyzer bean yourself.

Provider IDs identify analyzers, for example `RULES`, `PRESIDIO`, `OPENNLP`, and `ONNX`.
They are 1-to-128-character ASCII identifiers made of alphanumeric
segments separated by single hyphens (`-`) or underscores (`_`). The `core`
module treats provider IDs case-insensitively and canonicalizes them to
uppercase. Unsupported punctuation or whitespace and invalid or repeated
separators are rejected. Provider IDs must be unique within each `PrivacyService`.

Entity labels are 1-to-128-character ASCII identifiers composed of segments of
uppercase letters and digits separated by single underscores (`_`). Entity types
and aliases written in configuration must use this format. Any other format is
treated as an error.

Labels returned by an analyzer are converted to this format. English letters
become uppercase, digits are kept, and anything between them becomes one
underscore, so `first-name` becomes `FIRST_NAME`. A label becomes `PII` if it
has no English letter or digit, or if the converted name is longer than 128
characters. Even if an analyzer returns `first-name`, write it in
`entity-aliases` as `FIRST_NAME: PERSON`.

After this conversion, the library keeps the name as it is. For example, a value
that Presidio reports as `US_SSN` stays `US_SSN` in detection results, tokens,
and policies. To handle several names as one entity type, map them in
`entity-aliases`.

```yaml
spring:
  ai:
    privacy:
      analysis:
        entity-aliases:
          US_SSN: NATIONAL_ID
          KR_RRN: NATIONAL_ID
```

With this configuration, both become `NATIONAL_ID`. Use `NATIONAL_ID` in the
detection allowlist and in `ToolDisclosurePolicy`.

The detection allowlist `analysis.included-entity-types` matches names exactly,
and a detection whose name is not in the list is not protected. For example,
`[PERSON, PII]` does not protect a value reported as `US_SSN`. Add `US_SSN` to
the list to protect it.

The allowlist is checked for misspelled names at startup. `PII`, `PERSON`,
`ORGANIZATION`, `LOCATION`, `EMAIL_ADDRESS`, `PHONE_NUMBER`, `NATIONAL_ID`,
`CREDIT_CARD`, `DATE_TIME`, `IP_ADDRESS`, `URL`, `IBAN_CODE`, `CRYPTO`, `NRP`,
`MEDICAL_LICENSE`, and the target types in `entity-aliases` are always accepted.
The check for any other name depends on the analyzers.

- The local rules, OpenNLP, and ONNX analyzers automatically declare the entity
  types they can report. For example, the ONNX analyzer reads the labels from the
  model's `config.json`. If only these analyzers are used and none of them can
  report the name, the application does not start.
- Presidio does not declare its entity types. When it is used, the library logs a
  warning instead, unless the name is defined in `PiiEntityTypes`.

A custom analyzer can declare its entity types by overriding
`PiiAnalyzer.supportedEntityTypes()`. Without it, the analyzer is handled like
Presidio in this check.

### Structured JSON

Ordinary messages and tool results can still receive plain-text privacy
protection when they are not JSON. Malformed JSON is rejected only at a
boundary that specifically requires structured JSON.

For structured JSON, the library preserves property names and analyzes string
and numeric values. It skips string values that are empty or contain only
whitespace. Detected text positions are relative to the value's text.

For example, `{"name":"Alice","city":"Seoul"}` produces two analysis targets:
`Alice` and `Seoul`. External request counts and processing
costs depend on the selected analyzer and the amount of text.

### Custom Analyzers

Implement `PiiAnalyzer.analyze(text, options, limits)` to return spans for one
text.

A custom analyzer may be shared across requests, so it must be thread-safe and
reentrant. Each analyzer must provide a unique provider ID. Apply finite
deadlines to blocking work and cooperate with thread interruption.

`PiiAnalyzer.analyzeSegments(texts, options, limits)` calls `analyze(...)` for
each text by default. Override it to use an external service's batch API.
Return results separated by text in input order, with start and end positions
relative to each text.

Respect the supplied `limits` when collecting results. For batch analysis, the
span limit applies to the entire batch.

## Local Rules and Presets

Define local detection rules in Java and select them through configuration. The core module
includes COMMON, KR, and US presets. Built-in rules run only when selected by a preset or rule ID.

```yaml
spring:
  ai:
    privacy:
      rules:
        enabled: true
        presets: [COMMON, KR]
        include: [us-ssn]
        exclude: [credit-card]
```

This selects the COMMON and KR presets. `include` adds only `us-ssn` from the US preset, not the
whole preset. `exclude` removes `credit-card`, which COMMON would otherwise select.

Register application rules as individual Spring beans:

```java
@Bean
PiiRule employeeIdRule() {
    PatternPiiRule.PatternDefinition pattern = PatternPiiRule.PatternDefinition.builder()
            .expression("(?<![A-Za-z0-9_])EMP-[0-9]{4}(?![A-Za-z0-9_])")
            .score(0.90)
            .validator(candidate -> !candidate.equals("EMP-0000"))
            .build();
    return PatternPiiRule.builder()
            .id("employee-id")
            .entityType("EMPLOYEE_ID")
            .addPattern(pattern)
            .build();
}
```

With `rules.enabled=true`, a registered rule bean runs without being listed in `include`.
To turn it off, add its rule ID, such as `employee-id`, to `exclude`.

`PatternPiiRule.builder()` requires an `id`, an `entityType`, and at least one `pattern`.
Use `PiiEntityTypes` constants for library-defined labels, for example
`.entityType(PiiEntityTypes.CREDIT_CARD)`, or a string such as `"EMPLOYEE_ID"` for an application type.

`PatternPiiRule.PatternDefinition` combines a Java regular expression with a score, capture
group, and optional `Predicate<String>`. Its builder requires an expression and a score.
The capture group defaults to 0, which selects the entire match.

A predicate receives the captured candidate and returns `true` to accept it or `false`
to discard it. It can parse the candidate or apply checksum and business checks.
Without a predicate, every match is accepted.

Use `.addPattern(...)` to add one definition or `.addPatterns(...)` to add a collection.
Both methods retain previously added patterns. Patterns are evaluated in the order they
are added, each with its own score, capture group, and predicate.

For direct detection, implement `PiiRule.id()`, `entityTypes()`, and
`analyze(text, options, limits)`. Return `PiiSpan` values with positions in the original text:
UTF-16 offsets, inclusive start, and exclusive end. Return an empty list for no matches.

Preset selection is independent of analysis language.
Use `PiiAnalyzer` for independent remote services or model providers.

### Preset Selection

`PiiRulePreset` defines a named, ordered list of registered rule IDs. A rule may belong
to multiple presets or none. Registering a preset does not select it. Select a preset with
`presets` and a single rule with `include`.

`builtIns()` and `builtInsWithScores(...)` register the built-in rules and the COMMON,
KR, and US presets defined in `BuiltInPiiRules.presets()`.

Use `addRule(...)` to register one application rule or `addRules(...)` to register a collection.
Both methods retain previously registered rules. Collections are copied in iteration order.
A rule registered this way runs only when a preset or `include` selects it.

The catalog expands presets in order, appends `include`, keeps the first occurrence of each
rule ID, then applies `exclude`. COMMON must be selected explicitly.

Rule IDs use 1–64 lowercase ASCII letters or digits separated by single hyphens.
Preset names start with an ASCII letter and contain up to 64 ASCII letters, digits,
hyphens, or underscores. Both are case-sensitive.

Built-in rule IDs are available as `BuiltInPiiRuleIds` constants for Java configuration.
Use `BuiltInPiiPresetNames` constants for built-in preset names and strings for
application-defined names, such as `"COMPANY"`.

Duplicate definitions, unknown references, and an empty active selection are configuration
errors.

Automatic rule configuration is disabled by default. When `rules.enabled=true`,
Boot creates a `RuleBasedPiiAnalyzer` from the configured selection and the registered
`PiiRule` beans.

Declaring a `RuleBasedPiiAnalyzer` bean replaces automatic rule selection, even when
`rules.enabled=true`. Use `RuleBasedPiiAnalyzer` as the bean method's return type so Boot can
detect it. That bean owns rule registration and selection, including any application rules
and presets. A manually declared analyzer also works when `rules.enabled=false`.
Other analyzer providers can still run alongside it.

To define an application preset, register a `PiiRulePreset` bean. Its name must differ
from built-in presets and other registered presets:

```java
@Bean
PiiRulePreset companyPreset() {
    return new PiiRulePreset("COMPANY", List.of("employee-id", BuiltInPiiRuleIds.EMAIL));
}
```

Select it with `presets: [COMPANY]`. In pure Java, pass the rule created by
`employeeIdRule()` above to `PiiRuleCatalog`:

```java
PiiRule employeeRule = employeeIdRule();
PiiRuleCatalog catalog = PiiRuleCatalog.builder().builtIns()
        .addRule(employeeRule)
        .addPreset(new PiiRulePreset("COMPANY", List.of("employee-id", BuiltInPiiRuleIds.EMAIL)))
        .build();
RuleBasedPiiAnalyzer analyzer = catalog.analyzerBuilder()
        .presets("COMPANY", BuiltInPiiPresetNames.KR)
        .exclude(BuiltInPiiRuleIds.KR_RRN)
        .build();
List<String> ruleIds = analyzer.ruleIds();
List<String> presetNames = analyzer.presetNames();
```

`analyzerBuilder()` starts a builder for a `RuleBasedPiiAnalyzer`. `presets`, `include`,
and `exclude` accept strings or collections and default to empty. Each call copies its
values and replaces that part of the selection.

### Execution and Limits

Selected rules execute as one `RULES` provider and can run alongside Presidio, OpenNLP, and ONNX.
Excluding a local rule affects only that rule. A rule exception or invalid result fails the
entire RULES call and follows the configured provider failure policy. Accepted results must
use declared entity types and valid, nonempty ranges within the source text.

Result limits apply across rules and providers. If another span would exceed
`limits.maxResultSpans()`, a rule must throw `PrivacyGuardrailException` with code
`PAYLOAD_LIMIT_EXCEEDED` and phase `ANALYSIS`. Processing limit failures abort the operation
regardless of provider failure policy.

Rules and predicates must be thread-safe, respect interruption, and remain stable for
the analyzer's lifetime. Choose Java regular
expressions carefully: a single match can backtrack for a long time before interruption is checked.

### Built-in Rules

| Preset | Rule ID | Entity type | Supported scope |
| --- | --- | --- | --- |
| COMMON | email | `EMAIL_ADDRESS` | ASCII email addresses with dotted DNS domains. The part before `@` supports special characters such as apostrophes and exclamation marks. Addresses with a double-quoted part before `@`, internationalized addresses, and domain literals are unsupported. |
| COMMON | credit-card | `CREDIT_CARD` | 13–17 ASCII digits starting with 1, 3, 4, 50–55, or 6, with optional spaces or hyphens between digit groups. Excludes compact 13-digit numbers starting with 1. Checks Luhn. |
| COMMON | iban | `IBAN_CODE` | IBANs for the 89 countries in the SWIFT IBAN Registry, compact or in groups of four separated by spaces or hyphens, with one separator throughout. Letters may be in either case. Requires the country's IBAN length and checks the check digits. |
| KR | kr-mobile-phone | `PHONE_NUMBER` | South Korean mobile phone numbers: 010 plus eight digits, compact or consistently space/hyphen separated. Supports +82 10 forms. Other 01X prefixes, landlines, and extensions are unsupported. |
| KR | kr-rrn | `KR_RRN` | South Korean resident registration numbers: YYMMDD, a 1–4 century/sex digit, and six digits, with an optional hyphen. Checks calendar validity for 1900–2099. |
| KR | kr-frn | `KR_FRN` | South Korean foreigner registration numbers: YYMMDD, a 5–8 century/sex digit, and six digits, with an optional hyphen. Checks calendar validity for 1900–2099. |
| KR | kr-brn | `KR_BRN` | South Korean business registration numbers in the hyphenated 3-2-5 digit form. Checks the check digit. Unhyphenated numbers are unsupported. A number followed by a hyphen and a digit, such as the start of an ISBN, is not matched. |
| KR | kr-driver-license | `KR_DRIVER_LICENSE` | South Korean driver's license numbers in the 2-2-6-2 digit form, separated by hyphens or spaces throughout. Requires a region code of 11–26 or 28. Unseparated numbers are unsupported. |
| US | us-phone | `PHONE_NUMBER` | US phone numbers such as `(212) 555-1234`, `212-555-1234`, `212.555.1234`, or `212 555 1234`, optionally starting with +1 or 1. Numbers written without separators match only after +1, as in `+12125551234`. Rejects area and exchange codes that are never assigned, such as 911. Canadian and other numbers that share the +1 country code also match. |
| US | us-ssn | `US_SSN` | US Social Security numbers in the 3-2-4 digit form, separated by hyphens or spaces throughout. Rejects numbers the SSA never assigns: those starting with 000, 666, or 900–999, with 00 in the middle, or ending in 0000. Unseparated numbers are unsupported. |
| US | us-itin | `US_ITIN` | US Individual Taxpayer Identification Numbers in the 3-2-4 digit form, separated by hyphens or spaces throughout. They start with 9, and the middle two digits are 50–65, 70–88, 90–92, or 94–99. Unseparated numbers are unsupported. A number followed by a hyphen and a digit, such as the start of an ISBN, is not matched. |
| US | us-mbi | `US_MBI` | US Medicare Beneficiary Identifiers: 11 characters, compact or hyphenated 4-3-4, with the digits and letters CMS allows at each position. Letters may be in either case. |

Built-in matches have a default score of 0.85. These are heuristic scores, not measured
probabilities. Evaluate detection quality on data representative of your application.
The RRN rule validates the birth date without a checksum requirement,
because the revised issuance scheme uses randomized trailing digits
([Ministry of the Interior and Safety](https://mois.go.kr/plan2020/download/2020plan.pdf)).
The FRN rule validates the birth date in the same way, also without a checksum requirement.

Pass a map of built-in rule IDs to scores to `PiiRuleCatalog.Builder.builtInsWithScores(...)` to
set a fixed score for each specified rule. For example, register a Spring bean:

```java
@Bean
RuleBasedPiiAnalyzer localPiiAnalyzer() {
    PiiRuleCatalog catalog = PiiRuleCatalog.builder()
            .builtInsWithScores(Map.of(
                    BuiltInPiiRuleIds.EMAIL, 0.95,
                    BuiltInPiiRuleIds.KR_RRN, 0.70))
            .build();
    return catalog.analyzerBuilder()
            .presets(BuiltInPiiPresetNames.COMMON, BuiltInPiiPresetNames.KR)
            .build();
}
```

Unspecified built-in rules keep their defaults. Each score must be finite and between 0.0
and 1.0, inclusive. Unknown built-in IDs and invalid scores are rejected during registration.
Overrides preserve candidate validation and do not affect application rules or their
individual pattern scores. `analysis.minimum-score` and `analysis.provider-minimum-scores`
control which results are accepted after detection.

## Presidio Analyzer

Presidio sends the source text to the configured Presidio server for analysis.
Add its starter alongside the client starter.

Gradle:

```gradle
implementation "io.github.ultramancode:spring-ai-privacy-guardrails-presidio-spring-boot-starter:0.6.0"
```

Maven:

```xml
<dependency>
    <groupId>io.github.ultramancode</groupId>
    <artifactId>spring-ai-privacy-guardrails-presidio-spring-boot-starter</artifactId>
    <version>0.6.0</version>
</dependency>
```

Enable the analyzer and configure its server connection:

```yaml
spring:
  ai:
    privacy:
      analysis:
        language: en
      presidio:
        enabled: true
        analyzer-url: https://presidio.internal
        timeout: 5s
        max-retries: 1
        retry-backoff: 300ms
        max-response-bytes: 8388608
        max-response-depth: 64
        headers:
          X-API-Key: ${PRESIDIO_API_KEY}
```

Set `analyzer-url` to the Presidio server's HTTP(S) address. The default is
`http://localhost:5002`. Change it if your server runs at a different address.
When credentials are required, keep them out of the URL and use `headers`
together with the application's secret-management facilities.

Use Presidio Analyzer 2.2.361 or later to analyze structured JSON. Texts are
sent in batches to reduce network requests. Large inputs may require multiple
requests. Each text is analyzed independently.

`timeout` applies to each HTTP request through complete Presidio response-body
receipt. Transport failures, `timeout` expiration, HTTP 408/429 responses, and
5xx responses are retried according to `max-retries`. Other 4xx responses fail
immediately.

`max-response-depth` applies to Presidio responses. Use `processing.max-depth`
for application value trees and JSON documents. A Presidio response that exceeds
the size or depth limit causes an `ANALYZER_RESPONSE_INVALID` failure, handled
according to the configured provider failure policy.

When Spring Boot health support is available, the Presidio service can also be
included in application health checks.

The local Docker setup is in
[samples/presidio](https://github.com/ultramancode/spring-ai-privacy-guardrails/tree/v0.6.0/samples/presidio).

### Presidio Confidence Scores

Presidio gives weak matches a low confidence score. When a context word for the
match's entity type, such as `account` for `US_BANK_NUMBER`, appears within the
five words before the match, Presidio adds 0.35 to the score by default and
raises the result to 0.4 if it is still lower. Change these values and the context words in
the Presidio server, not in this library.

| Text | `US_BANK_NUMBER` score |
| --- | --- |
| `My order is 48213957` | 0.05 |
| `My account is 48213957` | 0.4 |

With the default `analysis.minimum-score` of `0.0`, both numbers are protected.
To drop low-scoring Presidio results, set a confidence floor for the `PRESIDIO`
provider:

```yaml
spring:
  ai:
    privacy:
      analysis:
        provider-minimum-scores:
          PRESIDIO: 0.4
```

With this floor, only the account number in the examples above is detected.

## OpenNLP Analyzer

Use compatible OpenNLP NER models to analyze PII in the application JVM.
Add its starter alongside the client starter and supply model files for the target language and entities.

Gradle:

```gradle
implementation "io.github.ultramancode:spring-ai-privacy-guardrails-opennlp-spring-boot-starter:0.6.0"
```

Maven:

```xml
<dependency>
    <groupId>io.github.ultramancode</groupId>
    <artifactId>spring-ai-privacy-guardrails-opennlp-spring-boot-starter</artifactId>
    <version>0.6.0</version>
</dependency>
```

Enable the analyzer and configure the model resources:

```yaml
spring:
  ai:
    privacy:
      analysis:
        language: en
      opennlp:
        enabled: true
        tokenizer-model: classpath:/models/en-token.bin
        entity-models:
          PERSON: classpath:/models/en-ner-person.bin
          ORGANIZATION: classpath:/models/en-ner-organization.bin
```

When `tokenizer-model` is not configured, OpenNLP `SimpleTokenizer` is used.
Configure `entity-models` with the NER model file for each entity type. Detection
quality may change when the NER model and tokenization strategy are not
compatible, so validate the configuration against representative application
data.

The
[runnable sample guide](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.6.0/samples/spring-ai-demo/README.md#optional-jvm-only-opennlp-adapter)
shows how to prepare models, configure the application, and run a live
integration test.

## ONNX Analyzer

The ONNX analyzer runs a named entity recognition (NER) model inside the application JVM,
without a separate server. Such a model reads a text and marks the parts that are names,
phone numbers and similar values. Hugging Face lists these models under the task
Token Classification. The model file is in the ONNX format and runs on the CPU through
ONNX Runtime. The selected model determines what is detected and how well.
Add its starter alongside the client starter. The starter is available from version 0.7.0.

Gradle:

```gradle
implementation "io.github.ultramancode:spring-ai-privacy-guardrails-onnx-spring-boot-starter:0.7.0"
```

Maven:

```xml
<dependency>
    <groupId>io.github.ultramancode</groupId>
    <artifactId>spring-ai-privacy-guardrails-onnx-spring-boot-starter</artifactId>
    <version>0.7.0</version>
</dependency>
```

Prepare three files of one model:

| File | Role |
| --- | --- |
| The ONNX model, usually `model.onnx` | The model itself |
| `tokenizer.json` | How the model splits a text into tokens. A token is a word or a piece of a word |
| `config.json` | The model's settings, including the names of its labels |

Download them from the model's repository on Hugging Face. The table under
[Verified Models](#verified-models) lists the models that the library is tested with.
Some repositories keep part of the model in extra files next to the ONNX file, such as
`model.onnx_data`. Keep those files in the same directory.

Enable the analyzer and configure the files and labels:

```yaml
spring:
  ai:
    privacy:
      onnx:
        enabled: true
        model: models/pii/model.onnx
        tokenizer: models/pii/tokenizer.json
        model-config: models/pii/config.json
        label-mapping:
          NAME: PERSON
          PHONE: PHONE_NUMBER
          RRN: KR_RRN
        labels-to-ignore:
          - QUANTITY
          - TIME
```

A relative path starts from the application's working directory. A model packaged inside
the application JAR cannot be loaded, so deploy the files next to the application.

The labels come from the model's `config.json`. Open the file and find `id2label`,
which looks like this:

```json
"id2label": {
  "0": "O",
  "1": "B-NAME",
  "2": "I-NAME",
  "3": "B-PHONE",
  "4": "I-PHONE"
}
```

`B-NAME` and `I-NAME` are one label, `NAME`. The model reads a text as a sequence of
tokens. It puts `B-` on the first token of a value and `I-` on the tokens that follow.
`O` means that a token is not part of a detection. In the settings, write a label without
the prefix and spell it as the file does. The example above assumes a model with the
labels `NAME`, `PHONE`, `RRN`, `CARD_NUMBER`, `QUANTITY` and `TIME`.

The analyzer reports every label that the model predicts:

- `label-mapping` reports a label under another entity type. You can use
  any valid entity label as an entity type, such as `EMPLOYEE_ID`.
- A label that is not mapped is reported under its own name in uppercase. English letters
  and digits are kept, and anything between them becomes one underscore. A label
  `first-name` is reported as `FIRST_NAME`. A label that already has this form, such as
  `CARD_NUMBER` in the example, is reported unchanged. A label without an English letter
  or digit is reported as `PII`. Map such a label to give it a name.
- `labels-to-ignore` leaves labels out of the result.

If a label contains characters such as spaces or non-English letters, write it in brackets
and quotes in `label-mapping`, as in `"[full name]": PERSON`. Otherwise Spring Boot removes
those characters and the mapping does not work.

Check the labels in the model's `config.json`. Ignore those that are not personal data
in your application, such as quantities and times in the example.

### Model Requirements

The analyzer runs token classification models of the following form. You do not need to
check a model by hand. A model that does not fit fails at startup with an
`IllegalArgumentException` that names the cause.

| Component | Supported form |
| --- | --- |
| Inputs | The model takes token IDs as `input_ids`. If it also takes `attention_mask` or `token_type_ids`, the analyzer creates those values and passes them as well |
| Output | A score for each label of each token, called logits. The output is named `logits` or is the model's only output |
| Labels | The `id2label` map in `config.json`, with BIO labels such as `O`, `B-NAME` and `I-NAME`. Labels without a prefix, such as `NAME`, also work. Consecutive tokens with the same label then form one value |
| Tokenizer | A Hugging Face `tokenizer.json`. The analyzer does not read `tokenizer_config.json` |

In the shapes that ONNX tools show, the inputs are `[batch, sequence]` and the output is
`[batch, sequence, labels]`. `batch` is the number of token lists in one model run. The analyzer
splits a long text into parts of up to `window-size` tokens and runs the model on one part at a
time, so `batch` is always 1. `sequence` is the number of tokens in the list and must not be
fixed in the model. Inputs hold INT64 or INT32 values, and the output holds FLOAT values.

Two kinds of models are not supported:

- A model with a fixed input length, which accepts only one exact number of tokens.
  Use an ONNX file that was exported without a fixed length.
- A model whose labels have other prefixes than `B-` and `I-`, such as `E-NAME` and
  `S-NAME`. This labeling scheme is called BIOES.

The library does not convert models to ONNX. Use an ONNX file published for the model,
or export one with the tools its author recommends.

### Analyzer Settings

Set these values under `spring.ai.privacy.onnx`.

| Property | Default | Description |
| --- | --- | --- |
| `window-size` | `512` | Maximum number of tokens that the model reads at once. The count includes the marker tokens that the tokenizer puts at the start and end of every input, usually two. Keep it within the input length that the model's documentation states. A value above `max_position_embeddings` in `config.json` fails at startup. |
| `overlap-size` | A quarter of `window-size` | A text that is longer than `window-size` is read in several parts. This is the number of tokens that one part shares with the next. It must be smaller than `window-size` minus the marker tokens. |
| `intra-op-threads` | `2` | Number of CPU threads that one model run uses. |
| `timeout` | `30s` | Time allowed to analyze one text. Analysis time grows with the length of the text. The values of a structured JSON document that are analyzed in one batch share this time. A batch holds up to `processing.max-analysis-segments` values. |

A text that is longer than `window-size` is analyzed in overlapping parts.
Detections of different parts that overlap are combined by the rules for overlapping
ranges in [Detection and Resolution](#detection-and-resolution). Set `overlap-size` to more
tokens than the longest value you expect to detect, so that one part contains the whole value.

Each analyzer instance runs one model call at a time, and waiting counts toward `timeout`.
The analyzer checks the time before each model call. If `timeout` has passed and model calls
remain, the analysis fails with `ANALYZER_TIMEOUT` and is handled according to
`analysis.failure-policy`. A model call that is running is not interrupted, so an analysis
can return after `timeout`. If that call was the last one, its detections are used.

Each detection has a score from 0 to 1 that tells how confident the model is. The model
gives every token a probability for its label, and the score of a detection is the mean
over its tokens. To drop detections with low scores, set a minimum score. The example below
drops detections of the ONNX analyzer that score lower than 0.6. `ONNX` is the ID of the
analyzer that the starter creates.

```yaml
spring:
  ai:
    privacy:
      analysis:
        provider-minimum-scores:
          ONNX: 0.6
```

The model decides which languages are recognized. Choose a model trained for the
languages in your text. The language setting `analysis.language` has no effect on this
analyzer. To protect only some entity types, list them in `analysis.included-entity-types`.

### Use More Than One Model

The `spring.ai.privacy.onnx` properties configure one model. To use more than one, such as
one model for each language, register an analyzer bean for each model instead:

```java
@Bean(destroyMethod = "close")
OnnxPiiAnalyzer englishAnalyzer() {
    return analyzer("ONNX_EN", Path.of("models/pii-en"));
}

@Bean(destroyMethod = "close")
OnnxPiiAnalyzer koreanAnalyzer() {
    return analyzer("ONNX_KO", Path.of("models/pii-ko"));
}

private static OnnxPiiAnalyzer analyzer(String providerId, Path directory) {
    return new OnnxPiiAnalyzer(OnnxPiiAnalyzerConfig.builder()
        .providerId(providerId)
        .model(directory.resolve("model.onnx"))
        .tokenizer(directory.resolve("tokenizer.json"))
        .modelConfig(directory.resolve("config.json"))
        .labelMapping("NAME", "PERSON")
        .build());
}
```

Give each analyzer its own `providerId`. The builder has a method for each property, named
in camel case, such as `windowSize` for `window-size`. When the application registers an
`OnnxPiiAnalyzer` bean, the model in the properties is not loaded, even if `onnx.enabled`
is `true`. Register every model as a bean.

Map labels that mean the same thing to the same entity type in every analyzer. Otherwise a
value that two analyzers report under different entity types becomes the generic `PII` type.
A model can also report detections in text of a language it was not trained on, under any of
its labels. A minimum score for that model's provider ID removes the ones with low scores.

The analyzer holds memory outside the Java heap, which the garbage collector does not
free. `destroyMethod = "close"` releases it when the application stops. If you create an
analyzer outside Spring, close it yourself or use try-with-resources.

### Verified Models

The library is tested with the following models. The tests compare the analyzer with the
Hugging Face `transformers` library in Python. For a text that fits in one model input, they
compare the detections. For a longer text, they compare the prediction for each token, because
`transformers` combines the parts of a long text differently.

| Model | Language | Verified with |
| --- | --- | --- |
| [`gravitee-io/bert-small-pii-detection`](https://huggingface.co/gravitee-io/bert-small-pii-detection) | English | `model.onnx` in the model repository |
| [`atonlee/koelectra-ko-pii-ner`](https://huggingface.co/atonlee/koelectra-ko-pii-ner) | Korean | `onnx/model.onnx` in the model repository |
| [`OpenMed/OpenMed-PII-SuperClinical-Small-44M-v1`](https://huggingface.co/OpenMed/OpenMed-PII-SuperClinical-Small-44M-v1) | English | `model.onnx` in OpenMed's ONNX repository [`OpenMed-PII-SuperClinical-Small-44M-v1-onnx-android`](https://huggingface.co/OpenMed/OpenMed-PII-SuperClinical-Small-44M-v1-onnx-android) |

Verification covers how the library runs a model, not the model's detection quality.
Evaluate a model on representative application data and check its license before use.
Another model that meets the [model requirements](#model-requirements) can be used.
Compare its detections with the model's own reference implementation first.
See the
[test model guide](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/main/scripts/onnx/README.md)
for the pinned model revisions and the comparison method.

## Per-Tool Original Disclosure

Privacy-protected tools receive detected PII as opaque tokens by default.
These replacement strings do not directly reveal the original values. If a tool
needs original values, specify the entity types it may receive in
`ToolDisclosurePolicy`.

```java
ToolDisclosurePolicy toolDisclosurePolicy = ToolDisclosurePolicy.builder()
        .tool("sendEmail", "EMAIL_ADDRESS")
        .build();
GuardrailsPolicy.Privacy privacySettings = GuardrailsPolicy.Privacy.builder()
        .toolDisclosurePolicy(toolDisclosurePolicy)
        .build();
GuardrailsPolicy policy = GuardrailsPolicy.builder()
        .privacy(privacySettings)
        .build();
```

With the configuration above, only the `sendEmail` tool receives the
original value of `EMAIL_ADDRESS`. Entity types not listed for disclosure and
tools not registered under `ToolDisclosurePolicy` continue to receive protected
values.

Call `.tool(...)` once for each tool that needs original values, and list every
entity type that tool may receive, such as `.tool("sendEmail", "EMAIL_ADDRESS", "PERSON")`.

For the library to restore the email, the model must pass the complete token
issued in the active session. For example, describe the tool parameter as “Pass
the email value exactly as received, including any privacy token.” A model might receive
`PII-EMAIL_ADDRESS_1-AbCdEfGhIjKlMnOp`. Here, `EMAIL_ADDRESS_1` is the
entity type and index. The last 16 characters are random and scoped to the session.

The factory protects tools automatically, so register the original callbacks or
providers. MCP providers supply their current tool list for each request.

```java
ChatClient chatClient = guardrailsChatClientFactory.builder(chatModel, policy)
        .defaultTools(sendEmailToolCallback, knowledgeSearchToolCallback, mcpToolCallbackProvider)
        .build();
```

Tool names in `ToolDisclosurePolicy` are case-sensitive and must match the final
`ToolDefinition.name()`. If a dynamic provider adds a prefix, configure the
resulting final name. Wildcards are not supported, and every entity type that
requires original disclosure, including `PII`, must be listed explicitly. If a
tool requires no original values, do not register it in `ToolDisclosurePolicy`.

Original disclosure is checked against the final entity type after detection
results are merged. For example, if `PERSON` and `ORGANIZATION` detections are
merged into a single `PII` span, allowing both `PERSON` and `ORGANIZATION` for
the tool does not restore the original text. Explicitly allowing `PII` restores
the original text of the entire merged span.

Before a tool call, the library inspects the input and restores original values
only for entity types permitted for that tool. It inspects the tool result again
and protects PII before the result is passed to the model.

If a tool fails with a `ToolExecutionException`, PII in the exception message is also
replaced with opaque tokens. Spring AI creates this exception when a `@Tool` method
throws or an MCP server reports a tool error. `getCause()` still returns the original
exception, which may contain PII, so use `getMessage()` in a custom
`ToolExecutionExceptionProcessor`.

A tool that is authorized to receive originals may see real PII, so make sure
the tool implementation does not expose PII in exceptions or logs.

When the optional Spring Security integration is enabled, tool authorization
runs before this disclosure policy. Authorization decides whether the current
principal may discover or execute the tool. `ToolDisclosurePolicy` still decides
which original PII values that authorized tool may receive, based on their
entity types. See
[Spring Security Tool Authorization](security.md#guarantees).

This feature covers Spring AI's standard `ToolCallback` and
`ToolCallbackProvider` registration paths. Custom tool-execution paths are
outside the automatic privacy boundary and require separate protection. When
using a custom `ToolCallingManager` with the optional Security integration,
configure the boundary explicitly as described in
[Custom ToolCallingManager](security.md#custom-toolcallingmanager).

<a id="custom-tool-disclosure-policy"></a>

### Implement a Separate Disclosure Policy

Create `GuardrailsToolDisclosurePolicy.java` in your application to implement custom disclosure logic.
This policy allows original `EMAIL_ADDRESS` values only for `sendEmail`:

```java
public final class GuardrailsToolDisclosurePolicy implements ToolDisclosurePolicy {
    private static final AllowedEntityTypes EMAIL_ADDRESS_TYPES = AllowedEntityTypes.of(Set.of("EMAIL_ADDRESS"));

    @Override
    public AllowedEntityTypes getAllowedEntityTypes(ToolDefinition toolDefinition) {
        if (toolDefinition != null && "sendEmail".equals(toolDefinition.name())) {
            return EMAIL_ADDRESS_TYPES;
        }
        return AllowedEntityTypes.none();
    }
}
```

Register the implementation in an application `@Configuration` class:

```java
@Bean
ToolDisclosurePolicy toolDisclosurePolicy() {
    return new GuardrailsToolDisclosurePolicy();
}
```

Inject this bean into the client configuration and pass it to `.toolDisclosurePolicy(toolDisclosurePolicy)`.
You can inject application services into the policy's constructor when its logic grows.
Use `ToolDisclosurePolicy.builder()` when the entity types of each tool are fixed.

## Output Policy and Streaming

Final output protection is disabled by default. Enable it in the client policy:

```java
GuardrailsPolicy policy = GuardrailsPolicy.builder()
        .privacy(GuardrailsPolicy.Privacy.builder()
                .outputProtection().tokenize()
                .build())
        .build();
ChatClient chatClient = guardrailsChatClientFactory.builder(chatModel, policy)
        .build();
```

To customize the block message, use `block(message)`:

```java
GuardrailsPolicy.Privacy privacySettings = GuardrailsPolicy.Privacy.builder()
        .outputProtection().block("Response contains personal information.")
        .build();
```

Selecting an action replaces the output protection settings. `mutate()` preserves
existing settings. Use `outputProtection().disable()` to remove them. The policy
applies to PII returned from the model or tools to the application.

- `tokenize()` consistently replaces the same PII value with the same opaque token
  within one request.
- `redact()` replaces PII with a marker such as `[REDACTED_PERSON]` that cannot be
  restored to the original value.
- `block()` blocks output that contains PII and throws `PrivacyOutputBlockedException`
  with the default block message. Use `block(message)` to supply a custom message.

To reuse a `GuardrailsPolicy.OutputProtection` settings object, pass it directly
to the privacy builder's `outputProtection(settings)` method.

Output protection applies to normal model responses, tool-call arguments, and
`returnDirect` results.

### Simplifying Tokens in the Final Response Body

To display short markers such as `[PERSON_1]` in the final response, enable
`simplifyTokens(true)` before selecting the output action:

```java
GuardrailsPolicy policy = GuardrailsPolicy.builder()
        .privacy(privacy -> privacy
                .outputProtection().simplifyTokens(true).tokenize())
        .build();
```

This option is disabled by default. It replaces tokens issued by the current
request session with markers that retain only the entity type and index.
These markers cannot restore original values.

The option applies to the final response body, including `returnDirect` results
and buffered streaming output.

### `returnDirect` Tool Flow

`returnDirect` is a Spring AI setting that controls whether the model is invoked
again after tool execution. A tool with `returnDirect=true` can return its result
as the final response without sending that result back to the model. It does not
enable or disable privacy protection.

| `returnDirect` | Behavior | Use when |
| --- | --- | --- |
| `false` | Protect the tool result and send it back to the model. The model can use the result to compose an answer or call another tool. | The model must continue processing the tool result. |
| `true` | Protect the tool result and allow it to be returned directly as the final response. | The tool result itself should be used as the final response. |

A single `ChatClient` may register both kinds of tools. Spring AI skips the
additional model call only when every tool selected in one model response has
`returnDirect = true`. Otherwise, tool results are returned to the model.

Tool-result protection replaces detected PII with opaque tokens. When a
`returnDirect` result is returned without final output protection, those tokens
are passed through unchanged. With final output protection, the selected
`TOKENIZE`, `REDACT` or `BLOCK` action is applied to the final result.

### Final Model Output Protection

The output protection settings control whether the output policy is applied to the final
model-generated response. Disabling it does not disable privacy protection for
inputs, model-call boundaries, or tool results.

| Output protection | PII analysis of final model output | Delivery behavior |
| --- | --- | --- |
| Not configured | No | The final model output is not inspected separately. Streaming calls may deliver model-generated text incrementally. Other privacy boundaries remain active, and PII in `returnDirect` results is still replaced with opaque tokens. |
| Configured | Yes | The complete response is inspected, then `TOKENIZE`, `REDACT`, or `BLOCK` is applied before delivery. |

Content inspection has its own `inspection.finalOutputInspectionEnabled(...)` policy setting.
See [final output inspection](inspection.md#optional-final-output-inspection) for rules and guard models.

The Spring AI streaming API remains usable when output protection is enabled,
but the library must first buffer the complete response for privacy inspection.
Model-generated text therefore cannot be delivered in real time as it is
generated. If real-time streaming is required, leave final output protection disabled
and handle privacy protection for final model output in the application.

### Reasoning Text Protection

When output protection is enabled, the same protection policy applies to both
the response body and the reasoning text listed below.

**Protected fields**

- Text returned by `DeepSeekAssistantMessage.getReasoningContent()`.
- String values in the top-level `reasoningContent` and `thinking` fields of
  message (`AssistantMessage`) and generation (`Generation`) metadata.

Metadata fields with other names and nested values are not inspected
automatically.

## Input and Response Limits

Set `privacy.responseLimits(...)` in the client policy with `PrivacyResponseInspectionLimits`.
The defaults allow 1,024 stream frames, 1,000,000 text characters, 16,777,216 media
bytes and 60 seconds between frames. These limits apply to intermediate tool-call
responses even when final output protection is disabled. With output protection,
text and media limits also apply to the final response. The media limit measures
data size. It does not detect PII in image or audio content. Remote media given as a
`URL`, `URI` or URL string counts only its address text toward this limit.

`processing.*` sets limits on privacy analysis and transformation. These limits
apply even when final output protection is disabled. All values must be positive integers.

String lengths are measured in UTF-16 code units, as with Java `String.length()`.
JSON output length includes JSON syntax and escape sequences. Value-tree output
length is the combined length of string values and map keys in the result.

Texts extracted from JSON are analyzed in batches of up to
`processing.max-analysis-segments`.

Exceeding a processing limit stops the operation with `PAYLOAD_LIMIT_EXCEEDED`,
regardless of `ALLOW_PARTIAL` or fallback provider policies.

## Direct `core` Module Usage

This section applies only when calling `PrivacyService` methods in the `core`
module directly rather than using the normal Spring AI starter integration.
Applications that use the starters do not need to manage the sessions or value
structures described below.

When using `PrivacyService` directly, open a `PrivacySession` first.
`session.handle()` identifies the session to use for PII analysis, tokenization,
and restoration. This example replaces PII in the source text with opaque tokens
and then restores only email addresses (`EMAIL_ADDRESS`), whose disclosure the
application has allowed, within the same session.

```java
try (PrivacySession session = privacyService.openSession()) {
    PiiTokenizationResult result = privacyService.analyzeAndTokenize(
            session.handle(), sourceText);
    String protectedText = result.tokenizedText();

    String disclosedText = privacyService.detokenize(
            session.handle(), protectedText, Set.of("EMAIL_ADDRESS"));
}
```

Only the types passed as the third argument to `detokenize(...)` are restored.
Opaque tokens for other types remain protected. Choose these types according to the
application's disclosure policy. Once the try block ends and the session closes,
its opaque tokens can no longer be restored. Passing an unknown or closed session
`handle` raises an error.

`tokenizeValueTree()` and `detokenizeValueTree()` operate on JSON-compatible
`Map` and `List` structures. Supported values are `null`, booleans, strings,
and numeric values of type `Byte`, `Short`, `Integer`, `Long`, `BigInteger`,
`BigDecimal`, or finite `Float` and `Double` values. `Map` keys must be strings.

These methods do not modify the input objects. They return new transformed
`Map` and `List` containers. Unsupported values, non-string `Map` keys, or
reference cycles raise `TRANSFORMATION_CONFLICT`. Size-limit violations raise
`PAYLOAD_LIMIT_EXCEEDED`.

Plain Java objects and Jackson `JsonNode` values cannot be passed directly to
these two methods. Convert them to a supported `Map`/`List` structure first.

## Test Support

`spring-ai-privacy-guardrails-test` provides utilities for automated tests, such
as JUnit tests. Use it to check whether original PII reached the model, whether
a tool received permitted original values, and whether privacy sessions were
cleaned up after the request.

```gradle
dependencies {
    testImplementation "io.github.ultramancode:spring-ai-privacy-guardrails-test:0.6.0"
}
```

In tests, use the module's `PrivacyTestProbe` to record the values passed to the
model and tools. After executing a request, check those records with
`PrivacyTestAssertions.assertThatPrivacy(...)`.

The following JUnit test method assumes an analyzer configured to detect names
(`PERSON`) and email addresses (`EMAIL_ADDRESS`). Inject `PrivacyService` and
`GuardrailsChatClientFactory guardrailsChatClientFactory` into the test.
The example configures disclosure of `PERSON` to `customerLookup` and records
the values that reach the tool after privacy processing.

The example uses the following values and objects:

| Value or variable | What to prepare in the test |
| --- | --- |
| `testModel` | A `ChatModel` prepared to request `customerLookup` in its first response and return a final answer after tool execution. This can be a test implementation or a mock. |
| `customerLookup` | The original `ToolCallback` whose input you want to inspect. Create a test tool or use the application's tool callback you want to verify. |
| `"Alice"`, `"alice@example.com"` | Example name and email values used to check PII detection and delivery. Use matching values in the test input and assertions. |

For this test, use the `PERSON` opaque token from the model input in the tool-call
arguments produced by `testModel`. This lets the test verify that the opaque token is
restored to `"Alice"` before it reaches the tool.

To find that token in the model input, use `OpaquePiiTokenFormat.patternForEntityType("PERSON")`.
It returns a `Pattern` that matches the opaque tokens of one entity type in text.
`OpaquePiiTokenFormat.pattern()` returns a `Pattern` for the opaque tokens of every entity type.

```java
@Test
void protectsModelInputAndDisclosesAllowedToolInput() {
    GuardrailsPolicy policy = GuardrailsPolicy.builder()
            .privacy(GuardrailsPolicy.Privacy.builder()
                    .toolDisclosurePolicy(ToolDisclosurePolicy.builder()
                            .tool("customerLookup", "PERSON")
                            .build())
                    .build())
            .build();

    try (PrivacyTestProbe privacyProbe = PrivacyTestProbe.create(privacyService)) {
        ChatClient chatClient = guardrailsChatClientFactory.builder(privacyProbe.wrapModel(testModel), policy)
                .defaultTools(privacyProbe.wrapTool(customerLookup))
                .build();

        chatClient.prompt()
                .user("Find Alice (alice@example.com).")
                .call()
                .content();

        assertThatPrivacy(privacyProbe)
                .modelRequestsDoNotContainRawValues("Alice", "alice@example.com")
                .modelRequestsContainOpaqueToken("PERSON")
                .toolInputsContain("customerLookup", "Alice")
                .hasNoActivePrivacySessions();
    }
}
```

`wrapModel(...)` records the requests the model actually receives.
`wrapTool(...)` records the input the tool actually receives and the output it returns.
Privacy protection follows the policy passed to `GuardrailsChatClientFactory`.

A test `ChatModel` can verify privacy behavior without connecting to an external LLM.

The example shows representative assertions. The full test utilities and
assertions are available through each class's Javadoc and IDE completion.

`PrivacyTestProbe` may capture raw test values, so use it only in test
environments. The try-with-resources pattern above clears captured records when
the probe closes. Use `clear()` to reset only the recorded values while the
probe remains open.

## Privacy-Safe Runtime Observation

See [Runtime Observation](observability.md) for recorded traces and Observer usage.

Applications can register an optional Spring bean of type
`PrivacyEnforcementObserver` to observe privacy enforcement at starter-managed
boundaries:

```java
@Bean
PrivacyEnforcementObserver privacyEnforcementObserver() {
    return event -> privacyMetrics.record(event.boundary(), event.outcome());
}
```

`privacyMetrics.record(...)` represents the application's metrics code. Replace
it with the appropriate call to your monitoring system.

The library delivers an event to the registered observer when privacy
processing completes. `boundary()` identifies where the event occurred, and
`outcome()` describes the result at that boundary. A single request may therefore
produce multiple events. If a request does not pass through a boundary, no event
is delivered for that boundary. Output-policy blocking produces a `BLOCKED`
event. Events for other processing failures are not provided.

`PrivacyEnforcementEvent` intentionally contains only `boundary()` and
`outcome()`. It never includes raw PII, opaque tokens, entity types, payloads,
tool names, request identifiers, or correlation data.

| Boundary | When the event is delivered | Outcome and meaning |
| --- | --- | --- |
| `MODEL` | After protection of the request sent to the model completes | `PROTECTED` — model-request protection completed |
| `TOOL_INPUT` | After tool-input handling completes | `DISCLOSED` — at least one original PII value was restored under policy<br>`PROTECTED` — no original PII value was restored for delivery to the tool |
| `TOOL_RESULT` | After protection of the tool result completes | `PROTECTED` — tool-result protection completed |
| `APPLICATION_OUTPUT` | When output protection is applied to the final response | `PROTECTED` — output protection completed and the response can be returned<br>`BLOCKED` — the `BLOCK` policy detected PII and raises a block exception instead of returning the response |

`PROTECTED` means that protection at the boundary completed successfully. It
does not indicate whether PII was present or whether content changed. For
`TOOL_INPUT`, `PROTECTED` specifically means that no original PII value was
restored for delivery to the tool.

Streaming application output reports one event after protection of the complete
buffered response finishes. Observer callbacks may run concurrently across
requests. For streaming output, Reactor may invoke the callback on the thread
processing the response stream rather than the thread that first handled the
request. Observers must not assume those threads are the same.

Short operations such as logging and metrics updates can run directly. If
network or database I/O is needed, enqueue the work and return promptly.
Non-fatal observer failures are logged as warnings and cannot change privacy
enforcement.

The ChatClient Spring Boot starter connects a `PrivacyEnforcementObserver` bean
to the factory. Without Spring Boot, pass the observer through
`GuardrailsChatClientFactory.builder().privacyObserver(privacyObserver)`.
The factory connects it to model-request and tool protection, as well as final
output protection when enabled.

When assembling privacy protection directly, configure the observer on
`PrivacyChatClientConfigurer` and `PrivacyToolCallbackFactory`.

## Stored Data and Diagnostics

This library protects PII in memory and retrieved documents when they are sent
to the model, but it does not search for and rewrite data that was already
stored. PII stored in `ChatMemory`, vector stores, databases, logs, and traces
must be protected separately by the application.

Response metadata outside the fields listed in
[Reasoning Text Protection](#reasoning-text-protection), as well as non-text
media, is not protected automatically.

`PiiAnalyzerFailureObserver` receives sanitized failure information such as the
provider ID, failure code, processing phase, and attempt count instead of PII or
detailed exception content. Detailed diagnostics from analyzers or tools
authorized to receive originals may contain PII, so manage them in
application-controlled secure logs or monitoring systems.

### Privacy Error Handling

`PrivacyGuardrailException` represents an error that occurred during privacy
processing owned by this library. Use `code()` to identify the error type and
`phase()` to identify the privacy-processing phase where it occurred.

`PrivacyFailureCode` is used only for errors produced by this library.
Exceptions raised by the model provider or by the application's tool itself are
propagated with their original exception type.

The available error types and their detailed meaning are documented in the
`PrivacyFailureCode` Javadoc.

| `phase()` | Meaning |
| --- | --- |
| `ANALYSIS` | PII detection and analysis |
| `TOKENIZATION` | PII tokenization |
| `TOKEN_SIMPLIFICATION` | Simplify session-issued PII tokens to markers retaining only the entity type and index |
| `REDACTION` | Replace PII with redaction markers |
| `DETOKENIZATION` | Restore authorized original values |
| `SESSION` | Privacy-session processing |
| `OUTPUT_POLICY` | Apply the final output policy |
| `TOOL_INPUT` | Inspect tool input and disclose authorized originals |
| `TOOL_EXECUTION` | Validate the tool-execution boundary |
| `TOOL_OUTPUT` | Protect tool execution results |
