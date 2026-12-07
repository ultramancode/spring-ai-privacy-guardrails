---
description: >-
  Read normal and blocked execution traces and learn how to use privacy and inspection Observers.
---

# Runtime Observation

**English** | [한국어](ko/observability.md)

Observers let an application record where privacy protection ran and what content inspection decided.
Inspector observations show how long each inspector took.

## A Completed Customer Lookup

The two columns show consecutive portions of one customer lookup request.

[![One recorded request with two model calls, one customer lookup, privacy protection and a passing output inspection](images/runtime-trace.svg)](images/runtime-trace.svg)

In this example, the application displays model/tool call records alongside Observer results in Langfuse.

1. The first model call requests a customer lookup. Tool authorization and privacy enforcement are recorded around that lookup.
2. The tool result is protected before the next model request. That request also passes input inspection.
3. The second model call generates the answer. Final-response protection and output inspection complete before delivery.

The two conversation-model calls and the output-inspection call are distinct.
The dispatch and execution rows refer to the same customer lookup, not two business operations.

## A Response Blocked After Generation

This is a separate request.
Input inspection passed, but output inspection detected insulting language in the reply and blocked its delivery.

[![A separate request where the model generates a reply, output inspection blocks it and the response body is withheld](images/runtime-blocked-trace.svg)](images/runtime-blocked-trace.svg)

The `Error` badge in this trace indicates that output inspection blocked response delivery.

[Final-output inspection](inspection.md#optional-final-output-inspection) must be enabled for this check.

## What the Library Reports

| Source | Available information | Example use |
| --- | --- | --- |
| `PrivacyEnforcementObserver` | Protection boundary and outcome | Count model-input protection, tool-input disclosure or output blocking events |
| `InspectionObserver` | Inspection phase, streaming flag, decision and inspector outcomes or failure | Count input/output decisions and inspect finding categories, codes and optional scores |
| [Inspector observation](#inspector-observations) | Duration, inspector ID, inspection phase, decision and failure code of each inspector execution | Show each inspector as a trace span and compare inspector durations |

`PROTECTED` means the boundary processing completed. It does not establish that PII was detected or changed.
One request can emit multiple events, so an event count is not a request count.

## Connect the Observers

With the ChatClient Spring Boot starter, register a `PrivacyEnforcementObserver` bean and an `InspectionObserver` bean.
For explicit factory configuration, set `privacyObserver(...)` and `inspectionObserver(...)` on
`GuardrailsChatClientFactory.builder()`.

See the following guides for Observer registration examples:

- [Privacy runtime observation](privacy.md#privacy-safe-runtime-observation)
- [Inspection observability](inspection.md#observability)

### Relate Events to a Request

Observer events do not say which request they came from.
Instead, the library runs observers, tool authorization policies and tools under the Micrometer observation
of the code that calls the ChatClient, including streaming calls.
Reactor's automatic context propagation is not required.

In a Spring MVC application with Actuator, Spring opens an `http.server.requests` observation for each
HTTP request, so no extra code is needed.
Otherwise, to relate events to a request, open an observation for each request.
A blocking call uses the current observation, and a streaming call uses the observation in its Reactor context:

```java
// Blocking call
String answer = Observation.createNotStarted("support.request", observationRegistry)
        .observe(() -> chatClient.prompt(question).call().content());

// Streaming call
Observation request = Observation.start("support.request", observationRegistry);
Flux<String> stream = chatClient.prompt(question).stream().content()
        .doFinally(signal -> request.stop())
        .contextWrite(context -> context.put(ObservationThreadLocalAccessor.KEY, request));
```

Inside these callbacks, `observationRegistry.getCurrentObservation()` can be a child observation,
such as an advisor or a tool call.
Follow `getContextView().getParentObservation()` up to reach the request observation.
If you need application data such as a user ID, create the request observation with your own
`Observation.Context` that holds the data.

The ChatClient and its `ToolCallingManager` must use the same `ObservationRegistry`.
The starters use the application's `ObservationRegistry` bean for both.
For explicit factory configuration, pass the same registry to `observationRegistry(...)` on
`GuardrailsChatClientFactory.builder()` and `ToolCallingManager.builder()`.

With Spring AI 2.0.0, callbacks that run during a tool call of a blocking call are not linked to the request.
Spring AI 2.0.1 fixes this.

## Inspector Observations

Each inspector execution is reported as a Micrometer `Observation` named `spring.ai.inspector`.
With Micrometer tracing, each execution appears as a span named `inspect <inspector ID>`.
With Micrometer metrics, its duration is recorded as a timer.

| Key | Values |
| --- | --- |
| `spring.ai.inspector.id` | Configured inspector ID |
| `spring.ai.inspector.phase` | `MODEL_REQUEST` or `FINAL_OUTPUT` |
| `spring.ai.inspector.decision` | `ALLOW`, `BLOCK`, or `none` if inspection stopped with an exception before deciding |
| `spring.ai.inspector.failure.code` | The inspector's failure code, such as `TIMEOUT`, or `none` |

`decision` is the inspection decision after that inspector. `BLOCK` means inspection stopped at
that inspector because the content policy blocked its findings or its failure was handled with
`FAIL_CLOSED`. `ALLOW` means the request continued to the next inspector or was allowed.
An inspector allowed by `FAIL_OPEN` after a failure has `decision=ALLOW` and a failure code.
Observations with a failure code also record an error.
Inspector observations contain no prompt, response or findings.

Inspector observations are recorded under the ChatClient's advisor observations, including streaming calls.

- Input inspectors run under `ModelRequestBoundaryAdvisor` before each model call, including calls in the tool loop.
- Output inspectors run under `InspectionOutputAdvisor` after the response is complete.

Inspectors that do not run because inspection stopped earlier or a privacy requirement was not met
are not reported. `InspectionObserver` still receives the resulting report or failure.

### Connect the Registry

The ChatClient Spring Boot starter and the inspection starter use the application's `ObservationRegistry` bean.
Without one, inspector observations are not recorded.
For explicit factory configuration, set `observationRegistry(...)` on `GuardrailsChatClientFactory.builder()`.

To change the name or keys, register an `InspectorObservationConvention` bean or set
`inspectorObservationConvention(...)` on the builder.
