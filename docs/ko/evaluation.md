---
description: >-
  개인정보 보호, 도구 권한, 콘텐츠 검사의 경계 테스트와 재현 가능한 분석기 검증, 성능 벤치마크를 설명합니다.
---

# 평가와 벤치마크

[English](../evaluation.md) | **한국어**

<!-- i18n-source: docs/evaluation.md -->
<!-- i18n-source-sha256: aa01df9734813250fbc46900a52838f389399119fd7e5c13d33548b05019ed4f -->

이 저장소는 개인정보 보호, 도구 권한, 콘텐츠 검사를 테스트합니다.
데모 분석기의 회귀 테스트와 로컬 처리 시간을 측정하는 JMH 벤치마크도 포함합니다.

## 데모 분석기 회귀 테스트

데모의 로컬 규칙 분석기는 실행 가능한 샘플과 같은 설정을 사용해 검증용 데이터셋을
대상으로 테스트합니다. 테스트는 기대한 엔티티 유형과 원문 값을 탐지하는지, 보호 처리
결과에서 해당 원문이 제거되는지, 요청 세션이 정리되는지 확인합니다. 탐지된 개인정보는
원문 값을 직접 드러내지 않는 대체 문자열인 불투명 토큰(opaque token)으로 바뀝니다.

기본 데모 구성에서 회귀 테스트만 실행하려면 다음 명령을 사용합니다.

```bash
./gradlew :spring-ai-privacy-guardrails-sample-demo:test --tests io.github.ultramancode.springai.privacy.sample.integration.DemoRulesEvaluationTest
```

이 테스트는 데모 규칙의 변경을 확인하기 위한 것입니다. 이 결과는 일반적인 개인정보 탐지
정확도나 언어·도메인 전반의 탐지 성능을 의미하지 않습니다. 운영에 사용할 분석기는 해당
환경을 대표하는 데이터로 별도 검증해야 합니다.

## 도구 인자의 개인정보 토큰 전달 정확도

보호된 고객 ID를 모델이 조회 도구에 전달하는 과정을 비교하려면 실행 프로세스의
`OPENAI_API_KEY`를 설정하고 다음 명령을 실행합니다.

```bash
./gradlew -q :spring-ai-privacy-guardrails-sample-demo:evaluateToolTokenFidelity --args="MODEL 1"
```

`MODEL`에는 도구 호출을 지원하는 OpenAI Chat Completions 모델을 지정합니다. 모델이 도구 호출에
명시적인 추론 수준을 요구하면 `TOKEN_FIDELITY_REASONING_EFFORT`에 지원 값을 설정합니다.
한 회차는 합성 고객 조회 16건이며 API 요청은 최대 32회입니다. 같은 질문에서는 난수를 고정하고
대괄호와 구분자, 합성 원문 ID, 기존·현재 형식에 대한 도구 설명의 영향을 비교합니다.
고객이 두 명이면 회차마다 조회 대상을 번갈아 선택합니다.

CSV의 각 행에는 모델이 인자를 복사한 방식, 요청한 고객의 조회 성공 여부, 최종 응답이 그
고객의 요금제와 일치하는지가 기록됩니다. `restoredExpectedId` 열은 개인정보 코어가
등록된 토큰에서 요청한 고객의 ID를 복원했는지 나타냅니다. 원문 ID 대조군에서는 이 열이
비어 있습니다. 보호된 토큰을 받은 모델이 원문 ID를 직접 반환하면 조회는 성공할 수 있지만
복원 결과는 `false`입니다. 후보 형식에서는 정확히 일치하는 인자를 등록된 토큰으로 바꿔
복원합니다. 표준 오류에는 API가 반환한 모델 버전과 토큰 사용량을 출력합니다.

2026년 12월 4일 OpenAI 모델 6개에 한영 질문을 보냈을 때, 요청한 도구 인자에 토큰을 정확히
전달한 횟수는 현재 형식 70/72건, 기존 대괄호 형식 38/72건이었습니다. 세 가지 엔티티
유형을 사용했고 질문마다 식별자를 한 개에서 세 개까지 넣었습니다.

별도의 지원 기록 실험에서는 최대 192건의 레코드를 넣었습니다. 입력 56,121~72,249토큰에서
요청한 고객 ID로 조회한 횟수는 현재 형식 34/36건, 기존 형식 18/36건, 합성 원문 ID
35/36건이었습니다. 모델 세 개에 96,355~108,201토큰을 입력했을 때는 각각 8/9건, 2/9건,
9/9건이었습니다. 이 수치는 도구 인자와 원문 복원에 대한 결과입니다. 올바른 조회 후에도
최종 응답 내용이나 표현은 달라질 수 있습니다. 장문 실험은 개인정보 코어와 조회 도구를
직접 사용했습니다. 콘텐츠 검사를 켜면 검사기의 별도 문자 수 한도도 적용됩니다.

Claude Haiku 5.5, Sonnet 5.5, Opus 5.5에는 고객·이메일·주문 참조값이 담긴 한영 티켓을
보냈습니다. 같은 질문으로 도구 호출을 비교했을 때, 발급용 16자 난수와 같은 바이트를
16진수 24자로 표현한 후보는 각각 151건 모두 요청한 참조값을 전달했습니다.
입력 813,539~836,023토큰에서는 형식별 5건 모두 성공했습니다. 참조값만 일반 텍스트로
답하도록 하면 두 형식 모두 21건 중 14건이 정확히 일치했고 나머지 응답에는 설명이 붙었습니다.

별도의 이메일 조회에서는 Spring AI 개인정보 보호 콜백을 사용했습니다. 도구 파라미터
설명에 이메일 예시를 넣었을 때 현재 형식으로 대상 계정을 조회한 횟수는 16/18건입니다.
나머지 두 건에서 Haiku는 도구를 호출하지 않고 답했습니다. 같은 질문에서 파라미터 설명에
“개인정보 토큰을 포함하여 전달받은 이메일 값을 그대로 넘겨 주세요”를 추가하자 18건
모두 올바른 계정을 조회하고 해당 요금제 이름을 답했습니다. 콜백은 각 조회 결과의
이메일을 다시 보호한 후 모델에 전달했습니다.

## 경계 테스트

경계 테스트는 탐지 정확도를 측정하지 않습니다. 모델·도구·출력·요청 수명주기의 각
경계에서 설정한 정책이 적용되는지를 확인합니다. 전체 저장소 검증은 다음 명령으로
실행합니다.

```bash
./gradlew --no-daemon clean check
```

ONNX 테스트는 처음 실행할 때 테스트 모델을 내려받고, 이후에는 캐시된 파일을 재사용합니다.
자세한 내용은 [ONNX 테스트 모델 준비](inspection.md#reproduce-onnx-tests)를 참고하세요.

기본 검증은 테스트용 모델과 로컬 구성 요소를 사용합니다. 실제 원격 모델이나 분석 서비스를
사용하는 검증은 별도의 선택형 테스트입니다.

콘텐츠 검사 테스트는 규칙, ONNX 모델, HTTP 백엔드와 Spring AI 연동을 다룹니다.
검증 범위는 [콘텐츠 검사 검증](inspection.md#검증)을 참고하세요.

### 개인정보 보호 경계 검증 매트릭스

이 매트릭스는 재현 가능한 자동화 테스트로 검증한 개인정보 보호 경계를 기록합니다.

| 경계 | 검증된 동작 | 테스트 |
| --- | --- | --- |
| 직접 프롬프트 → 모델 | 탐지된 개인정보 원문은 모델 호출 전에 요청 범위의 불투명 토큰으로 대체됩니다. | [ChatClient](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyChatClientIntegrationTest.java) |
| Spring AI 채팅 메모리 → 모델용 복사본 | 저장된 메모리는 애플리케이션 소유 원문을 유지할 수 있지만, 모델에 전달되는 복사본의 탐지된 개인정보는 불투명 토큰으로 바뀝니다. | [채팅 메모리](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyChatMemoryIntegrationTest.java) |
| Spring AI VectorStore RAG → 모델 | 검색 결과에 탐지된 개인정보가 포함되어 있어도 모델 호출 전 원문은 불투명 토큰으로 대체됩니다. | [VectorStore RAG](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyVectorStoreRagIntegrationTest.java) |
| 허용된 도구 입력값 공개 | 범위가 지정된 도구는 명시적으로 허용된 엔티티 유형의 원문만 받습니다. | [원문 공개](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyToolCallbackWrapperTest.java) |
| 거부된 도구 입력값 공개 | 허용되지 않은 입력값의 원문은 보호 상태를 유지합니다. | [원문 공개](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyToolCallbackWrapperTest.java) |
| 도구 결과 → 모델 | 도구 결과의 탐지된 개인정보는 모델로 돌아가기 전에 불투명 토큰으로 바뀝니다. | [연속 도구 호출](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-test/src/test/java/io/github/ultramancode/springai/privacy/test/PrivacySequentialToolIntegrationTest.java) |
| MCP Streamable HTTP 도구 왕복 | 로컬 MCP 왕복에서 허용된 입력값만 복원하고, 거부된 값은 보호하며, 결과는 모델로 돌아가기 전에 다시 보호됩니다. | [MCP 왕복](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/samples/spring-ai-demo/src/test/java/io/github/ultramancode/springai/privacy/sample/mcp/infrastructure/McpToolLoopIntegrationTest.java) |
| Spring Security 도구 공개·실행 권한 검사 | 허용된 도구만 공개·실행합니다. 개인정보 보호를 함께 사용하면 권한 확인 후 원문을 복원합니다. | [개인정보 보호와 조합](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-security/src/test/java/io/github/ultramancode/springai/privacy/security/SpringSecurityToolBoundaryIntegrationTest.java), [권한 검사 단독](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-security/src/test/java/io/github/ultramancode/springai/privacy/security/ToolAuthorizationStandaloneIntegrationTest.java) |
| Tool Search와 도구 변경 검사 | 허용된 도구만 검색할 수 있습니다. 허용되지 않거나 등록되지 않은 도구의 호출과 지원하지 않는 도구 변경을 거부합니다. | [도구 검색](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-security/src/test/java/io/github/ultramancode/springai/privacy/security/SpringSecurityToolSearchIntegrationTest.java), [도구 변경](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-security/src/test/java/io/github/ultramancode/springai/privacy/security/SpringSecurityToolMutationIntegrationTest.java) |
| 호출 방식별 도구 권한 검사 | 요청 시작 시 확인한 사용자의 인증 정보로 도구 권한을 검사합니다. 인증 정보가 없으면 도구를 실행하지 않습니다. 세부 검증 항목은 [도구 권한 검사의 인증 정보 처리](#도구-권한-검사의-인증-정보-처리)를 참고하세요. | [인증 정보 전파](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-security/src/test/java/io/github/ultramancode/springai/privacy/security/SpringSecurityContextPropagationIntegrationTest.java) |
| 정상 완료와 오류 시 요청 수명주기 | 정상 완료 또는 후속 처리 실패 후 세션이 종료됩니다. | [요청 수명주기](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyLifecycleAdvisorTest.java) |
| 논리적 스트리밍 응답 보호 | 출력 프레임을 하나의 논리적 응답으로 버퍼링하므로 여러 프레임에 걸친 개인정보를 응답 소비자에게 전달하기 전에 보호합니다. | [스트리밍 출력](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyOutputAdvisorStreamTest.java) |
| 일부 응답 버퍼링 후 스트리밍 취소 | 취소 시 개인정보 원문을 내보내지 않고 상위 스트림 처리를 취소하며, 개인정보 보호 세션을 종료하고 해당 매핑을 무효화합니다. | [요청 수명주기](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.5.0/spring-ai-privacy-guardrails-spring-ai/src/test/java/io/github/ultramancode/springai/privacy/springai/PrivacyLifecycleAdvisorTest.java) |

### Spring Security 검증 구성

도구 권한 검사와 Tool Search는 다음 두 구성을 모두 테스트합니다.

- 도구 권한 검사만 적용한 구성
- 도구 권한 검사와 개인정보 보호를 함께 적용한 구성

모델 응답에서 요청한 도구 전체의 권한을 확인한 뒤 실행을 시작합니다.
각 도구의 실행 직전에 권한을 다시 확인합니다.

Tool Search는 검색 결과가 요청 시작 시 등록된 도구인지 확인합니다.

### 도구 권한 검사의 인증 정보 처리

애플리케이션이 제공한 인증 정보가 도구 권한 검사에 사용되는지 다음 조건에서 확인합니다.

- **스트리밍:** Reactor의 보안 컨텍스트에 등록된 사용자로 도구 권한을 검사합니다.
  호출 스레드에도 인증 정보가 있으면 Reactor의 정보를 우선하고, Reactor에 보안
  컨텍스트가 없을 때만 호출 스레드의 인증 정보를 사용합니다.
- **인증 정보 누락:** 동기 호출에서 도구가 등록된 요청에 인증 정보가 없으면 도구를
  실행하지 않고 요청을 거부합니다. 스트리밍에서 Reactor의 보안 컨텍스트가 명시적으로
  비어 있으면, 호출 스레드의 인증 정보로 대신 실행하지 않고 요청을 거부합니다.
- **비동기 호출:** `ChatClient` 호출을 다른 스레드에서 시작할 때, 인증 정보를
  전달하도록 설정하면 해당 사용자의 권한으로 도구를 실행합니다. 전달하지 않아
  인증 정보가 없으면 도구를 실행하지 않고 요청을 거부합니다.
- **요청 정리:** 요청이 완료되거나 인증 정보 누락으로 거부된 뒤, 또는 스트리밍이
  취소된 뒤에 해당 요청의 도구 권한 검사 상태가 남아 있지 않은지 확인합니다.

인증 정보 전달 설정과 적용 조건은
[동기·스트리밍·비동기 호출의 인증 정보](security.md#동기스트리밍비동기-호출의-인증-정보)를
참고하세요.

## JMH 벤치마크

저장소의 JMH 벤치마크는 로컬 규칙 분석, 요청별 개인정보 토큰화, 도구 경계 처리와 원문 복원 등 주요
로컬 처리 경로의 실행 시간을 측정합니다. 같은 환경에서 결과를 비교하면 입력 규모에 따른
변화와 버전 간 성능 변화를 살펴볼 수 있습니다.

전체 벤치마크는 다음 명령으로 실행합니다.

```bash
./gradlew :spring-ai-privacy-guardrails-benchmarks:jmh
```

결과는 `spring-ai-privacy-guardrails-benchmarks/build/reports/jmh/results.json`에 저장됩니다.
결과를 비교할 때는 동일한 JVM과 실행 환경을 사용하세요.
