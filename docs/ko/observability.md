---
description: >-
  정상·차단 실행 기록과 개인정보 보호·콘텐츠 검사 Observer 사용법을 확인합니다.
---

# 런타임 관측

[English](../observability.md) | **한국어**

<!-- i18n-source: docs/observability.md -->
<!-- i18n-source-sha256: 7934687dfd374a7b7fd3cb5d1364b7f882eaa838a2545c26488e174158a8affb -->

앱은 Observer로 개인정보 보호가 실행된 경계와 콘텐츠 검사 판정을 기록할 수 있습니다.
검사기 관측으로는 검사기마다 걸린 시간을 확인할 수 있습니다.

## 정상 완료된 고객 조회

두 열은 하나의 고객 조회 요청에서 이어지는 실행 구간을 보여줍니다.

[![모델 호출 두 번, 고객 조회 한 번, 개인정보 보호와 출력 검사 통과를 보여주는 실제 기록](../images/runtime-trace-ko.svg)](../images/runtime-trace-ko.svg)

앱에서 모델·도구 호출 기록과 Observer 결과를 함께 Langfuse에 표시한 예시입니다.

1. 첫 모델 호출이 고객 조회를 요청합니다. 조회 과정에 도구 권한과 개인정보 보호 결과가 기록됩니다.
2. 도구 결과는 다음 모델 요청 전에 보호됩니다. 해당 요청의 입력 검사도 통과합니다.
3. 두 번째 모델 호출이 답변을 생성합니다. 최종 응답 보호와 출력 검사를 마친 뒤 답변을 전달합니다.

상담 모델 호출 두 번과 출력 검사 호출은 별개입니다.
고객 조회의 호출·실행 행은 같은 조회를 나타내며, 업무 도구가 두 번 실행됐다는 뜻은 아닙니다.

## 생성 후 전달이 차단된 응답

아래는 별도 요청의 실행 기록입니다.
입력 검사는 통과했지만, 출력 검사에서 답변의 모욕적인 표현을 감지해 응답 전달을 차단했습니다.

[![모델이 답변을 생성했지만 출력 검사에서 차단되어 본문을 전달하지 않은 별도 기록](../images/runtime-blocked-trace-ko.svg)](../images/runtime-blocked-trace-ko.svg)

이 기록의 `Error`는 출력 검사로 응답 전달이 차단됐음을 나타냅니다.

이 검사를 적용하려면 [최종 출력 검사](inspection.md#선택적-최종-출력-검사)를 활성화해야 합니다.

## 라이브러리가 전달하는 정보

| 출처 | 제공하는 정보 | 활용 예시 |
| --- | --- | --- |
| `PrivacyEnforcementObserver` | 개인정보 보호 경계와 처리 결과 | 모델 입력 보호, 도구 입력 원문 공개, 출력 차단 이벤트 집계 |
| `InspectionObserver` | 검사 단계, 스트리밍 여부, 판정과 검사기별 결과 또는 실패 | 입력·출력 판정 집계, 탐지 범주·코드·선택적 점수 확인 |
| [검사기 관측](#검사기-관측) | 검사기 실행별 소요 시간, 검사기 ID, 검사 단계, 판정, 실패 코드 | 검사기를 추적 구간으로 표시, 검사기별 소요 시간 비교 |

`PROTECTED`는 해당 경계의 처리가 완료됐다는 뜻이며 개인정보 탐지나 내용 변경 여부를 나타내지 않습니다.
한 요청에서 여러 이벤트가 발생할 수 있으므로 이벤트 수와 요청 수는 다릅니다.

## Observer 연결

ChatClient Spring Boot 스타터에서는 `PrivacyEnforcementObserver` 빈과 `InspectionObserver` 빈을 등록합니다.
Factory를 직접 구성할 때는 `GuardrailsChatClientFactory.builder()`에
`privacyObserver(...)`와 `inspectionObserver(...)`를 지정합니다.

Observer 등록 예제는 다음 문서를 참고하세요.

- [개인정보 보호 런타임 관측](privacy.md#개인정보-보호-런타임-관측)
- [검사 결과 기록](inspection.md#검사-결과-기록)

### 이벤트를 요청과 연결

Observer가 받는 이벤트에는 어느 요청에서 나왔는지가 없습니다.
대신 라이브러리는 Observer, 도구 권한 정책, 도구를 ChatClient를 호출한 쪽의 Micrometer observation 아래에서 실행합니다.
스트리밍 호출도 마찬가지이고, Reactor의 자동 문맥 전파는 필요 없습니다.

Actuator를 쓰는 Spring MVC 앱은 Spring이 HTTP 요청마다 `http.server.requests` observation을 열기 때문에 추가 코드가 필요 없습니다.
그 밖의 앱에서 이벤트를 요청과 연결하려면 요청마다 observation을 엽니다.
일반 호출은 현재 observation을, 스트리밍 호출은 Reactor context에 담긴 observation을 따릅니다.

```java
// 일반 호출
String answer = Observation.createNotStarted("support.request", observationRegistry)
        .observe(() -> chatClient.prompt(question).call().content());

// 스트리밍 호출
Observation request = Observation.start("support.request", observationRegistry);
Flux<String> stream = chatClient.prompt(question).stream().content()
        .doFinally(signal -> request.stop())
        .contextWrite(context -> context.put(ObservationThreadLocalAccessor.KEY, request));
```

이 콜백 안에서 `observationRegistry.getCurrentObservation()`은 advisor나 도구 호출처럼 요청 아래 단계의 observation일 수 있습니다.
`getContextView().getParentObservation()`을 따라 올라가면 요청 observation에 닿습니다.
사용자 ID 같은 앱 데이터가 필요하면, 요청 observation을 만들 때 그 데이터를 담은 `Observation.Context`를 직접 만들어 넘깁니다.

ChatClient와 그 `ToolCallingManager`는 같은 `ObservationRegistry`를 써야 합니다.
스타터는 둘 다 앱의 `ObservationRegistry` 빈을 사용합니다.
팩토리를 직접 구성하면 `GuardrailsChatClientFactory.builder()`와 `ToolCallingManager.builder()`의
`observationRegistry(...)`에 같은 registry를 넘깁니다.

Spring AI 2.0.0에서는 일반 호출의 도구 호출 중에 실행되는 콜백이 요청과 연결되지 않습니다.
Spring AI 2.0.1에서 고쳐졌습니다.

## 검사기 관측

검사기를 실행할 때마다 `spring.ai.inspector`라는 이름의 Micrometer `Observation`으로 알립니다.
Micrometer 추적을 사용하면 각 실행이 `inspect <검사기 ID>` 이름의 구간으로 표시됩니다.
Micrometer 지표를 사용하면 실행 시간이 타이머로 기록됩니다.

| 키 | 값 |
| --- | --- |
| `spring.ai.inspector.id` | 설정한 검사기 ID |
| `spring.ai.inspector.phase` | `MODEL_REQUEST` 또는 `FINAL_OUTPUT` |
| `spring.ai.inspector.decision` | `ALLOW`, `BLOCK`, 판정 전에 예외로 검사가 멈추면 `none` |
| `spring.ai.inspector.failure.code` | `TIMEOUT` 같은 검사기 실패 코드, 실패하지 않았으면 `none` |

`decision`은 해당 검사기 다음의 검사 판정입니다. `BLOCK`은 콘텐츠 정책이 탐지 결과를
차단했거나 실패를 `FAIL_CLOSED`로 처리해 그 검사기에서 검사가 멈췄다는 뜻입니다.
`ALLOW`는 다음 검사기로 넘어갔거나 요청이 허용됐다는 뜻입니다.
실패한 뒤 `FAIL_OPEN`으로 허용된 검사기는 `decision=ALLOW`와 실패 코드를 함께 가집니다.
실패 코드가 있는 관측에는 오류도 기록됩니다.
검사기 관측에는 프롬프트, 응답, 탐지 결과가 담기지 않습니다.

검사기 관측은 스트리밍 호출을 포함해 ChatClient의 advisor 관측 아래에 기록됩니다.

- 입력 검사기는 도구 반복을 포함한 각 모델 호출 전에 `ModelRequestBoundaryAdvisor` 아래에서 실행됩니다.
- 출력 검사기는 응답이 완성된 뒤 `InspectionOutputAdvisor` 아래에서 실행됩니다.

검사가 앞에서 멈췄거나 개인정보 처리 요건을 충족하지 못해 실행되지 않은 검사기는
기록되지 않습니다. 이때도 `InspectionObserver`는 검사 보고서나 실패를 받습니다.

### 관측 연결

ChatClient Spring Boot 스타터와 검사 스타터는 앱의 `ObservationRegistry` 빈을 사용합니다.
빈이 없으면 검사기 관측을 기록하지 않습니다.
Factory를 직접 구성할 때는 `GuardrailsChatClientFactory.builder()`에 `observationRegistry(...)`를 지정합니다.

이름이나 키를 바꾸려면 `InspectorObservationConvention` 빈을 등록하거나
builder에 `inspectorObservationConvention(...)`을 지정합니다.
