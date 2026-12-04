---
description: >-
  Verify privacy protection, tool authorization and content inspection with boundary tests,
  reproducible analyzer checks and performance benchmarks.
hide:
  - footer
---

# Evaluation and Benchmarks

**English** | [한국어](ko/evaluation.md)

This repository tests privacy protection, tool authorization and content inspection.
It also includes a regression test for the demo analyzer and JMH benchmarks for local processing time.

## Demo Analyzer Regression Test

The demo's local rule analyzer uses the same configuration as the runnable sample and
is tested against a synthetic dataset. The test checks that the expected entity
types and raw values are detected, those raw values are absent from the
protected output, and request sessions are cleaned up. Detected PII is replaced
with opaque tokens, replacement strings that do not directly reveal the
original values.

To run only the regression test with the default demo configuration:

```bash
./gradlew :spring-ai-privacy-guardrails-sample-demo:test --tests io.github.ultramancode.springai.privacy.sample.integration.DemoRulesEvaluationTest
```

This test is intended to detect changes in the demo rules. These results do not
represent general PII-detection accuracy or detection performance across
languages and domains. Validate analyzers intended for production separately
with data representative of the target environment.

## Tool Argument Token Fidelity

To compare how a model passes a protected customer ID to a lookup tool, set
`OPENAI_API_KEY` in the process environment and run the opt-in evaluation:

```bash
./gradlew -q :spring-ai-privacy-guardrails-sample-demo:evaluateToolTokenFidelity --args="MODEL 1"
```

Replace `MODEL` with an OpenAI Chat Completions model that supports tools.
If the model requires an explicit reasoning effort for tools, set
`TOKEN_FIDELITY_REASONING_EFFORT` to a supported value.
One round runs 16 synthetic lookups and sends up to 32 API requests. Each
question uses the same nonce across all token formats. The trials compare
brackets and separators, a raw synthetic ID, and an alternate tool description
for both the legacy and issued formats. Two-customer questions alternate the target each round.

Each CSV row reports how the model copied the argument, whether the tool found
the requested customer, and whether the final reply matched that customer's plan.
The `restoredExpectedId` column records whether the privacy core restored
the requested customer's ID from a registered token. It is empty for the raw
ID control. In a protected trial, returning the raw ID directly can succeed
at lookup while scoring `false` for restoration. For experimental formats,
an exact argument maps back to its registered token before restoration.
The runner prints the model version returned by the API and token usage to
standard error.

In a Korean and English evaluation on December 4, 2026, six OpenAI models
copied the issued format into the intended tool argument in 70 of 72 cases.
The legacy bracketed format succeeded in 38 of the same 72 cases. Three
entity types and one to three references per question were represented.

In separate support logs with up to 192 records and 56,121–72,249 input tokens,
the requested customer ID reached the lookup in 34 of 36 trials with the issued
format, 18 of 36 with the legacy format, and 35 of 36 with a synthetic raw ID.
At 96,355–108,201 input tokens on three models, the counts were 8 of 9, 2 of 9
and 9 of 9 respectively. These counts measure tool arguments and restoration.
A correct lookup can still be followed by an incorrect or differently worded
answer. Long-context trials ran the privacy core and the lookup directly.
When content inspection is enabled, its separate character limit also applies.

Claude Haiku 5.5, Sonnet 5.5 and Opus 5.5 also received bilingual tickets
containing customer, email and order references. In matched tool calls, the
issued 16-character nonce and a 24-character hexadecimal encoding of the
same bytes each passed the intended references in 151 of 151 trials. At
813,539–836,023 input tokens, each format succeeded in five of five trials.
When asked to return only the reference as plain text, each format matched
exactly in 14 of 21 trials. The remaining replies included extra prose.

A separate email lookup used a Spring AI privacy-wrapped callback. With an
email example in the parameter description, the issued format reached the
intended account in 16 of 18 trials. Haiku answered without calling the tool
in the other two. Adding “Pass the email value exactly as received, including
any privacy token” to the description gave 18 correct lookups and 18 correct
final plan names on the same questions. The callback protected the email
again before returning each successful result to the model.

## Boundary Tests

Boundary tests do not measure detection accuracy. They verify configured policy
enforcement at the model, tool, output, and request-lifecycle boundaries. Run
all repository checks with:

```bash
./gradlew --no-daemon clean check
```

The ONNX tests download their test model on the first run and reuse the cached files afterward.
See [ONNX test model preparation](inspection.md#reproduce-onnx-tests) for details.

By default, the test suite uses test models and local components. Tests that use
live remote models or analyzer services are opt-in.

Content inspection tests cover rules, ONNX models, HTTP backends and Spring AI integration.
See [inspection verification](inspection.md#verification) for their scope.

### Privacy Boundary Verification Matrix

The matrix records privacy boundaries verified by reproducible automated tests.

| Boundary | Verified behavior | Test |
| --- | --- | --- |
| Direct prompt → model | Raw detected PII is replaced with a request-scoped opaque token before the model call. | [ChatClient](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyChatClientIntegrationTest.java) |
| Spring AI chat memory → model copy | Stored memory can retain application-owned raw text while detected PII in the copy sent to the model is replaced with opaque tokens. | [Chat memory](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyChatMemoryIntegrationTest.java) |
| Spring AI VectorStore RAG → model | When retrieval returns a document containing detected PII, the raw value is replaced with an opaque token before the model call. | [VectorStore RAG](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyVectorStoreRagIntegrationTest.java) |
| Allowed tool input value disclosure | A scoped tool receives originals only for explicitly allowed entity types. | [Original disclosure](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyToolCallbackWrapperTest.java) |
| Denied tool input value disclosure | Raw values of disallowed inputs remain protected. | [Original disclosure](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyToolCallbackWrapperTest.java) |
| Tool result → model | Detected PII in tool results is replaced with opaque tokens before returning to the model. | [Sequential tool calls](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-test/src/test/java/io/github/ultramancode/springai/privacy/test/PrivacySequentialToolIntegrationTest.java) |
| MCP Streamable HTTP tool round trip | The local MCP round trip restores only allowed input values, keeps denied values protected, and re-protects results before they return to the model. | [MCP round trip](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/samples/spring-ai-demo/src/test/java/io/github/ultramancode/springai/privacy/sample/mcp/infrastructure/McpToolLoopIntegrationTest.java) |
| Spring Security tool discovery and execution authorization | Only authorized tools are exposed and executed. With privacy enabled, originals are restored after authorization. | [With privacy](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-security/src/test/java/io/github/ultramancode/springai/privacy/security/SpringSecurityToolBoundaryIntegrationTest.java), [Authorization alone](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-security/src/test/java/io/github/ultramancode/springai/privacy/security/ToolAuthorizationStandaloneIntegrationTest.java) |
| Tool Search and tool changes | Only permitted tools are searchable. Calls to unpermitted or unregistered tools and unsupported tool changes are rejected. | [Tool Search](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-security/src/test/java/io/github/ultramancode/springai/privacy/security/SpringSecurityToolSearchIntegrationTest.java), [Tool changes](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-security/src/test/java/io/github/ultramancode/springai/privacy/security/SpringSecurityToolMutationIntegrationTest.java) |
| Tool authorization across call types | Tool permissions are checked using the user's authentication obtained at the start of the request. Tools do not execute without authentication. See [Authentication Handling for Tool Authorization](#authentication-handling-for-tool-authorization) for detailed checks. | [Authentication propagation](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-security/src/test/java/io/github/ultramancode/springai/privacy/security/SpringSecurityContextPropagationIntegrationTest.java) |
| Request lifecycle on completion and error | Sessions are closed after normal completion and downstream failure. | [Request lifecycle](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyLifecycleAdvisorTest.java) |
| Logical streaming response protection | Output frames are buffered as one logical response so PII split across frames is protected before delivery to the subscriber. | [Streaming output](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyOutputAdvisorStreamTest.java) |
| Streaming cancellation after partial response buffering | Cancellation emits no raw PII, cancels upstream processing, closes the privacy session, and invalidates its mapping. | [Request lifecycle](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyLifecycleAdvisorTest.java) |

### Spring Security Test Configurations

Tool authorization and Tool Search are tested in both configurations:

- Tool authorization alone.
- Tool authorization combined with privacy protection.

For each model response, all requested tools are authorized before any run.
Permission is checked again immediately before each tool executes.

Tool Search checks search results against the tools registered at the start of the request.

### Authentication Handling for Tool Authorization

Tests verify that tool authorization uses the authentication provided by the
application under the following conditions:

- **Streaming:** Tool permissions are checked using the user registered in
  Reactor's security context. When the calling thread also has authentication,
  the Reactor identity takes precedence. The calling thread's authentication is
  used only when no Reactor security context is present.
- **Missing authentication:** A blocking request with registered tools and no
  authentication is rejected without executing tools. For streaming, an
  explicitly empty Reactor security context causes rejection even if the
  calling thread has authentication.
- **Asynchronous calls:** When a `ChatClient` invocation starts on another
  thread, configuring authentication propagation allows tools to execute with
  that user's permissions. Without propagation, a request lacking
  authentication is rejected without executing tools.
- **Request cleanup:** No tool-authorization state for the request remains
  after completion, rejection due to missing authentication, or streaming
  cancellation.

For authentication propagation setup and applicable conditions, see
[Blocking, Reactive, and Asynchronous Context](security.md#blocking-reactive-and-asynchronous-context).

## JMH Benchmarks

The repository's JMH benchmarks measure execution time for key local processing
paths, including local rule analysis, request-scoped PII tokenization, tool-boundary
processing, and detokenization. In the same environment, the results can be
used to compare scaling behavior and version-to-version performance changes.

Run the full benchmark suite with:

```bash
./gradlew :spring-ai-privacy-guardrails-benchmarks:jmh
```

Results are written to
`spring-ai-privacy-guardrails-benchmarks/build/reports/jmh/results.json`. Use the
same JVM and execution environment when comparing results.
