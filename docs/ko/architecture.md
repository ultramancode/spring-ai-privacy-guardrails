---
description: >-
  Spring AI Privacy Guardrails의 모듈, 요청별 세션, 모델·도구 보호 경계, 실행 흐름과 자원 정리 과정을 설명합니다.
---

# 아키텍처

[English](../architecture.md) | **한국어**

<!-- i18n-source: docs/architecture.md -->
<!-- i18n-source-sha256: 50ea55e0df1f75f995b108bdae0e2bcbd6f1f9213b6b051939535a0167d84043 -->

## 책임 범위

라이브러리는 개인정보 보호, 도구 권한 검사와 콘텐츠 검사를 제공합니다.
다음 흐름은 개인정보 보호 경계를 보여줍니다.

Spring AI Privacy Guardrails는 개인정보 토큰화로 분석기가 탐지한 원문을
요청별 불투명 토큰(opaque token)으로 바꿔 모델에 전달합니다. 불투명 토큰은
원문 값을 직접 드러내지 않는 대체 문자열입니다.
도구를 실행하기 직전에 정책이 허용한 원문 값만 복원하고, 실행 결과를 다시 보호합니다.
출력 보호를 활성화하면 최종 응답에도 설정한 정책을 적용합니다.

```mermaid
flowchart TD
    A["입력 · 메모리 · RAG"] --> B["개인정보 탐지 후<br/>탐지된 값 토큰화"]
    B --> C["모델"]
    C -. "도구 호출" .-> D["도구<br/>(허용된 유형만 원문으로 전달)"]
    D -. "결과의 개인정보<br/>토큰화" .-> C
    C --> E["최종 응답의 개인정보 정책 적용<br/>(출력 보호 사용 시)"]
    E --> F["애플리케이션"]
```

탐지 위치는 항상 호출자가 제공한 입력 원문을 기준으로 계산합니다. 분석기는 탐지 범위와
유형, 신뢰도 등의 근거를 반환하며, `core` 모듈은 이를 검증하고 정규화한 뒤
애플리케이션 정책에 따라 해석합니다. 불투명 토큰과 원본 값의 매핑은 요청별
`PrivacySession`을 통해 관리됩니다.

라이브러리는 지원하는 모델·도구·출력 경계를 통과하는 데이터를 보호합니다.
필요한 경우 Spring Security를 연동해 모델에 공개할 도구와 실행 가능한 도구도 제한할 수 있습니다.

## 클라이언트 구성

`GuardrailsPolicy`에서 개인정보 보호, 도구 권한 검사와 콘텐츠 검사를 각각 선택합니다.
`GuardrailsChatClientFactory`는 선택한 기능과 공통 서비스를 조합해 `ChatClient.Builder`를
반환합니다. 애플리케이션은 이 빌더의 `build()`를 호출해 클라이언트를 생성합니다.

```mermaid
flowchart LR
    PRIVACY["Privacy<br/>개인정보 토큰화와 원문 공개"] --> FACTORY["GuardrailsChatClientFactory"]
    SECURITY["Security<br/>도구 권한 검사"] --> FACTORY
    INSPECTION["Inspection<br/>입력·출력 콘텐츠 검사"] --> FACTORY
    FACTORY --> CLIENT["ChatClient"]
```

화살표는 클라이언트 구성을 나타냅니다. 실제 모델 요청에서는 선택한 단계를
개인정보 보호 → 도구 인가 → 콘텐츠 검사 순서로 실행합니다. 출력 보호와 출력 검사는
별도로 설정합니다. 사용 방법은 [설정](configuration.md)을 참고하세요.

## 모듈 구조

모듈은 각 기능의 구현, 클라이언트 조합과 Spring Boot 자동 설정의 역할을 나눕니다.
그림과 표에서는 공통 접두사 `spring-ai-privacy-guardrails-`를 생략합니다.
실선 화살표는 해당 모듈에서 직접 의존하는 모듈을, 점선은 설정기를 통한 선택적 연동을 나타냅니다.
같은 내부 모듈 의존성을 가진 모듈은 한 상자에 묶었습니다.

그림은 주요 라이브러리 모듈을 보여줍니다. Spring Boot 스타터 구성은 아래에서 설명합니다.

```mermaid
flowchart LR
    CLIENT["chat-client"]

    subgraph PRIVACY["개인정보 보호"]
        SAI["spring-ai"] --> CORE["core"]
        ANALYZERS["presidio<br/>opennlp<br/>onnx"] --> CORE
    end

    subgraph SECURITY["도구 권한 검사"]
        SEC["spring-security"]
    end

    subgraph INSPECTION["콘텐츠 검사"]
        BACKENDS["inspection-rules<br/>inspection-onnx<br/>inspection-openai-compatible"] --> ICORE["inspection-core"]
        ISA["inspection-spring-ai"] --> ICORE
    end

    CLIENT --> ISA
    CLIENT --> SAI
    CLIENT -. "선택적 연동" .-> SEC
    SAI --> BOUNDARY["spring-ai-boundary"]
    SEC --> BOUNDARY
    ISA --> BOUNDARY
```

`chat-client`는 도구 권한 설정기를 통해 `spring-security`를 연동합니다.
Spring Boot에서는 Security 스타터와 도구 권한 정책을 구성하면 이 설정기를 자동으로 연결합니다.

| 모듈 | 역할과 주요 내부 의존성 |
| --- | --- |
| `core` | 탐지 결과 해석, 토큰화, 요청별 세션과 로컬 규칙을 제공하는 개인정보 보호 엔진입니다. Spring에 의존하지 않습니다. |
| `spring-ai` | 모델·도구·출력 경계에 개인정보 보호를 적용합니다. `core`와 `spring-ai-boundary`를 사용합니다. |
| `spring-security` | 도구 공개와 실행 권한을 검사합니다. `spring-ai-boundary`와 Spring Security Core를 사용합니다. |
| `inspection-core` | `InspectionService`, 검사기 인터페이스와 콘텐츠 정책을 제공합니다. Spring에 의존하지 않습니다. |
| `inspection-spring-ai` | 모델 입력과 최종 출력의 콘텐츠 검사를 적용합니다. `inspection-core`와 `spring-ai-boundary`를 사용합니다. |
| `spring-ai-boundary` | 개인정보 보호, 도구 권한과 콘텐츠 검사가 공유하는 모델 요청 단계를 조합합니다. |
| `chat-client` | `GuardrailsChatClientFactory`로 선택한 개인정보 보호, 도구 권한과 콘텐츠 검사를 조합합니다. `spring-ai`와 `inspection-spring-ai`에 의존하며, 도구 권한 검사는 `spring-security` 모듈과 연동합니다. |
| `presidio`, `opennlp`, `onnx` | `core` 기반으로 Presidio HTTP 서비스와 애플리케이션 JVM 내부의 OpenNLP·ONNX 모델을 연동합니다. |
| `inspection-rules`, `inspection-onnx`, `inspection-openai-compatible` | `inspection-core` 기반의 콘텐츠 검사 백엔드를 제공합니다. |

클라이언트 Spring Boot 스타터는 개인정보 보호와 콘텐츠 검사 스타터를 포함해
공통 서비스를 구성합니다. 분석기와 콘텐츠 검사 백엔드 의존성은 별도로 선택합니다.
Spring Security 스타터는 선택 사항이며 개인정보 보호 스타터 없이도 사용할 수 있습니다.

`core`와 `inspection-core`는 각각 개인정보 보호와 콘텐츠 검사를 위한 독립된 엔진입니다.
`spring-security`와 `spring-ai-boundary`는 이 두 엔진에 의존하지 않습니다.

개인정보 보호, 권한 검사와 콘텐츠 검사 연동은 `spring-ai-boundary`를 공유해
매 모델 호출 전에 실행할 단계를 조합합니다. 등록하지 않은 단계는 건너뜁니다.

테스트 지원 모듈은 애플리케이션에서 개인정보 보호 동작을 검증하기 위한 테스트 전용
API를 제공합니다. 벤치마크와 샘플은 각각 성능 측정과 실행 가능한 사용 예제를 위한
저장소 내부 모듈이며 배포 산출물에는 포함되지 않습니다.

## 라이브러리 API와 확장 지점

애플리케이션에서 직접 사용하는 API와 사용자 정의 구현을 위한 확장 지점을 제공합니다.
라이브러리 내부 구현은 공개 API가 아니며 호환성 계약에 포함되지 않습니다.

| 역할 | 대표 공개 API |
| --- | --- |
| 클라이언트 구성 | `GuardrailsChatClientFactory`, `GuardrailsPolicy` |
| 개인정보 보호 API | `PrivacyService`, `PrivacySession` |
| 콘텐츠 검사 | `InspectionService`, `ContentInspector`, `InspectionChatClientConfigurer` |
| 분석기 확장 | `PiiAnalyzer`, `PiiRule` |
| 도구 정책 | `ToolDisclosurePolicy`, `PrivacyToolCallbackFactory` |
| Spring AI 연동 | `PrivacyChatClientConfigurer` |
| 모델 요청 구성 | `ModelRequestBoundaryConfigurer` |
| Spring Security 연동 | `ToolAuthorizationContext`, `SpringSecurityToolBoundary`, `ToolAuthorizationChatClientFactory` |
| 테스트 지원 | `PrivacyTestProbe`, `PrivacyTestAssertions`, `PrivacyTestProbeAssert` |

이 표는 각 역할의 대표 API만 보여주며 전체 공개 API 목록은 Javadoc에서 확인할 수 있습니다.

## 탐지와 해석

각 `PiiAnalyzer`는 고유한 분석기 ID(provider ID)를 가지며 입력 원문에서 탐지한 범위를
`PiiSpan`으로 반환합니다. `core` 모듈은 이 결과에 엔티티 별칭, 신뢰도 하한, 탐지 허용
목록과 중첩 범위 해석 규칙을 적용한 뒤 실제 보호에 사용할 범위를 결정합니다.

`core` 모듈은 분석기가 반환한 엔티티 레이블을 대문자, 숫자, 밑줄만 쓰는 이름으로 변환합니다.
예를 들어 `first-name`은 `FIRST_NAME`이 됩니다. 그다음 범위를 검증하고 별칭을 적용합니다.
별칭이 없는 레이블은 변환된 이름을 그대로 유지합니다. 레이블을 변환할 수 없거나 겹치는 탐지
결과의 유형 충돌을 해결할 수 없으면 범용 개인정보 유형인 `PII`로 처리합니다.

분석기를 거치지 않고 애플리케이션이 `PiiSpan`을 직접 제공하는 경우에도 범위 검증,
엔티티 정규화와 중첩 처리 같은 `core`의 공통 규칙은 동일하게 적용됩니다. 탐지 결과는
입력 원문의 개인정보를 별도로 복사하기보다 입력 원문에서의 위치와 탐지 출처를
유지합니다.

기본으로 제공하는 로컬 규칙, Presidio, OpenNLP와 ONNX 분석기는 여러 요청에서 공유해 사용할 수
있도록 구현되어 있습니다. Presidio의 외부 서비스 호출 제한 시간과 재시도는 라이브러리
설정으로 관리합니다.

애플리케이션이 `PiiAnalyzer`나 `PiiRule`을 직접 구현하는 경우에는 여러
요청에서 동시에 호출될 수 있으므로 동시 호출에 안전해야 합니다. 외부 서비스 호출처럼
대기 시간이 발생하는 작업을 추가한다면 적절한 제한 시간도 직접 두어야 합니다.

분석기 선택·실패 정책·신뢰도 하한의 설정과 중첩 범위 처리 방식은
[탐지와 해석](privacy.md#탐지와-해석)에서 확인할 수 있습니다.

## 요청과 세션

불투명 토큰과 원본 값의 매핑은 요청별 `PrivacySession`을 통해 관리됩니다. `core`를 직접
사용할 때와 Spring AI 연동을 사용할 때 모두 같은 세션 모델을 사용합니다.

각 요청에는 별도의 세션이 만들어지고, 생성된 불투명 토큰은 해당 요청 안에서만 유효합니다.
Spring AI 실행 컨텍스트에는 세션 식별자(`handle`)만 전달하며, 실제 불투명 토큰과 원본 값의
매핑은 라이브러리가 관리하는 내부 상태에 유지됩니다. 이 매핑은 모델 요청이나 도구
입력에 포함되지 않습니다.

세션 안에서는 동일한 입력의 개인정보 분석 결과를 재사용할 수 있습니다.
공개 정책과 권한 검사는 도구를 호출할 때마다 다시 적용합니다.

세션은 특정 실행 스레드에 종속되지 않으므로 도구 실행 스레드가 바뀌어도 같은 요청의
세션을 이어서 사용할 수 있습니다. 세션을 찾을 수 없거나 이미 종료된 경우에는
개인정보 처리를 계속하지 않고 오류로 처리합니다.

Spring AI 연동에서는 요청이 정상적으로 끝나거나 오류 또는 스트림 취소가 발생하면
라이브러리가 세션 매핑을 자동으로 정리합니다. `core` 모듈의 `PrivacyService`를 직접
사용하는 경우에는 애플리케이션이 세션의 수명주기를 관리합니다.

## Spring AI 실행 흐름

다음 흐름은 개인정보 보호를 사용하는 클라이언트를 보여줍니다. 도구 권한과 콘텐츠
검사는 선택한 경우 실행합니다. 도구 결과를 받은 뒤의 호출을 포함해 매 모델 호출은
설정된 요청 단계를 거칩니다.

```mermaid
sequenceDiagram
    participant A as 애플리케이션
    participant P as Privacy Guardrails
    participant M as 모델
    participant T as 도구

    A->>P: 입력 · 메모리 · RAG
    P->>P: 개인정보 탐지 후 토큰화

    P->>P: 허용된 도구만 목록에 유지<br/>(도구 권한 검사 적용 시)

    P->>P: 모델 입력 콘텐츠 검사<br/>(콘텐츠 검사 적용 시)

    P->>M: 보호된 모델 요청

    opt 도구 호출
        M->>P: 도구 호출

        P->>P: 도구 실행 권한 검사<br/>(도구 권한 검사 적용 시)

        P->>P: 허용된 원문만 복원
        P->>T: 도구 실행
        T-->>P: 도구 결과
        P->>P: 도구 결과의 개인정보 토큰화
        P->>P: 선택한 모델 요청 단계 다시 적용
        P-->>M: 보호된 도구 결과
    end

    M-->>P: 최종 응답

    opt 최종 응답 정책 사용
        P->>P: 선택한 개인정보 보호와<br/>콘텐츠 검사 적용
    end

    P-->>A: 애플리케이션 출력
    P->>P: 세션 정리
```

도구 권한 검사는 요청을 시작한 사용자의 인증 정보를 사용합니다. 도구 목록의 권한은
모델을 호출할 때마다 검사합니다. 도구 실행 전에는 요청된 도구 전체의 권한을 먼저
확인하고, 각 도구를 실행하기 직전에 다시 검사합니다. 실행 권한이 거부되면 해당
도구를 실행하지 않고 원문도 복원하지 않습니다. 인증 정보 전달과 정책 설정은
[도구 권한](security.md)을 참고하세요.

`PrivacyChatClientConfigurer`는 애플리케이션이 선택한 `ChatClient.Builder`에만
개인정보 보호 구성을 적용하며, 다른 `ChatClient`에는 영향을 주지 않습니다.
보호된 클라이언트에서 파생한 빌더는 기존 보호 구성을 유지하므로
`PrivacyChatClientConfigurer`를 다시 적용하지 않아야 합니다.

보호 경계에서 필요한 세션을 확인할 수 없거나 개인정보 보호 구성이 중복된 경우에는
보호가 불완전한 상태로 실행을 계속하지 않고 오류로 처리합니다.

다른 Spring AI Advisor와 함께 사용할 수도 있습니다. 다만 개인정보 보호 경계
밖에서 모델 입력, 도구 또는 응답을 변경하는 Advisor의 변경 내용은 자동 보호 범위에
포함되지 않습니다. Advisor 등록 방법은
[Advisor 구성](configuration.md#advisor-구성)을 참고하세요.

## 모델과 출력

지원하는 모델 입력에 포함된 텍스트는 모델 제공자를 호출하기 전에 보호합니다.
초기 사용자 입력뿐 아니라 지원되는 메시지와 도구 관련 텍스트도 모델에 전달되기 전에
검사합니다.

라이브러리가 지원하는 `Message` 구현은 필요한 필드를 유지하면서 개인정보를
보호합니다. 지원하지 않는 `Message` 구현은 보호되지 않은 데이터가 모델에 전달되지
않도록 오류로 처리합니다.

출력 보호를 활성화하면 완성된 응답마다 애플리케이션에 반환하기 전에 설정한 출력 정책을
적용합니다. 전체 응답을 검사해야 하는 경우에는 여러 스트리밍 조각에 나뉜 개인정보도
하나의 응답으로 검사할 수 있도록 완료 시점까지 버퍼링합니다.

라이브러리가 명시적으로 지원하는 추론 텍스트 외의 응답 메타데이터와 이미지·오디오
같은 비텍스트 콘텐츠는 자동으로 보호하지 않습니다.

출력 정책과 스트리밍 동작은
[출력 정책과 스트리밍](privacy.md#출력-정책과-스트리밍)을 참고하세요.

## 도구 실행

개인정보 보호를 선택한 `GuardrailsChatClientFactory`는 등록한 `ToolCallback`과
`ToolCallbackProvider`를 자동으로 보호합니다. 직접 조립할 때는
`PrivacyToolCallbackFactory`로 감싸서 등록합니다. 보호된 도구는 현재 요청 세션을
사용해 허용된 원문 값만 복원하고, 실행 결과를 다시 보호합니다.

도구에 대한 원문 값 공개는 기본적으로 허용되지 않습니다. 도구 등록과 원문 값 공개
권한은 별개이며, 공개할 엔티티 유형을 명시한 도구에만 실행 직전에 해당 원문 값을
복원합니다.

사용자 정의 `ToolCallingManager`나 `ToolCallbackResolver`를 사용하는 별도 실행 경로는
자동 보호 범위에 포함되지 않습니다.

원문을 받은 도구가 남긴 로그나 던진 예외에는 그 원문이 들어 있을 수 있으니 주의하세요.
Spring AI가 도구 결과로 쓸 수 있는 `ToolExecutionException`의 메시지는 라이브러리가
보호합니다.

자세한 원문 공개 규칙과 `returnDirect` 흐름은
[도구별 원문 공개](privacy.md#도구별-원문-공개)를 참고하세요.

## 도구 권한 검사 경계

Spring Security 연동은 현재 사용자가 사용할 수 있는 도구만 모델에 제공하고, 각 도구를
실행하기 직전에 권한을 다시 확인합니다. 권한 검사에는 요청 시작 시 확인한 사용자의
인증 정보(`Authentication`)를 사용합니다. 도구 권한 검사만 사용하거나 개인정보 보호와
함께 사용할 수 있습니다.

```mermaid
flowchart TD
    A["요청 사용자의 인증 정보"] --> D["도구 권한 검사"]
    B["애플리케이션의 권한 정책"] --> D
    D --> E["모델 호출 전:<br/>허용된 도구만 제공"]
    D --> F["도구 실행 직전:<br/>권한 재확인"]
    F --> G["허용된 도구 실행"]
```

도구 권한 검사와 개인정보 보호를 함께 사용하면, 도구의 실행 권한을 확인한 뒤
해당 도구에 허용된 개인정보만 원문으로 복원합니다.

Spring Boot 스타터는 도구 권한 검사가 적용된 클라이언트를 만들 수 있도록 Factory를
제공합니다. Factory는 자신이 생성한 `ChatClient`에 도구 권한 검사를 적용합니다.
같은 모델을 사용하는 다른 클라이언트의 설정에는 영향을 주지 않습니다.

권한 정책, 사용자 정의 도구 실행과 비동기 호출의 인증 정보 설정은
[Spring Security 도구 권한](security.md)을 참고하세요.

## 선택적 콘텐츠 검사

[콘텐츠 검사](inspection.md)는 규칙, 로컬 ONNX 텍스트 분류 모델이나 HTTP 검사 모델로
매 모델 호출 전에 요청 텍스트를 평가합니다. 도구 루프의 후속 호출에도 적용합니다.
개인정보 보호와 도구 권한 검사를 함께 사용하면 개인정보 처리 → 도구 정의 권한 검사 →
콘텐츠 검사 순서로 실행합니다.
정책이 요청을 차단하면 모델을 호출하지 않습니다.

출력 검사는 기본적으로 비활성화되어 있습니다. 활성화하면 모델 응답과 `returnDirect`
도구 결과를 애플리케이션에 전달하기 전에 허용하거나 차단합니다. 개인정보 출력 보호도
활성화했다면 해당 처리 이후에 콘텐츠를 검사합니다. 스트리밍 응답은 도구 루프의 중간
텍스트까지 모아서 검사하고, 전체 출력이 허용된 후 모든 응답 조각을 순서대로 전달합니다.
콘텐츠 검사는 텍스트를 수정하지 않습니다.

입력 크기와 제한 시간은 개인정보 처리 한도와 별도로 설정합니다.
검사 대상 필드와 스트리밍 한도는 [검사 범위와 한도](inspection.md#검사-범위와-한도)를,
외부 검사 모델로 텍스트를 보내는 조건은
[HTTP 검사 모델과 개인정보 처리](inspection.md#http-guard-모델과-개인정보-처리)를 참고하세요.

## 오류와 진단

라이브러리가 직접 발생시키는 개인정보 보호 오류는 `PrivacyGuardrailException`과
`PrivacyFailureCode`로 구분됩니다. 이러한 오류에는 원문의 개인정보나 분석기 응답
본문을 포함하지 않고, 실패 유형과 처리 단계처럼 진단에 필요한 정보만 제공합니다.

`PiiAnalyzerFailureObserver`도 같은 방식으로 정리된 실패 정보만 전달받습니다.
이 정보는 분석 결과를 변경하지 않으며, 메트릭, 추적과 로그 같은 운영 진단에
활용할 수 있습니다.

선택적으로 등록할 수 있는 `PrivacyEnforcementObserver`는 모델, 도구 입력, 도구 결과,
애플리케이션 출력 경계에서 발생한 `PROTECTED`, `DISCLOSED`, `BLOCKED` 결과를
전달합니다. 이벤트에는 `boundary`와 `outcome`만 포함되며, 옵저버에서 오류가
발생해도 개인정보 보호 처리에는 영향을 주지 않습니다.

모델 제공자, 애플리케이션 도구, 외부 라이브러리의 예외와 로그에는 개인정보가 들어
있을 수 있습니다. 로그에 민감한 값이 남지 않도록 각 구성 요소의 로깅 설정을 확인하세요.
Spring AI가 도구 결과로 쓸 수 있는 `ToolExecutionException`의 메시지는 라이브러리가
보호합니다.

오류 코드와 처리 단계는
[개인정보 보호 오류 처리](privacy.md#개인정보-보호-오류-처리)를 참고하세요.

## 자원 제한과 요청 정리

텍스트 변환, 구조화된 값 탐색, 분석 결과 보존과 응답 검사처럼 라이브러리가 직접
수행하는 개인정보 보호 작업에는 메모리 사용을 예측할 수 있도록 처리 상한이 적용됩니다.
주요 제한과 관련 설정은 [개인정보 보호](privacy.md)를 참고하세요.

Spring AI 스트리밍 요청이 취소되거나 오류가 발생하면 라이브러리는 해당 요청의
세션과 관리 중인 개인정보 매핑을 정리합니다.

요청 취소는 세션을 정리하지만 이미 실행 중인 동기식 분석기나 도구 코드를 강제로
중단하지는 않습니다. 이러한 구현에는 자체 제한 시간과 취소 처리가 필요합니다.

이 라이브러리의 자원 제한은 개인정보를 검사하고 변환하는 과정에 적용됩니다.
모델과 도구의 호출 횟수, 비용이나 동시 실행 수 같은 실행 정책은 기존 애플리케이션
또는 오케스트레이션 설정을 따릅니다.

## 테스트 지원

`spring-ai-privacy-guardrails-test` 모듈은 모델로 전달된 요청과 도구 실행에 전달된
입력을 기록할 수 있는 테스트 도구를 제공합니다. 로컬 테스트 대역으로 준비한
`ChatModel`과 함께 사용하면 원격 모델을 호출하지 않고도 개인정보가 모델에 전달되지
않았는지, 특정 도구에 필요한 원문 값만 공개됐는지, 요청 세션이 정상적으로 정리됐는지
검증할 수 있습니다.

`PrivacyTestProbe`는 개인정보 보호 경계의 동작을 검증하기 위한 테스트 전용 API이며,
자세한 사용 방법은 [테스트 지원](privacy.md#테스트-지원)을 참고하세요.

## 분석기 연동 방식

Presidio, OpenNLP, ONNX 같은 분석기 연동 모듈은 각 분석기의 탐지 결과를 공통
`PiiAnalyzer` 계약에 맞게 변환합니다. 어떤 분석기를 사용하더라도 이후의 탐지 결과
해석과 도구별 원문 공개 정책은 `core`의 공통 규칙을 따릅니다.

Presidio처럼 원격 분석 서비스를 사용하는 경우 연결 보안, 인증 정보와 배포 환경은
해당 서비스의 구성에 따릅니다. OpenNLP와 ONNX처럼 애플리케이션이 모델을 제공하는 방식에서는
사용할 모델에 따라 탐지 대상과 품질이 달라질 수 있습니다.

분석기별 설정은 [개인정보 보호](privacy.md)를 참고하세요.

## 저장 데이터

`ChatMemory`와 RAG 검색 결과는 지원되는 텍스트 형태로 모델이나 도구 입력에 포함될 때
보호됩니다. 저장소에 이미 기록된 데이터 자체는 자동으로 변경하지 않습니다.

자세한 범위는
[저장 데이터와 진단 정보](privacy.md#저장-데이터와-진단-정보)를 참고하세요.
