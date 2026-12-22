---
description: >-
  개인정보 탐지, 토큰화, 도구별 원문 공개, 출력 보호와 처리 한도를 설정합니다.
---

# 개인정보 보호

[English](../privacy.md) | **한국어**

<!-- i18n-source: docs/privacy.md -->
<!-- i18n-source-sha256: b31ceb050d402c035d0aed3264f6fdba0f2a74581b6ccfe8a36df3e399ceadc2 -->

개인정보 보호는 탐지된 개인정보를 요청별 불투명 토큰으로 바꾸어 모델에 전달합니다.
도구에는 정책이 허용한 원문만 공개하고, 도구 결과도 모델이나 애플리케이션에
전달하기 전에 보호합니다.

데이터에 맞는 분석기를 구성한 뒤 클라이언트 정책에서 `privacy()`를 선택하세요.
의존성, 클라이언트 생성과 기능 선택은 [설정](configuration.md)을 참고하세요.

Spring AI 표준 메시지와 `DeepSeekAssistantMessage`를 지원합니다.
그 밖의 제공자 전용 메시지나 사용자 정의 메시지는 알 수 없는 필드의 개인정보가
보호되지 않은 채 전달되지 않도록 거부합니다.

[시작하기](getting-started.md) · [규칙·프리셋](#로컬-규칙과-프리셋) · [도구 원문 공개](#도구별-원문-공개) · [출력 보호](#출력-정책과-스트리밍) · [문제 해결](troubleshooting.md)

<a id="choose-an-analyzer"></a>

## 분석기 선택

다음 분석기의 탐지 결과에 같은 보호 흐름을 적용합니다.
[여러 분석기를 조합](#탐지와-해석)할 수도 있습니다.

| 분석기 | 탐지 방식 |
| --- | --- |
| [Presidio](#presidio-분석기) | Presidio 서비스를 통한 개인정보 탐지 |
| [OpenNLP](#opennlp-분석기) | 애플리케이션 JVM 내부의 모델로 개체명 인식 |
| [ONNX](#onnx-분석기) | 애플리케이션 JVM 내부의 ONNX 토큰 분류 모델로 개체명 인식 |
| [로컬 규칙](#로컬-규칙과-프리셋) | 내장 규칙 또는 애플리케이션에서 정의한 패턴·검증 로직 |

다른 탐지 모델이나 서비스를 연결하려면 `PiiAnalyzer`를 구현한
[사용자 정의 분석기](#사용자-정의-분석기)를 등록합니다.

## 설정 속성

아래 표에서 전체 경로를 따로 적지 않은 속성은 모두 `spring.ai.privacy` 아래에
설정합니다.

| 속성 | 기본값 | 의미 |
| --- | --- | --- |
| `analysis.language` | `en` | 대소문자를 구분하지 않는 ASCII 언어 코드입니다. 소문자 정규형으로 분석기에 전달합니다. |
| `analysis.included-entity-types` | 비어 있음 | 탐지 허용 목록입니다. 목록에 있는 엔티티 유형만 보호하며, 비어 있으면 탐지된 모든 유형을 보호합니다. |
| `analysis.minimum-score` | `0.0` | 탐지 결과를 채택할 최소 신뢰도입니다. 모든 분석기에 적용합니다. |
| `analysis.excluded-values` | 비어 있음 | 탐지된 글자와 정확히 같으면 탐지 결과에서 뺄 값입니다. |
| `analysis.mode` | `UNION` | 여러 분석기를 실행하고 결과를 조합하는 방식입니다. [탐지와 해석](#탐지와-해석)을 참고하세요. |
| `analysis.primary-provider` | 미설정 | `PRIMARY` 및 `PRIMARY_WITH_FALLBACK` 모드와 `REQUIRE_PRIMARY` 실패 정책에서 사용할 주 분석기의 ID입니다. 대소문자를 구분하지 않습니다. |
| `analysis.supplemental-providers` | 비어 있음 | 주 분석기와 함께 실행해 탐지를 보완할 보조 분석기의 ID 목록입니다. |
| `analysis.failure-policy` | `REQUIRE_ALL` | 분석기 가용성에 대한 실패 정책입니다. |
| `analysis.provider-minimum-scores` | 비어 있음 | 분석기 ID별 최소 신뢰도입니다. 전체 최소 신뢰도와 비교해 더 큰 값을 적용합니다. |
| `analysis.entity-aliases` | 비어 있음 | 분석기 엔티티 레이블을 정규 유형에 연결하는 명시적 매핑입니다. |
| `analysis.type-conflict-fallback` | `PII` | 해석하지 못한 중첩 유형 충돌에 사용할 유형입니다. |
| `rules.enabled` | `false` | 로컬 RULES 분석기의 자동 구성을 활성화합니다. |
| `rules.presets` | `[]` | 선택할 프리셋 이름입니다. COMMON은 자동 포함되지 않습니다. |
| `rules.include` | `[]` | 추가로 실행할 등록된 규칙 ID입니다. |
| `rules.exclude` | `[]` | 실행하지 않을 등록된 규칙 ID입니다. |
| `processing.max-text-characters` | `1000000` | 텍스트나 JSON 문서 하나의 최대 길이입니다. 배치 분석에서는 모든 텍스트의 길이를 합산합니다. |
| `processing.max-output-characters` | `8000000` | 변환 결과의 최대 길이입니다. 원문을 그대로 반환할 때도 적용합니다. |
| `processing.max-value-tree-characters` | `1000000` | 값 트리나 JSON 문서 하나에서 문자열 값·맵 키·숫자 표현의 길이를 합산한 상한입니다. 직접 값 트리를 토큰화할 때는 `BigDecimal` 분석 텍스트의 누적 길이에도 적용합니다. |
| `processing.max-value-tree-nodes` | `100000` | 값 트리나 JSON 문서 하나의 최대 노드 수입니다. 컨테이너·스칼라 값·맵 키를 포함합니다. |
| `processing.max-depth` | `128` | 값 트리나 JSON 문서 하나의 최대 중첩 깊이입니다. |
| `processing.max-analysis-segments` | `100000` | 한 번의 배치 분석에 전달하는 텍스트의 최대 개수입니다. |
| `processing.max-result-spans` | `100000` | 한 번의 분석에서 분석기나 호출자로부터 받는 원시 탐지 범위의 최대 개수입니다. 세션 배치에서 새로 생성된 결과는 합산하고 재사용한 결과는 다시 세지 않습니다. |
| `presidio.enabled` | `false` | Presidio 분석기를 활성화합니다. |
| `presidio.analyzer-url` | `http://localhost:5002` | 분석기의 기본 URI입니다. |
| `presidio.timeout` | `5s` | 응답 본문 수신 완료까지 포함해 각 HTTP 요청 시도와 상태 확인에 적용되는 제한 시간입니다. |
| `presidio.max-retries` | `1` | 첫 시도 이후의 재시도 횟수입니다. |
| `presidio.retry-backoff` | `300ms` | 시도 사이의 대기 시간입니다. |
| `presidio.max-response-bytes` | `8388608` | Presidio 응답 본문의 최대 바이트 수입니다. |
| `presidio.max-response-depth` | `64` | Presidio 응답의 최대 JSON 중첩 깊이입니다. |
| `presidio.headers` | 비어 있음 | Presidio 요청에 추가할 HTTP 헤더입니다. `Content-Type`은 라이브러리가 관리하므로 설정할 수 없습니다. |
| `opennlp.enabled` | `false` | 사용자가 제공한 로컬 OpenNLP 모델을 활성화합니다. |
| `opennlp.tokenizer-model` | 미설정 | 선택적인 tokenizer 모델 리소스입니다. 설정하지 않으면 `SimpleTokenizer`를 사용합니다. |
| `opennlp.entity-models` | 비어 있음 | 정규 엔티티 유형을 필수 name-finder 모델 리소스에 연결합니다. |
| `onnx.enabled` | `false` | ONNX 분석기를 활성화합니다. |
| `onnx.model` | 미설정 | ONNX 모델 파일의 경로입니다. 필수입니다. |
| `onnx.tokenizer` | 미설정 | 모델의 `tokenizer.json` 경로입니다. 필수입니다. |
| `onnx.model-config` | 미설정 | 모델의 `config.json` 경로입니다. 필수입니다. |
| `onnx.label-mapping` | 비어 있음 | 다른 이름으로 보고할 모델 라벨과 그 엔티티 유형입니다. |
| `onnx.labels-to-ignore` | 비어 있음 | 탐지 결과를 보고하지 않을 모델 라벨입니다. |
| `onnx.window-size` | `512` | 모델이 한 번에 읽는 최대 토큰 수입니다. [분석기 설정](#분석기-설정)을 참고하세요. |
| `onnx.overlap-size` | `onnx.window-size`의 4분의 1 | 긴 글을 나눌 때 이웃한 두 부분이 함께 갖는 토큰 수입니다. |
| `onnx.intra-op-threads` | `2` | 모델을 한 번 실행할 때 사용하는 CPU 스레드 수입니다. |
| `onnx.timeout` | `30s` | 분석 한 번에 허용하는 시간입니다. |

규칙 선택 목록(`rules.presets`, `rules.include`, `rules.exclude`), Presidio `headers`,
OpenNLP `entity-models`, ONNX `label-mapping`과 `labels-to-ignore`의 기본값은 비어 있습니다.
Spring Boot 설정 메타데이터는 IDE 자동 완성을 제공합니다.

`analysis.language`는 영숫자 단어를 하나의 하이픈 또는 밑줄로 구분한
1–64자 ASCII 식별자를 받습니다. 대소문자를 구분하지 않으며 `core`는
소문자 정규형을 모든 분석기에 전달합니다. 공백, 문법에 없는 문장부호,
빈 구분자와 반복된 구분자는 자동으로 잘라내거나 보정하지 않고 거부합니다.

스타터는 구성한 `PiiAnalyzer` Bean으로 `PrivacyService`를 제공합니다.
`PrivacyService`를 사용해 클라이언트를 직접 연동할 때 사용할
`PrivacyChatClientConfigurer`와 `PrivacyToolCallbackFactory`도 제공합니다.

### 설정 오타 진단

기본 Spring Boot 스타터는 이 라이브러리가 정의한 고정 `spring.ai.privacy` 설정에서
알 수 없는 프로퍼티 이름을 발견하면 경고합니다. 이 경고는 애플리케이션 시작을
막지 않습니다.

예를 들어 다음 오타는 `rules.enabled`를 제안하는 경고를 기록합니다.

```yaml
spring:
  ai:
    privacy:
      rules:
        enabledd: true
```

진단 대상은 `processing`, `analysis`, `rules` 안의 프로퍼티 이름입니다.
알 수 없는 최상위 영역, 분석기별 설정, 동적 맵 키와 목록 값은 검사하지 않습니다.

진단 메시지에는 설정값, 자격 증명 또는 동적 맵 키를 포함하지 않습니다.

## 탐지와 해석

분석기는 원문에서 개인정보를 찾은 위치와 유형, 신뢰도를 반환합니다. 개인정보 유형은
`PERSON`, `EMAIL_ADDRESS`처럼 구분하며, 설정과 API에서는 이를 엔티티 유형이라고
부릅니다. 라이브러리는 분석 결과에 엔티티 별칭, 탐지 허용 목록, 신뢰도 하한,
제외 값, 분석기 선택과 겹치는 범위의 처리 규칙을 적용합니다. 탐지 위치는 항상 원문 텍스트를
기준으로 합니다. 로컬 규칙, Presidio, OpenNLP, ONNX와 Spring Bean으로 등록한 사용자 정의
`PiiAnalyzer`를 함께 사용할 수도 있습니다.

`UNION` 모드에서는 설정한 모든 분석기를 실행하고 탐지 결과를 병합합니다. 겹치는
범위 중 하나가 다른 범위를 완전히 포함하면 해당 범위의 유형을 유지합니다. 일부만
겹치는 경우 개인정보의 일부가 노출되지 않도록 범위를 하나로 합치며, 유형 충돌을
해결할 수 없으면 범용 개인정보 유형인 `PII`로 처리합니다.

분석기가 잡은 글자가 `analysis.excluded-values`의 값과 정확히 같으면 그 탐지를
결과에서 뺍니다. 따라서 그 값은 토큰화하거나 마스킹하지 않으며, 출력 차단의 근거도
되지 않습니다.

분석기 실행 실패는 `analysis.failure-policy` 설정에 따라 처리합니다. `REQUIRE_ALL`은
분석기 하나라도 실패하면 요청 처리도 실패합니다. `REQUIRE_PRIMARY`는 주 분석기의 성공을
요구하지만 다른 분석기의 실패는 허용합니다. `ALLOW_PARTIAL`은 성공한 분석기의 탐지
결과만 사용하므로 보호 범위가 줄어들 수 있으며, 모든 분석기가 실패하면 요청도
실패합니다.

다음 설정은 Presidio와 내장 COMMON·KR 규칙을 함께 실행하고, 기본 `UNION`
모드로 탐지 결과를 병합합니다.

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

`PRIMARY` 모드에서는 주 분석기와 보조 분석기만 실행하며, 그 외의 분석기가
구성되어 있으면 설정 오류로 처리합니다.

`PRIMARY_WITH_FALLBACK` 모드를 사용하려면 실패 정책을 `ALLOW_PARTIAL`로 설정하고,
주 분석기 외에 분석기를 하나 이상 구성해야 합니다. 보조 분석기는 주 분석기와 항상
함께 실행하고, 대체 분석기는 주 분석기가 실패한 경우에만 실행합니다.

`analysis.provider-minimum-scores`에 분석기 ID를 추가해도 해당 분석기가 자동으로
등록되거나 활성화되지는 않습니다. 이 설정은 이미 등록된 분석기의 탐지 결과에
적용할 신뢰도 하한만 지정합니다. 분석기를 사용하려면 앞의 예시처럼
`presidio.enabled` 또는 `rules.enabled`를 설정하거나 직접 분석기 Bean을 등록해야 합니다.

분석기 ID(provider ID)는 `RULES`, `PRESIDIO`, `OPENNLP`, `ONNX`처럼 각 분석기를 구분하는
이름입니다. 영문자와 숫자로 이루어진 구간을 단일 하이픈(`-`) 또는 밑줄(`_`)로
연결한 1–128자의 ASCII 식별자이며, 라이브러리는 분석기 ID의 대소문자를
구분하지 않고 대문자 형태로 정규화합니다. 허용되지 않은 문장부호나 공백,
잘못되거나 연속된 구분자는 거부합니다. 각 `PrivacyService`에 전달하는 분석기 ID는
서로 달라야 합니다.

엔티티 레이블은 대문자 영문자와 숫자로 이루어진 구간을 단일 밑줄(`_`)로 연결한
1–128자의 ASCII 식별자입니다. 설정에 적는 엔티티 유형과 별칭은 이 형식을 지켜야 하며,
다른 형식은 오류로 처리합니다.

분석기가 반환한 레이블은 이 형식으로 변환합니다. 영문자는 대문자로 바꾸고 숫자는 그대로
두며, 그 사이의 다른 문자는 밑줄 하나로 바꿉니다. 예를 들어 `first-name`은 `FIRST_NAME`이
됩니다. 영문자나 숫자가 없거나 변환한 이름이 128자를 넘는 레이블은 `PII`가 됩니다.
분석기가 `first-name`을 반환하더라도 `entity-aliases`에는 `FIRST_NAME: PERSON`처럼 적으세요.

이렇게 변환한 뒤에는 이름을 그대로 유지합니다. 예를 들어 Presidio가 `US_SSN`으로 보고한
값은 탐지 결과, 토큰, 정책에서도 `US_SSN`입니다. 여러 이름을 하나의 엔티티 유형으로
다루려면 `entity-aliases`에 매핑하세요.

```yaml
spring:
  ai:
    privacy:
      analysis:
        entity-aliases:
          US_SSN: NATIONAL_ID
          KR_RRN: NATIONAL_ID
```

이렇게 설정하면 둘 다 `NATIONAL_ID`가 됩니다. 탐지 허용 목록과 `ToolDisclosurePolicy`에는
`NATIONAL_ID`를 적으세요.

탐지 허용 목록인 `analysis.included-entity-types`는 이름이 정확히 같은지 비교합니다. 목록에
없는 이름으로 탐지된 값은 보호하지 않습니다. 예를 들어 `[PERSON, PII]`는 `US_SSN`으로
보고된 값을 보호하지 않습니다. 보호하려면 목록에 `US_SSN`을 추가하세요.

허용 목록에 잘못 적은 이름이 있는지는 애플리케이션을 시작할 때 검사합니다. `PII`, `PERSON`,
`ORGANIZATION`, `LOCATION`, `EMAIL_ADDRESS`, `PHONE_NUMBER`, `NATIONAL_ID`,
`CREDIT_CARD`, `DATE_TIME`, `IP_ADDRESS`, `URL`, `IBAN_CODE`, `CRYPTO`, `NRP`,
`MEDICAL_LICENSE`와 `entity-aliases`에서 매핑한 결과 유형은 항상 허용합니다. 그 밖의 이름을
검사하는 방식은 분석기에 따라 다릅니다.

- 로컬 규칙, OpenNLP, ONNX 분석기는 자신이 찾을 수 있는 유형을 자동으로 알려 줍니다.
  예를 들어 ONNX 분석기는 모델의 `config.json`에서 라벨 목록을 읽습니다. 이 분석기들만
  사용하면서 아무도 찾을 수 없는 이름을 적으면 애플리케이션이 시작되지 않습니다.
- Presidio는 엔티티 유형을 선언하지 않습니다. Presidio를 사용하면 오류 대신 경고 로그를
  남기며, `PiiEntityTypes`에 정의된 이름에는 경고하지 않습니다.

사용자 정의 분석기는 `PiiAnalyzer.supportedEntityTypes()`를 재정의해 엔티티 유형을 선언할 수
있습니다. 재정의하지 않으면 이 검사에서 Presidio와 똑같이 처리합니다.

### 구조화된 JSON

일반 메시지나 도구 결과가 JSON 형식이 아니더라도 평문으로 개인정보 보호를 적용할 수
있습니다. 구조화된 JSON이 반드시 필요한 경계에서만 잘못된 JSON을 거부합니다.

구조화된 JSON에서는 속성 이름을 보존하고 문자열 값과 숫자 값을 분석합니다.
비어 있거나 공백으로만 이루어진 문자열 값은 분석하지 않습니다. 탐지한 문자열의
시작·끝 위치는 해당 값의 텍스트를 기준으로 계산합니다.

예를 들어 `{"name":"Alice","city":"Seoul"}`에서는 `Alice`와 `Seoul`이
각각 분석 대상이 됩니다. 외부 요청 횟수와 처리 비용은 선택한 분석기와
분석할 텍스트의 양에 따라 달라집니다.

### 사용자 정의 분석기

`PiiAnalyzer`의 `analyze(text, options, limits)`를 구현해 텍스트 하나의 탐지 범위를
반환합니다.

사용자 정의 분석기는 여러 요청에서 공유될 수 있으므로 스레드 안전(thread-safe)하고
재진입 가능하게 구현해야 합니다. 각 분석기는 고유한 분석기 ID를 제공해야 하며,
블로킹 작업에는 유한한 제한 시간을 적용하고 스레드 중단 요청도 적절히 처리해야 합니다.

`PiiAnalyzer.analyzeSegments(texts, options, limits)`의 기본 구현은 각 텍스트에 대해
`analyze(...)`를 호출합니다. 외부 서비스의 배치 API를 사용하려면 이 메서드를
재정의할 수 있습니다. 결과는 입력 순서에 맞춰 텍스트별로 반환하고, 탐지 범위의
시작·끝 위치는 해당 텍스트를 기준으로 계산해야 합니다.

결과를 수집할 때는 전달받은 `limits`를 준수해야 합니다. 배치 분석에서는 결과 수 제한을
배치 전체에 적용합니다.

## 로컬 규칙과 프리셋

로컬 탐지 규칙을 Java에 정의하고 설정에서 선택합니다. core 모듈에는 COMMON·KR·US 프리셋이
포함되어 있습니다. 내장 규칙은 프리셋이나 규칙 ID로 선택한 것만 실행됩니다.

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

COMMON과 KR 프리셋을 선택합니다. `include`는 US 프리셋 전체가 아니라 그중 `us-ssn`만 추가합니다.
`exclude`는 COMMON에 들어 있는 `credit-card`를 뺍니다.

애플리케이션 규칙은 개별 Spring Bean으로 등록합니다.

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

`rules.enabled=true`이면 등록한 규칙 Bean은 `include`에 적지 않아도 실행됩니다.
끄려면 `employee-id` 같은 규칙 ID를 `exclude`에 추가합니다.

`PatternPiiRule.builder()`에는 `id`, `entityType`과 하나 이상의 `pattern`이 필요합니다.
라이브러리에서 제공하는 타입은 `.entityType(PiiEntityTypes.CREDIT_CARD)`처럼
`PiiEntityTypes` 상수로 지정하고, 애플리케이션 전용 타입은 `"EMPLOYEE_ID"` 같은 문자열로 지정할 수 있습니다.

`PatternPiiRule.PatternDefinition`은 Java 정규식, 점수, 캡처 그룹과 선택적인
`Predicate<String>`을 묶습니다. 빌더에는 정규식과 점수를 반드시 지정해야 합니다.
캡처 그룹의 기본값은 0이며 전체 매치를 선택합니다.

검증 함수는 캡처된 후보를 받아 `true`면 채택하고 `false`면 제외합니다.
후보 파싱, 체크섬, 업무 조건을 검사할 수 있습니다.
검증 함수를 지정하지 않으면 모든 매치를 채택합니다.

규칙 빌더의 `.addPattern(...)`으로 정의 하나를 추가하거나
`.addPatterns(...)`으로 컬렉션의 정의들을 추가합니다.
두 메소드 모두 기존 패턴을 유지하며, 추가한 순서대로 각각의 점수, 캡처 그룹과 검증 함수를 적용합니다.

본문에서 직접 탐지하려면 `PiiRule`의 `id()`, `entityTypes()`, `analyze(text, options, limits)`를
구현합니다. `PiiSpan`의 위치는 원문의 UTF-16 기준으로 start 포함, end 제외입니다.
탐지 결과가 없으면 빈 목록을 반환합니다.

프리셋 선택은 분석 언어와 독립적입니다. 독립적인 원격 서비스나 모델은 `PiiAnalyzer`로 연결합니다.

### 프리셋 선택

`PiiRulePreset`은 등록된 규칙 ID를 순서대로 묶고 이름을 붙인 정의입니다. 한 규칙이
여러 프리셋에 속하거나 어느 프리셋에도 속하지 않을 수 있습니다. 프리셋은 등록만으로
선택되지 않습니다. 프리셋은 `presets`로, 규칙 하나는 `include`로 선택합니다.

`builtIns()`와 `builtInsWithScores(...)`는 내장 규칙과
`BuiltInPiiRules.presets()`에 정의된 COMMON, KR, US 프리셋을 등록합니다.

`addRule(...)`로 애플리케이션 규칙 하나를 등록하거나 `addRules(...)`로 컬렉션을 등록합니다.
두 메소드는 기존에 등록한 규칙을 유지하며, 컬렉션은 순회 순서대로 복사합니다.
이렇게 등록한 규칙은 프리셋이나 `include`로 선택해야 실행됩니다.

카탈로그는 프리셋을 순서대로 펼치고 `include`를 추가한 뒤 중복 ID의 첫 위치를 유지하고
`exclude`를 적용합니다. COMMON도 명시적으로 선택해야 합니다.

규칙 ID는 1–64자의 ASCII 소문자·숫자와 그 사이의 단일 하이픈을 사용합니다.
프리셋 이름은 ASCII 문자로 시작하며
최대 64자의 ASCII 문자·숫자·하이픈·밑줄을 사용합니다. 두 이름 모두 대소문자를 구분합니다.

Java에서는 `BuiltInPiiRuleIds` 상수로 내장 규칙 ID를 참조할 수 있습니다.
내장 프리셋 이름은 `BuiltInPiiPresetNames` 상수로, 애플리케이션에서 정의한 이름은
`"COMPANY"` 같은 문자열로 지정할 수 있습니다.

중복 정의, 미등록 참조, 활성 상태의 빈 선택은 구성 오류입니다.

규칙 자동 구성은 기본적으로 비활성이며, `rules.enabled=true`이면
Boot가 설정된 선택과 등록한 `PiiRule` Bean으로 `RuleBasedPiiAnalyzer`를 생성합니다.

`RuleBasedPiiAnalyzer` Bean을 직접 선언하면 `rules.enabled=true`여도 자동 선택을
대체합니다. Boot가 해당 Bean을 인식하도록 Bean 메서드의 반환 타입을
`RuleBasedPiiAnalyzer`로 선언하세요.
애플리케이션 규칙과 프리셋을 포함한 규칙 등록과 선택은 해당 Bean에서 구성합니다.
직접 선언한 분석기는 `rules.enabled=false`일 때도 동작합니다.
다른 분석기 provider와는 계속 병행할 수 있습니다.

애플리케이션 프리셋을 정의하려면 `PiiRulePreset` Bean을 등록합니다. 이름은 내장
프리셋이나 다른 등록된 프리셋과 달라야 합니다.

```java
@Bean
PiiRulePreset companyPreset() {
    return new PiiRulePreset("COMPANY", List.of("employee-id", BuiltInPiiRuleIds.EMAIL));
}
```

`presets: [COMPANY]`로 선택할 수 있습니다. 순수 Java에서는 위 `employeeIdRule()`로 만든
규칙을 `PiiRuleCatalog`에 전달합니다.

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

`analyzerBuilder()`는 `RuleBasedPiiAnalyzer`를 만드는 빌더를 생성합니다.
`presets`, `include`, `exclude`는 문자열이나 컬렉션을 받으며 기본값은 빈 목록입니다.
각 호출은 전달한 값을 복사하고 해당 선택 항목을 대체합니다.

### 실행과 한도

선택된 규칙은 하나의 `RULES` provider로 실행하며 Presidio·OpenNLP·ONNX와 병행할 수 있습니다.
로컬 규칙 제외는 해당 규칙에만 적용됩니다. 규칙 예외나 잘못된 결과는 RULES 호출 전체를
실패시키고 설정한 provider 실패 정책을 따릅니다. 결과는 선언된 엔티티 유형과 원문 안의
유효한 범위를 사용해야 하며 빈 범위는 허용하지 않습니다.

결과 수 한도는 규칙·provider 전체에 적용됩니다. 결과 하나를 더 추가하면
`limits.maxResultSpans()`를 초과하는 경우, 규칙은 코드가 `PAYLOAD_LIMIT_EXCEEDED`이고
단계가 `ANALYSIS`인 `PrivacyGuardrailException`을 던져야 합니다.
처리 한도 초과는 provider 실패 정책과 관계없이 작업 전체를 중단합니다.

규칙과 검증 함수는 스레드 안전해야 하며 중단을 존중하고 분석기의 수명 동안
안정적이어야 합니다. Java 정규식은 주의해서 작성해야 합니다.
한 번의 매칭 안에서 역추적이 길어지면 다음 중단 확인까지 오래 걸릴 수 있습니다.

### 내장 규칙

| 프리셋 | 규칙 ID | 엔티티 유형 | 지원 범위 |
| --- | --- | --- | --- |
| COMMON | email | `EMAIL_ADDRESS` | 점으로 구분한 DNS 도메인의 ASCII 이메일. `@` 앞부분에는 작은따옴표·느낌표 같은 특수 문자를 사용할 수 있습니다. `@` 앞부분을 큰따옴표로 감싼 주소, 국제화 주소, 도메인 리터럴은 지원하지 않습니다. |
| COMMON | credit-card | `CREDIT_CARD` | 1·3·4·50–55·6으로 시작하는 13–17자리 ASCII 숫자와 숫자 그룹 사이의 선택적 공백·하이픈. 1로 시작하는 구분자 없는 13자리 숫자는 제외합니다. Luhn 검사를 적용합니다. |
| COMMON | iban | `IBAN_CODE` | SWIFT IBAN 레지스트리에 있는 89개국의 IBAN. 연속형 또는 4자리마다 공백이나 하이픈으로 구분한 형식을 지원하며 구분자는 한 가지로 통일해야 합니다. 영문은 대소문자를 구분하지 않습니다. 국가별 IBAN 길이와 검증번호를 검사합니다. |
| KR | kr-mobile-phone | `PHONE_NUMBER` | 한국 휴대전화번호. 010 뒤 8자리의 연속형 또는 일관된 공백·하이픈 구분형이며 +82 10 국제형도 지원합니다. 다른 01X·유선전화·내선은 지원하지 않습니다. |
| KR | kr-rrn | `KR_RRN` | 한국 주민등록번호. 생년월일(YYMMDD), 세기·성별 구분 숫자(1–4)와 6자리로 구성되며 하이픈은 선택적입니다. 1900–2099년 생년월일의 달력 유효성을 검사합니다. |
| KR | kr-frn | `KR_FRN` | 한국 외국인등록번호. 생년월일(YYMMDD), 세기·성별 구분 숫자(5–8)와 6자리로 구성되며 하이픈은 선택적입니다. 1900–2099년 생년월일의 달력 유효성을 검사합니다. |
| KR | kr-brn | `KR_BRN` | 한국 사업자등록번호. 3-2-5자리 하이픈 구분형만 지원합니다. 검증번호를 검사합니다. 하이픈 없는 번호는 지원하지 않습니다. ISBN의 앞부분처럼 뒤에 하이픈과 숫자가 이어지는 번호는 탐지하지 않습니다. |
| KR | kr-driver-license | `KR_DRIVER_LICENSE` | 한국 운전면허번호. 하이픈이나 공백 한 가지로 구분한 2-2-6-2자리 형식을 지원합니다. 앞 2자리 지역 코드가 11–26 또는 28이어야 합니다. 구분자 없는 번호는 지원하지 않습니다. |
| US | us-phone | `PHONE_NUMBER` | `(212) 555-1234`, `212-555-1234`, `212.555.1234`, `212 555 1234` 같은 미국 전화번호이며 앞에 +1이나 1을 붙일 수 있습니다. 숫자만 붙여 쓴 번호는 `+12125551234`처럼 +1로 시작할 때만 탐지합니다. 911처럼 배정되지 않는 지역 번호·국번은 제외합니다. 같은 +1 국가 번호를 쓰는 캐나다 등의 번호도 탐지합니다. |
| US | us-ssn | `US_SSN` | 미국 사회보장번호(SSN). 하이픈이나 공백 한 가지로 구분한 3-2-4자리 형식을 지원합니다. 000·666·900–999로 시작하거나 가운데가 00이거나 0000으로 끝나는 번호처럼 SSA가 발급하지 않는 번호는 제외합니다. 구분자 없는 번호는 지원하지 않습니다. |
| US | us-itin | `US_ITIN` | 미국 개인 납세자 식별번호(ITIN). 하이픈이나 공백 한 가지로 구분한 3-2-4자리 형식이며 9로 시작하고 가운데 두 자리가 50–65, 70–88, 90–92, 94–99여야 합니다. 구분자 없는 번호는 지원하지 않습니다. ISBN의 앞부분처럼 뒤에 하이픈과 숫자가 이어지는 번호는 탐지하지 않습니다. |
| US | us-mbi | `US_MBI` | 미국 메디케어 수혜자 식별번호(MBI). 11자의 연속형 또는 4-3-4 하이픈 구분형이며 CMS가 자리마다 허용하는 숫자·문자인지 검사합니다. 영문은 대소문자를 구분하지 않습니다. |

내장 탐지 결과의 기본 점수는 0.85입니다. 이 점수는 휴리스틱 값이며 측정된 확률이 아닙니다.
애플리케이션 환경을 대표하는 데이터로 탐지 품질을 평가하세요.
주민번호 규칙은 생년월일을 검증하며, 뒷자리에 임의번호를 사용하는 발급 체계를
고려해 체크섬을 요구하지 않습니다([행정안전부](https://mois.go.kr/plan2020/download/2020plan.pdf)).
외국인등록번호 규칙도 같은 방식으로 생년월일만 검증하며 체크섬을 요구하지 않습니다.

`PiiRuleCatalog.Builder.builtInsWithScores(...)`에 내장 규칙 ID와 점수의 맵을 전달하면 지정한 규칙의
고정 점수를 설정할 수 있습니다. 예를 들어 Spring Bean으로 등록할 수 있습니다.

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

지정하지 않은 내장 규칙은 기본 점수를 사용합니다. 점수는 0.0 이상 1.0 이하의 유한한
값이어야 합니다. 미등록 내장 규칙 ID나 잘못된 점수는 등록 단계에서 거부합니다.
점수를 재정의해도 후보 검증은 유지되며, 애플리케이션 규칙이나 개별 패턴의 점수에는
영향을 주지 않습니다. `analysis.minimum-score`와 `analysis.provider-minimum-scores`는
탐지 이후 어떤 결과를 채택할지 결정합니다.

## Presidio 분석기

Presidio는 분석할 원문 텍스트를 설정한 Presidio 서버로 전송합니다.
클라이언트 스타터와 함께 Presidio 스타터를 추가합니다.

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

분석기를 활성화하고 서버 접속 정보를 설정합니다.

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

`analyzer-url`에는 Presidio 서버의 HTTP(S) 주소를 설정합니다. 기본값은
`http://localhost:5002`이며, 서버가 다른 주소에서 실행된다면 해당 주소로 변경하세요.
인증 정보가 필요한 경우 URL에 포함하지 말고 `headers`와 애플리케이션의 비밀값 관리
기능을 사용하세요.

구조화된 JSON을 Presidio로 분석하려면 Presidio Analyzer 2.2.361 이상을 사용하세요.
네트워크 요청을 줄이기 위해 여러 텍스트를 묶어서 전송하며, 입력이 크면 여러 요청으로
나누어 처리합니다. 각 텍스트는 독립적으로 분석합니다.

`timeout`은 Presidio 응답 본문을 모두 받을 때까지의 HTTP 요청 시간에 적용됩니다.
전송 실패, `timeout` 초과, HTTP 408/429와 5xx 응답은 `max-retries` 설정에 따라
재시도하며, 그 밖의 4xx 응답은 즉시 실패합니다.

`max-response-depth`는 Presidio 응답에 적용합니다. 애플리케이션의 값 트리나
JSON 문서에는 `processing.max-depth`를 적용합니다.
Presidio 응답이 크기나 깊이 제한을 초과하면 `ANALYZER_RESPONSE_INVALID`로 처리하고
설정된 분석기 실패 정책을 따릅니다.

Spring Boot의 상태 점검 기능을 사용하는 경우 Presidio 서비스의 상태도 함께 확인할
수 있습니다.

로컬 Docker 구성은 [samples/presidio](https://github.com/ultramancode/spring-ai-privacy-guardrails/tree/v0.6.0/samples/presidio)에
있습니다.

### Presidio 신뢰도

Presidio는 약하게 일치한 결과에 낮은 신뢰도를 줍니다. 탐지된 값 앞 다섯 단어 안에
`US_BANK_NUMBER`의 `account`처럼 해당 엔티티 유형의 문맥 단어가 있으면, 기본적으로
신뢰도에 0.35를 더하고 그래도 0.4보다 낮으면 0.4로 올립니다. 이 값과 문맥 단어는
이 라이브러리가 아니라 Presidio 서버에서 변경합니다.

| 텍스트 | `US_BANK_NUMBER` 신뢰도 |
| --- | --- |
| `My order is 48213957` | 0.05 |
| `My account is 48213957` | 0.4 |

`analysis.minimum-score`의 기본값은 `0.0`이므로 두 번호 모두 보호됩니다. 신뢰도가
낮은 Presidio 결과를 제외하려면 `PRESIDIO` 분석기의 신뢰도 하한을 설정합니다.

```yaml
spring:
  ai:
    privacy:
      analysis:
        provider-minimum-scores:
          PRESIDIO: 0.4
```

이 하한을 적용하면 위 예시에서 계좌번호만 탐지됩니다.

## OpenNLP 분석기

호환되는 OpenNLP NER 모델로 애플리케이션 JVM 내부에서 개인정보를 분석합니다.
클라이언트 스타터와 함께 OpenNLP 스타터를 추가하고 대상 언어와 엔티티에 맞는 모델 파일을 준비합니다.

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

분석기를 활성화하고 모델 파일의 위치를 설정합니다.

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

`tokenizer-model`을 지정하지 않으면 OpenNLP `SimpleTokenizer`를 사용합니다.
`entity-models`에는 각 엔티티 유형에 사용할 NER 모델 파일의 위치를 설정합니다.
사용하는 NER 모델과 토큰화 방식이 맞지 않으면 탐지 품질이 달라질 수 있으므로 실제
데이터에 맞게 검증해야 합니다.

[실행 가능한 샘플 가이드](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/v0.6.0/samples/spring-ai-demo/README.ko.md#선택적-jvm-전용-opennlp-adapter)에서
모델 준비, 설정 및 실제 연동 테스트 방법을 확인할 수 있습니다.

## ONNX 분석기

ONNX 분석기는 개체명 인식(NER) 모델을 애플리케이션 JVM 안에서 실행합니다. 서버를 따로
두지 않습니다. 이런 모델은 글을 읽고 이름, 전화번호 같은 값이 있는 부분을 표시합니다.
Hugging Face에서는 이런 모델을 Token Classification 작업으로 분류합니다. 모델 파일은 ONNX
형식이고 ONNX Runtime으로 CPU에서 실행합니다. 무엇을 얼마나 잘 찾는지는 선택한 모델이
결정합니다. 클라이언트 스타터와 함께 ONNX 스타터를 추가합니다. 이 스타터는 0.7.0부터 제공합니다.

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

한 모델의 파일 세 개를 준비합니다.

| 파일 | 역할 |
| --- | --- |
| ONNX 모델. 보통 `model.onnx` | 모델 본체 |
| `tokenizer.json` | 모델이 글을 토큰으로 나누는 방법. 토큰은 단어나 단어의 조각입니다 |
| `config.json` | 모델의 설정. 라벨 이름이 여기에 있습니다 |

파일은 Hugging Face의 모델 저장소에서 받습니다. [검증한 모델](#검증한-모델) 아래의 표에
라이브러리가 테스트하는 모델이 있습니다. 저장소에 따라 모델의 일부를 `model.onnx_data` 같은
별도 파일에 두기도 합니다. 그 파일도 ONNX 파일과 같은 위치에 둡니다.

분석기를 활성화하고 파일과 라벨을 설정합니다.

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

상대 경로는 애플리케이션의 작업 디렉터리에서 시작합니다. 애플리케이션 JAR 안에 넣은 모델은
읽을 수 없으므로 파일을 애플리케이션과 함께 따로 배포하세요.

라벨은 모델의 `config.json`에 있습니다. 파일을 열어 `id2label`을 찾으면 이런 모양입니다.

```json
"id2label": {
  "0": "O",
  "1": "B-NAME",
  "2": "I-NAME",
  "3": "B-PHONE",
  "4": "I-PHONE"
}
```

`B-NAME`과 `I-NAME`은 같은 라벨 `NAME`입니다. 모델은 글을 토큰으로 나눠 읽고, 값의 첫
토큰에 `B-`를, 이어지는 토큰에 `I-`를 붙입니다. `O`는 그 토큰이 탐지 결과가 아니라는
뜻입니다. 설정에는 접두사를 뺀 라벨을 파일에 적힌 철자 그대로 씁니다. 위 예제는 라벨이
`NAME`, `PHONE`, `RRN`, `CARD_NUMBER`, `QUANTITY`, `TIME`인 모델을 가정합니다.

분석기는 모델이 예측한 라벨을 모두 보고합니다.

- `label-mapping`은 라벨을 다른 엔티티 유형으로 보고합니다. 엔티티 유형에는
  `EMPLOYEE_ID`처럼 유효한 엔티티 라벨을 자유롭게 쓸 수 있습니다.
- 매핑하지 않은 라벨은 자기 이름을 대문자로 바꿔 보고합니다. 영문자와 숫자는 그대로 두고,
  그 사이의 다른 문자는 밑줄 하나로 씁니다. 라벨이 `first-name`이면 `FIRST_NAME`으로
  보고됩니다. 예제의 `CARD_NUMBER`처럼 이미 이 형식인 라벨은 바뀌지 않고 그대로 보고됩니다.
  영문자와 숫자가 하나도 없는 라벨은 `PII`로 보고됩니다. 이런 라벨은 `label-mapping`으로 이름을
  지정하세요.
- `labels-to-ignore`는 라벨을 결과에서 뺍니다.

라벨에 공백이나 한글 같은 문자가 있으면 `label-mapping`에 `"[이름]": PERSON`처럼 대괄호와
따옴표로 감싸서 쓰세요. 그대로 쓰면 Spring Boot가 그 문자를 지워서 매핑이 적용되지 않습니다.

모델의 `config.json`에서 라벨을 확인하세요. 예제의 수량과 시간처럼 애플리케이션에서
개인정보로 다루지 않는 라벨은 무시하도록 설정하세요.

### 모델 요구사항

분석기는 아래 형태의 토큰 분류 모델을 실행합니다. 직접 확인하지 않아도 됩니다. 맞지 않는
모델은 시작할 때 원인을 알려 주는 `IllegalArgumentException`으로 실패합니다.

| 구성 요소 | 지원 형태 |
| --- | --- |
| 입력 | 모델이 `input_ids`(토큰 번호 목록)를 입력으로 받아야 합니다. 모델에 `attention_mask`나 `token_type_ids` 입력도 있으면 분석기가 그 값도 만들어 함께 넘깁니다 |
| 출력 | 토큰마다 라벨별 점수(logits)를 내야 합니다. 출력 이름이 `logits`이거나 출력이 하나뿐이어야 합니다 |
| 라벨 | `config.json`의 `id2label` 맵. `O`, `B-NAME`, `I-NAME` 같은 BIO 라벨을 씁니다. `NAME`처럼 접두사가 없는 라벨도 됩니다. 이때는 같은 라벨이 이어지는 토큰을 한 값으로 묶습니다 |
| 토크나이저 | Hugging Face `tokenizer.json`. 분석기는 `tokenizer_config.json`을 읽지 않습니다 |

ONNX 도구가 보여 주는 형태로는 입력이 `[batch, sequence]`, 출력이 `[batch, sequence, labels]`입니다.
batch는 모델을 한 번 실행할 때 넣는 토큰 목록의 수입니다. 분석기는 긴 글을 최대 `window-size`
토큰씩 나누고 한 부분씩 모델을 실행하므로 batch는 항상 1입니다. sequence는 그 목록의 토큰
수이고 모델에 고정되어 있지 않아야 합니다. 입력 값은 INT64 또는 INT32, 출력 값은 FLOAT여야 합니다.

다음 두 가지 모델은 지원하지 않습니다.

- 입력 길이가 고정된 모델. 정해진 개수의 토큰만 받는 모델입니다. 길이를 고정하지 않고
  내보낸 ONNX 파일을 쓰세요.
- 라벨에 `B-`, `I-`가 아닌 접두사가 붙는 모델. `E-NAME`, `S-NAME` 같은 라벨이 있는 경우이고,
  이 방식을 BIOES라고 부릅니다.

라이브러리는 모델을 ONNX로 변환하지 않습니다. 모델과 함께 공개된 ONNX 파일을 쓰거나,
모델 작성자가 안내하는 도구로 내보내세요.

### 분석기 설정

`spring.ai.privacy.onnx` 아래에 설정합니다.

| 속성 | 기본값 | 설명 |
| --- | --- | --- |
| `window-size` | `512` | 모델이 한 번에 읽는 최대 토큰 수입니다. 토크나이저가 입력의 앞뒤에 붙이는 표시용 토큰(보통 2개)을 포함합니다. 모델 문서가 밝힌 입력 길이를 넘지 않게 설정하세요. `config.json`의 `max_position_embeddings`보다 크면 시작할 때 실패합니다. |
| `overlap-size` | `window-size`의 4분의 1 | `window-size`보다 긴 글은 여러 부분으로 나누어 읽습니다. 이웃한 두 부분이 함께 갖는 토큰 수입니다. `window-size`에서 표시용 토큰 수를 뺀 값보다 작아야 합니다. |
| `intra-op-threads` | `2` | 모델을 한 번 실행할 때 사용하는 CPU 스레드 수입니다. |
| `timeout` | `30s` | 글 하나를 분석하는 데 허용하는 시간입니다. 글이 길수록 분석 시간도 늘어납니다. 구조화된 JSON 문서는 한 번의 배치로 분석하는 값들이 이 시간을 함께 씁니다. 배치 하나에는 값이 최대 `processing.max-analysis-segments`개 들어갑니다. |

`window-size`보다 긴 글은 서로 겹치는 여러 부분으로 나누어 분석합니다.
서로 다른 부분의 탐지 결과가 겹치면 [탐지와 해석](#탐지와-해석)의 겹치는 범위 규칙에 따라
합칩니다. `overlap-size`는 찾으려는 값 중 가장 긴 값의 토큰 수보다 크게 설정하세요.
그래야 한 부분에 값 전체가 들어갑니다.

분석기 인스턴스 하나는 모델 호출을 한 번에 하나씩 실행하고, 기다린 시간도 `timeout`에
포함합니다. 시간은 모델 호출을 시작하기 전마다 확인합니다. 모델 호출이 남았는데 `timeout`이
지났으면 분석은 `ANALYZER_TIMEOUT`으로 실패하며 `analysis.failure-policy`에 따라 처리됩니다.
실행 중인 모델 호출은 중단하지 않으므로 분석이 `timeout`보다 늦게 끝날 수 있습니다.
그 호출이 마지막이었다면 탐지 결과를 그대로 사용합니다.

탐지 결과마다 0에서 1 사이의 점수가 붙습니다. 모델이 얼마나 확신하는지를 나타냅니다.
모델은 토큰마다 라벨의 확률을 내고, 탐지 결과의 점수는 그 결과를 이루는 토큰들의 확률을
평균한 값입니다. 점수가 낮은 결과를 빼려면 최소 점수를 설정하세요. 아래 예시는 ONNX 분석기가
찾은 결과 중 0.6보다 낮은 것을 뺍니다. `ONNX`는 스타터가 만드는 분석기의 ID입니다.

```yaml
spring:
  ai:
    privacy:
      analysis:
        provider-minimum-scores:
          ONNX: 0.6
```

어떤 언어를 알아보는지는 모델이 정합니다. 다루는 글의 언어로 학습한 모델을 고르세요.
언어 설정인 `analysis.language`는 이 분석기에 영향을 주지 않습니다. 일부 엔티티 유형만
보호하려면 `analysis.included-entity-types`에 나열하세요.

### 모델 여러 개 사용

`spring.ai.privacy.onnx` 속성으로는 모델 하나를 설정합니다. 언어마다 모델을 하나씩 쓰는
경우처럼 모델을 여러 개 쓰려면, 속성 대신 모델마다 분석기 Bean을 등록하세요.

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

분석기마다 서로 다른 `providerId`를 지정하세요. 빌더에는 속성마다 메서드가 있고, 이름은
`window-size`의 `windowSize`처럼 카멜 표기로 씁니다. 애플리케이션이 `OnnxPiiAnalyzer` Bean을
등록하면 `onnx.enabled`가 `true`여도 속성에 설정한 모델은 불러오지 않습니다. 사용할 모델을
모두 Bean으로 등록하세요.

뜻이 같은 라벨은 모든 분석기에서 같은 엔티티 유형으로 연결하세요. 그러지 않으면 두 분석기가
서로 다른 엔티티 유형으로 보고한 값은 일반 `PII` 유형이 됩니다. 모델은 학습하지 않은 언어의
글에서도 탐지 결과를 낼 수 있고, 이때 어떤 라벨이든 붙을 수 있습니다. 그 모델의 분석기 ID에
최소 점수를 설정하면 점수가 낮은 결과를 뺍니다.

분석기는 Java 힙 밖의 메모리를 사용하고, 이 메모리는 가비지 컬렉터가 해제하지 않습니다.
`destroyMethod = "close"`를 지정하면 애플리케이션이 종료될 때 해제합니다. Spring 밖에서 만든
분석기는 직접 닫거나 try-with-resources를 사용하세요.

### 검증한 모델

라이브러리는 다음 모델로 테스트합니다. 테스트는 분석기를 파이썬의 Hugging Face `transformers`
라이브러리와 비교합니다. 모델 입력 하나에 들어가는 글은 탐지 결과를 비교합니다. 그보다 긴 글은
토큰마다의 예측을 비교합니다. `transformers`는 긴 글의 여러 부분을 다른 방식으로 합치기 때문입니다.

| 모델 | 언어 | 검증에 사용한 파일 |
| --- | --- | --- |
| [`gravitee-io/bert-small-pii-detection`](https://huggingface.co/gravitee-io/bert-small-pii-detection) | 영어 | 모델 저장소의 `model.onnx` |
| [`atonlee/koelectra-ko-pii-ner`](https://huggingface.co/atonlee/koelectra-ko-pii-ner) | 한국어 | 모델 저장소의 `onnx/model.onnx` |
| [`OpenMed/OpenMed-PII-SuperClinical-Small-44M-v1`](https://huggingface.co/OpenMed/OpenMed-PII-SuperClinical-Small-44M-v1) | 영어 | OpenMed ONNX 저장소 [`OpenMed-PII-SuperClinical-Small-44M-v1-onnx-android`](https://huggingface.co/OpenMed/OpenMed-PII-SuperClinical-Small-44M-v1-onnx-android)의 `model.onnx` |

검증은 라이브러리가 모델을 올바르게 실행하는지 확인합니다. 모델의 탐지 품질은 확인하지
않습니다. 사용하기 전에 실제 데이터로 모델을 평가하고 라이선스를 확인하세요.
[모델 요구사항](#모델-요구사항)에 맞는 다른 모델도 사용할 수 있습니다. 먼저 그 모델의 기준
구현과 탐지 결과를 비교하세요. 고정한 모델 리비전과 비교 방법은
[테스트 모델 안내](https://github.com/ultramancode/spring-ai-privacy-guardrails/blob/main/scripts/onnx/README.md)를
참고하세요.

## 도구별 원문 공개

개인정보 보호가 적용된 도구에는 탐지된 값을 기본적으로 불투명 토큰(opaque token)으로 전달합니다.
불투명 토큰은 원문 값을 직접 드러내지 않는 대체 문자열입니다.
특정 도구가 원문을 받아야 한다면 `ToolDisclosurePolicy`에 해당 도구에 공개할
엔티티 유형을 지정하세요.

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

위 설정에서는 `sendEmail` 도구에만 `EMAIL_ADDRESS`의 원문을 전달합니다.
공개하도록 지정하지 않은 엔티티 유형과 `ToolDisclosurePolicy`에 등록되지 않은 도구에는
보호된 값이 그대로 전달됩니다.

원문이 필요한 도구마다 `.tool(...)`을 한 번씩 호출하고, 그 도구가 받을 엔티티 유형을 모두 적으세요.
예를 들면 `.tool("sendEmail", "EMAIL_ADDRESS", "PERSON")`입니다.

이메일 원문을 복원하려면 모델이 현재 세션에서 발급한 토큰 전체를 도구에 전달해야 합니다.
예를 들어 이메일 인자에는 “개인정보 토큰을 포함해 받은 이메일 값을 그대로 전달하세요”라고
설명할 수 있습니다. 모델이 받는 값의 예는 `PII-EMAIL_ADDRESS_1-AbCdEfGhIjKlMnOp`입니다.
여기서 `EMAIL_ADDRESS_1`은 개인정보 유형과 순번이고, 마지막 16자는 세션별 난수입니다.

Factory가 도구를 자동으로 보호하므로 원래 콜백이나 제공자를 등록합니다.
MCP 제공자는 요청마다 현재 도구 목록을 사용합니다.

```java
ChatClient chatClient = guardrailsChatClientFactory.builder(chatModel, policy)
        .defaultTools(sendEmailToolCallback, knowledgeSearchToolCallback, mcpToolCallbackProvider)
        .build();
```

`ToolDisclosurePolicy`의 도구 이름은 대소문자를 구분하며 최종
`ToolDefinition.name()`과 일치해야 합니다. 동적 provider가 도구 이름에 접두사를
추가한다면 변경된 최종 이름을 사용하세요. 와일드카드는 지원하지 않으며 `PII`를 포함해
원문 공개가 필요한 엔티티 유형은 모두 명시적으로 지정해야 합니다. 공개할 유형이
없다면 해당 도구를 `ToolDisclosurePolicy`에 등록하지 마세요.

원문 공개 허용 여부는 병합 후 확정된 엔티티 유형을 기준으로 판단합니다.
예를 들어 `PERSON`과 `ORGANIZATION`의 탐지 결과가 하나의 `PII` 구간으로 병합되면,
해당 도구에 `PERSON`과 `ORGANIZATION`을 모두 허용해도 원문은 복원되지 않습니다.
`PII`를 명시적으로 허용하면 병합된 구간 전체의 원문이 복원됩니다.

도구가 호출되기 전에 입력을 검사하고, 해당 도구에 허용된 엔티티 유형만 원문으로
복원합니다. 도구 실행 결과도 다시 검사하여 모델에 전달되기 전에 개인정보를
보호합니다.

도구가 `ToolExecutionException`으로 실패하면 예외 메시지의 개인정보도 불투명 토큰으로
바꿉니다. Spring AI는 `@Tool` 메서드가 예외를 던지거나 MCP 서버가 도구 오류를 알리면
이 예외를 만듭니다. `getCause()`는 개인정보가 있을 수 있는 원래 예외를 그대로
반환하므로, 직접 만든 `ToolExecutionExceptionProcessor`에서는 `getMessage()`를 사용하세요.

원문 공개가 허용된 도구는 실제 개인정보를 전달받을 수 있으므로 도구 구현의 예외나
로그에 개인정보가 남지 않도록 주의하세요.

Spring Security 연동을 활성화하면 원문 공개 정책을 적용하기 전에 도구 사용 권한을
확인합니다. 권한 정책은 현재 사용자의 권한에 따라 모델에 공개할 도구와 실행 가능한
도구를 결정합니다. `ToolDisclosurePolicy`는 권한 검사를 통과한 도구에 어떤 개인정보
유형의 값을 원문으로 제공할지 결정합니다. 자세한 내용은
[Spring Security 도구 권한](security.md#보장-범위)을 참고하세요.

이 기능은 Spring AI의 표준 `ToolCallback`과 `ToolCallbackProvider` 등록 경로를
대상으로 합니다. 사용자 정의 도구 실행 경로는 자동 개인정보 보호 경계에 포함되지
않으므로 별도의 보호 구성이 필요합니다. Spring Security 연동에서 사용자 정의
`ToolCallingManager`를 사용하는 방법은
[사용자 정의 ToolCallingManager](security.md#사용자-정의-toolcallingmanager)를 참고하세요.

<a id="custom-tool-disclosure-policy"></a>

### 별도 원문 공개 정책 구현

사용자 정의 공개 로직은 애플리케이션의 `GuardrailsToolDisclosurePolicy.java`에 구현합니다.
이 정책은 `sendEmail`에만 `EMAIL_ADDRESS` 원문을 허용합니다.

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

애플리케이션의 `@Configuration` 클래스에서 구현체를 빈으로 등록합니다.

```java
@Bean
ToolDisclosurePolicy toolDisclosurePolicy() {
    return new GuardrailsToolDisclosurePolicy();
}
```

클라이언트 구성에 이 빈을 주입하고 개인정보 보호 설정의 `.toolDisclosurePolicy(toolDisclosurePolicy)`에 전달합니다.
로직이 커지면 정책 클래스의 생성자로 애플리케이션 서비스를 주입할 수 있습니다.
도구별 공개 유형이 고정되어 있다면 `ToolDisclosurePolicy.builder()`를 사용하세요.

## 출력 정책과 스트리밍

최종 출력 보호는 기본적으로 비활성화되어 있습니다. 클라이언트 정책에서 활성화합니다.

```java
GuardrailsPolicy policy = GuardrailsPolicy.builder()
        .privacy(GuardrailsPolicy.Privacy.builder()
                .outputProtection().tokenize()
                .build())
        .build();
ChatClient chatClient = guardrailsChatClientFactory.builder(chatModel, policy)
        .build();
```

차단 메시지를 직접 지정하려면 `block(message)`를 사용합니다.

```java
GuardrailsPolicy.Privacy privacySettings = GuardrailsPolicy.Privacy.builder()
        .outputProtection().block("Response contains personal information.")
        .build();
```

처리 방식을 선택하면 출력 보호 설정 전체를 교체합니다. `mutate()`는 기존 설정을
유지합니다. `outputProtection().disable()`로 출력 보호 설정을 제거합니다.
모델이나 도구에서 애플리케이션으로 반환되는 개인정보에 이 정책을 적용합니다.

- `tokenize()`는 같은 요청 안에서 동일한 개인정보를 일관된 불투명 토큰으로 치환합니다.
- `redact()`는 개인정보를 `[REDACTED_PERSON]` 같은 마커로 바꿉니다. 이 마커로는 원문을
  복원할 수 없습니다.
- `block()`은 개인정보가 포함된 출력을 차단하고 기본 차단 메시지로
  `PrivacyOutputBlockedException`을 발생시킵니다. 메시지를 직접 지정하려면
  `block(message)`를 사용합니다.

`GuardrailsPolicy.OutputProtection` 설정 객체를 재사용하려면 개인정보 설정 빌더의
`outputProtection(settings)`에 직접 전달합니다.

출력 보호는 일반 모델 응답, 도구 호출 인자와 `returnDirect` 결과에 적용됩니다.

### 최종 응답 본문의 토큰 간결화

최종 응답에 `[PERSON_1]` 같은 짧은 마커를 표시하려면 출력 처리 방식을
선택하기 전에 `simplifyTokens(true)`를 설정합니다.

```java
GuardrailsPolicy policy = GuardrailsPolicy.builder()
        .privacy(privacy -> privacy
                .outputProtection().simplifyTokens(true).tokenize())
        .build();
```

기본값은 비활성화입니다. 현재 요청 세션에서 발급한 토큰을 개인정보 유형과
번호만 남긴 마커로 바꿉니다. 간결화된 마커로는 원문을 복원할 수 없습니다.

`returnDirect` 결과와 버퍼링한 스트리밍 출력을 포함한 최종 응답 본문에 적용됩니다.

### `returnDirect` 도구 흐름

`returnDirect`는 Spring AI에서 도구 실행 후 모델을 다시 호출할지 결정하는
설정입니다. `returnDirect=true`인 도구는 실행 결과를 모델에 다시 전달하지 않고
최종 응답으로 직접 반환할 수 있습니다. 개인정보 보호 기능 자체를 켜거나 끄는
설정은 아닙니다.

| `returnDirect` | 동작 | 사용 시점 |
| --- | --- | --- |
| `false` | 도구 결과를 보호한 뒤 모델에 다시 전달합니다. 모델은 결과를 바탕으로 답변을 생성하거나 다른 도구를 호출할 수 있습니다. | 모델이 도구 결과를 계속 처리해야 할 때 |
| `true` | 도구 결과를 보호한 뒤 최종 응답으로 직접 반환할 수 있습니다. | 도구 결과 자체를 최종 응답으로 사용할 때 |

한 `ChatClient`에 두 종류의 도구를 함께 등록할 수 있습니다. 한 번의 모델 응답에서
선택된 도구가 모두 `returnDirect = true`인 경우에만 Spring AI가 모델을 다시
호출하지 않고 결과를 직접 반환합니다. 그렇지 않으면 도구 결과는 모델로 다시
전달됩니다.

도구 결과 보호 단계에서 탐지한 개인정보를 먼저 불투명 토큰으로 치환합니다.
최종 출력 보호를 설정하지 않고 `returnDirect` 결과를 직접 반환할 때는 이 토큰을
그대로 전달합니다. 최종 출력 보호를 설정하면 선택한 `TOKENIZE`, `REDACT` 또는
`BLOCK` 처리를 최종 결과에 적용합니다.

### 최종 모델 출력 보호

출력 보호 설정은 모델이 생성한 최종 응답에 출력 정책을 적용할지를 결정합니다.
이 설정을 비활성화해도 입력, 모델 호출 경계와 도구 결과에 대한 개인정보 보호는 계속
적용됩니다.

| 출력 보호 | 최종 모델 출력의 개인정보 분석 | 전달 방식 |
| --- | --- | --- |
| 미설정 | 하지 않음 | 최종 모델 출력을 별도로 검사하지 않습니다. 스트리밍 호출에서는 모델이 생성하는 텍스트를 실시간으로 전달할 수 있습니다. 다른 개인정보 보호 경계는 계속 적용되며, `returnDirect` 결과의 개인정보도 불투명 토큰으로 바뀝니다. |
| 설정 | 적용 | 완성된 응답을 검사한 뒤 `TOKENIZE`, `REDACT` 또는 `BLOCK` 정책을 적용하여 전달합니다. |

콘텐츠 검사는 정책의 `inspection.finalOutputInspectionEnabled(...)`에서 별도로 설정합니다.
규칙이나 검사 모델을 사용하는 방법은 [최종 출력 검사](inspection.md#선택적-최종-출력-검사)를 참고하세요.

출력 보호가 활성화되어도 Spring AI의 스트리밍 API를 사용할 수 있지만, 개인정보를
검사하기 위해 완성된 응답을 먼저 버퍼링합니다. 따라서 모델 응답이 생성되는 즉시
전달되는 실시간 스트리밍은 사용할 수 없습니다. 실시간 스트리밍이 반드시 필요하다면
최종 출력 보호를 비활성화하고 최종 모델 출력의 개인정보 보호를 애플리케이션에서
처리해야 합니다.

### 추론 텍스트 보호

출력 보호를 활성화하면 응답 본문뿐 아니라, 아래에 명시된 추론 텍스트에도 같은 보호
정책을 적용합니다.

**보호 대상 필드**

- `DeepSeekAssistantMessage.getReasoningContent()`가 반환하는 텍스트
- 메시지(`AssistantMessage`)와 생성 결과(`Generation`) 메타데이터의 최상위
  `reasoningContent`, `thinking` 필드에 담긴 문자열

다른 이름의 메타데이터 필드나 중첩된 값은 자동으로 검사하지 않습니다.

## 입력·응답 처리 제한

클라이언트 정책의 `privacy.responseLimits(...)`에 `PrivacyResponseInspectionLimits`를 지정합니다.
기본값은 스트림 1,024프레임, 텍스트 1,000,000자, 미디어 16,777,216바이트,
프레임 간 대기 시간 60초입니다. 최종 출력 보호를 꺼도 도구 호출 과정의 중간 응답에는
이 한도를 적용합니다. 출력 보호를 켜면 최종 응답에도 텍스트와 미디어 한도를 적용합니다.
미디어 한도는 데이터 크기만 확인하며 이미지나 오디오 내용에서 개인정보를 탐지하지는 않습니다.
`URL`, `URI`, URL 문자열로 전달된 원격 미디어는 주소 텍스트만 한도에 포함합니다.

`processing.*`는 개인정보를 분석하거나 변환할 때 적용하는 제한입니다.
최종 출력 보호가 비활성화되어 있어도 적용되며, 각 설정에는 양의 정수를 지정합니다.

문자열 길이는 Java `String.length()` 기준인 UTF-16 코드 단위로 계산합니다.
JSON의 출력 길이에는 JSON 구문과 이스케이프 문자도 포함합니다. 값 트리의 출력 길이는
결과에 포함된 문자열 값과 맵 키의 길이를 합산합니다.

JSON에서 추출한 텍스트는 최대 `processing.max-analysis-segments`개씩 묶어
분석합니다.

처리 제한을 초과하면 `ALLOW_PARTIAL`이나 fallback 정책과 관계없이
`PAYLOAD_LIMIT_EXCEEDED`로 작업을 중단합니다.

## `core` 모듈 직접 사용

이 절은 Spring AI 스타터를 통한 일반적인 사용이 아니라 `core` 모듈의
`PrivacyService` 메서드를 직접 호출하는 경우에만 해당합니다. 스타터를 사용하는
경우에는 아래의 세션이나 값 구조를 직접 관리할 필요가 없습니다.

`PrivacyService`를 직접 사용하는 경우에는 먼저 `PrivacySession`을 엽니다.
`session.handle()`은 사용할 세션을 지정하는 값으로, 개인정보 분석·토큰화·원문 복원 메서드에
전달합니다. 아래는 탐지된 개인정보를 불투명 토큰으로 바꾼 뒤, 애플리케이션이 공개를 허용한
이메일 주소(`EMAIL_ADDRESS`)만 같은 세션에서 복원하는 예시입니다.

```java
try (PrivacySession session = privacyService.openSession()) {
    PiiTokenizationResult result = privacyService.analyzeAndTokenize(
            session.handle(), sourceText);
    String protectedText = result.tokenizedText();

    String disclosedText = privacyService.detokenize(
            session.handle(), protectedText, Set.of("EMAIL_ADDRESS"));
}
```

`detokenize(...)`의 세 번째 인자에 지정한 유형만 원문으로 복원되고, 다른 유형의
불투명 토큰은 유지됩니다. 공개할 유형은 애플리케이션의 정책에 따라 지정하세요.
try 블록을 벗어나 세션이 닫히면 그 세션의 불투명 토큰을 원문으로 복원할 수 없습니다.
존재하지 않거나 이미 종료된 세션의 `handle`을 전달하면 오류가 발생합니다.

`tokenizeValueTree()`와 `detokenizeValueTree()` 메서드는 JSON과 호환되는 `Map`과 `List`
구조를 처리합니다. 값으로는 `null`, 불리언, 문자열과 `Byte`, `Short`, `Integer`,
`Long`, `BigInteger`, `BigDecimal`, 유한한 `Float`·`Double` 값을 사용할 수
있으며, `Map`의 키는 문자열이어야 합니다.

이 메서드들은 입력 객체를 직접 수정하지 않고 변환된 새로운 `Map`과 `List`를
반환합니다. 지원하지 않는 값이나 문자열이 아닌 `Map` 키, 순환 참조가 있으면
`TRANSFORMATION_CONFLICT`가 발생하며, 처리 가능한 크기 제한을 초과하면
`PAYLOAD_LIMIT_EXCEEDED`가 발생합니다.

일반 Java 객체나 Jackson `JsonNode`를 이 두 메서드에 직접 전달할 수는 없습니다.
직접 사용하는 경우에는 먼저 지원되는 `Map`/`List` 구조로 변환해야 합니다.

## 테스트 지원

`spring-ai-privacy-guardrails-test`는 JUnit 같은 자동화 테스트에서 사용하는 유틸리티
모듈입니다. 모델에 개인정보 원문이 전달됐는지, 도구가 허용된 원문을 받았는지,
요청이 끝난 뒤 개인정보 보호 세션이 정리됐는지 테스트 코드로 검증할 수 있습니다.

```gradle
dependencies {
    testImplementation "io.github.ultramancode:spring-ai-privacy-guardrails-test:0.6.0"
}
```

테스트에서는 이 모듈이 제공하는 `PrivacyTestProbe`로 모델과 도구에 전달되는 값을
기록합니다. 요청 실행 후 `PrivacyTestAssertions.assertThatPrivacy(...)`로 그 기록을
검증합니다.

아래는 JUnit 테스트 메서드 예시입니다. 이름(`PERSON`)과 이메일(`EMAIL_ADDRESS`)을
탐지하도록 분석기를 구성하고, `PrivacyService`와
`GuardrailsChatClientFactory guardrailsChatClientFactory`를 테스트에 주입합니다.
예제에서 `customerLookup`에 `PERSON`의 원문 공개를 허용하고,
개인정보 처리 후 도구에 전달된 값을 기록합니다.

예시에서 사용하는 값과 객체의 의미는 다음과 같습니다.

| 값 또는 변수 | 테스트 코드에서 준비할 내용 |
| --- | --- |
| `testModel` | 첫 응답에서 `customerLookup` 도구를 요청하고, 도구 실행 후 최종 응답을 반환하도록 준비한 `ChatModel`입니다. 테스트용 구현이나 mock을 사용할 수 있습니다. |
| `customerLookup` | 호출 시 전달되는 값을 확인할 원본 `ToolCallback`입니다. 테스트용 도구를 만들거나, 검증하려는 애플리케이션의 도구 콜백을 사용합니다. |
| `"Alice"`, `"alice@example.com"` | 개인정보 탐지와 전달 여부를 확인하기 위한 예제 이름과 이메일입니다. 테스트 입력과 검증 메서드에 사용할 값을 맞춰 지정하세요. |

이 테스트에서 `testModel`이 만드는 도구 호출 인자에는 모델 입력에서 받은 `PERSON`
불투명 토큰을 사용하세요. 그러면 불투명 토큰이 도구에 전달되기 전에 `"Alice"`로 복원되는지
확인할 수 있습니다.

모델 입력에서 그 토큰을 찾으려면 `OpaquePiiTokenFormat.patternForEntityType("PERSON")`을
사용합니다. 본문에서 한 엔티티 타입의 불투명 토큰과 일치하는 `Pattern`을 반환합니다.
`OpaquePiiTokenFormat.pattern()`은 모든 엔티티 타입의 불투명 토큰을 찾는 `Pattern`을 반환합니다.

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

`wrapModel(...)`은 모델이 실제로 받은 요청을 기록합니다.
`wrapTool(...)`은 도구에 전달된 입력값과 도구의 반환값을 기록합니다.
개인정보 보호는 `GuardrailsChatClientFactory`에 전달한 정책에 따라 적용됩니다.

외부 LLM 연결 없이도 테스트용 `ChatModel`로 개인정보 보호 동작을 검증할 수 있습니다.

이 예제는 대표적인 검증 메서드를 보여줍니다. 전체 테스트 유틸리티와 검증 메서드는
각 클래스의 Javadoc과 IDE 자동완성에서 확인할 수 있습니다.

`PrivacyTestProbe`에는 테스트 원문이 기록될 수 있으므로 테스트 환경에서만
사용하세요. 위 예제처럼 try-with-resources로 사용하면 종료 시 기록이 정리됩니다.
테스트 도중 기록만 초기화하려면 `clear()`를 사용할 수 있습니다.

## 개인정보 보호 런타임 관측

실제 실행 기록과 Observer 사용법은 [런타임 관측](observability.md)을 참고하세요.

애플리케이션은 선택적으로 `PrivacyEnforcementObserver` 타입의 Spring 빈을 하나 등록해
스타터가 관리하는 개인정보 보호 경계의 처리 결과를 받을 수 있습니다.

```java
@Bean
PrivacyEnforcementObserver privacyEnforcementObserver() {
    return event -> privacyMetrics.record(event.boundary(), event.outcome());
}
```

`privacyMetrics.record(...)`는 애플리케이션의 메트릭 기록 코드를 나타내는 예시입니다.
사용하는 모니터링 도구에 맞는 코드로 바꾸세요.

라이브러리는 개인정보 보호 처리가 끝나면 등록된 옵저버에 이벤트를 전달합니다.
`boundary()`는 이벤트가 발생한 지점을, `outcome()`은 해당 지점의 처리 결과를
나타냅니다. 따라서 요청 하나에서 여러 이벤트가 발생할 수 있습니다. 요청이 특정
경계를 지나지 않으면 해당 경계의 이벤트는 전달되지 않습니다. 출력 정책에 따른
차단은 `BLOCKED`로 알리지만, 그 밖의 처리 실패를 알리는 이벤트는 제공하지 않습니다.

`PrivacyEnforcementEvent`에는 의도적으로 `boundary()`와 `outcome()`만 포함됩니다.
개인정보 원문, 불투명 토큰, 엔티티 유형, 페이로드, 도구 이름, 요청 식별자와
상관관계 데이터는 전달하지 않습니다.

| 경계 (`boundary`) | 이벤트 발생 시점 | 결과 (`outcome`)와 의미 |
| --- | --- | --- |
| `MODEL` | 모델에 전달할 요청의 보호 처리가 완료된 뒤 | `PROTECTED` — 모델 요청 보호가 완료됨 |
| `TOOL_INPUT` | 도구 입력 처리가 완료된 뒤 | `DISCLOSED` — 정책에 따라 개인정보 원문을 하나 이상 복원함<br>`PROTECTED` — 도구에 전달하기 위해 복원된 개인정보 원문이 없음 |
| `TOOL_RESULT` | 도구 결과의 보호 처리가 완료된 뒤 | `PROTECTED` — 도구 결과 보호가 완료됨 |
| `APPLICATION_OUTPUT` | 최종 응답에 출력 보호를 적용할 때 | `PROTECTED` — 출력 보호가 완료되어 응답을 반환할 수 있음<br>`BLOCKED` — `BLOCK` 정책이 개인정보를 탐지해 응답 대신 차단 예외를 발생시킴 |

`PROTECTED`는 해당 경계의 보호 처리가 정상적으로 완료됐다는 뜻입니다. 개인정보가
있었는지 또는 실제 내용이 변경됐는지는 나타내지 않습니다. `TOOL_INPUT`에서
`PROTECTED`는 도구에 전달하기 위해 복원된 개인정보 원문이 없다는 뜻입니다.

스트리밍 애플리케이션 출력은 버퍼링된 전체 응답의 보호 처리가 끝난 뒤 이벤트를
한 번만 전달합니다. 옵저버 콜백은 여러 요청에서 동시에 실행될 수 있습니다. 스트리밍
출력에서는 Reactor가 응답 스트림을 처리하는 스레드에서 콜백을 실행할 수 있으므로,
요청을 처음 처리한 스레드와 같다고 가정하면 안 됩니다.

로그 기록이나 메트릭 갱신처럼 짧은 작업은 콜백에서 바로 수행해도 됩니다. 네트워크나
데이터베이스 I/O가 필요하면 작업을 별도 큐에 넣고 콜백은 즉시 반환하는 방식을
권장합니다. 옵저버 콜백에서 발생한 비치명적 오류는 경고 로그로 남으며 개인정보 보호
처리에는 영향을 주지 않습니다.

ChatClient Spring Boot 스타터는 `PrivacyEnforcementObserver` 빈을 Factory에 연결합니다.
Spring Boot 없이 구성할 때는
`GuardrailsChatClientFactory.builder().privacyObserver(privacyObserver)`로 지정하세요.
Factory가 모델 요청과 도구의 개인정보 보호 처리에 옵저버를 연결합니다.
최종 출력 보호를 활성화하면 출력 처리 결과도 받습니다.

개인정보 보호를 직접 조립할 때는 `PrivacyChatClientConfigurer`와
`PrivacyToolCallbackFactory`에 옵저버를 각각 지정하세요.

## 저장 데이터와 진단 정보

이 라이브러리는 모델에 전달되는 메모리와 검색 문서의 개인정보를 보호하지만, 이미
저장된 데이터 자체를 찾아서 수정하지는 않습니다. `ChatMemory`, 벡터 저장소,
데이터베이스, 로그와 추적 정보 등에 저장된 개인정보는 애플리케이션에서 별도로
보호해야 합니다.

[추론 텍스트 보호](#추론-텍스트-보호)에 명시한 필드 외의 응답 메타데이터와 비텍스트
미디어는 자동으로 보호하지 않습니다.

`PiiAnalyzerFailureObserver`에는 개인정보나 상세 예외 내용 대신 분석기 ID, 실패
코드, 처리 단계와 시도 횟수처럼 정제된 실패 정보만 전달됩니다. 분석기나 원문 공개가
허용된 도구의 상세 진단 정보에는 개인정보가 포함될 수 있으므로, 애플리케이션의
안전한 로그 또는 모니터링 시스템에서 관리하세요.

### 개인정보 보호 오류 처리

`PrivacyGuardrailException`은 이 라이브러리의 개인정보 보호 처리 과정에서 발생한
오류를 나타냅니다. `code()`로 오류 유형을, `phase()`로 오류가 발생한 처리 단계를
확인할 수 있습니다.

`PrivacyFailureCode`는 이 라이브러리에서 발생한 오류에만 사용합니다. 모델 제공자나
애플리케이션 도구 자체에서 발생한 예외는 기존 예외를 그대로 전달합니다.

사용 가능한 오류 유형과 자세한 의미는 `PrivacyFailureCode`의 Javadoc에서 확인할 수
있습니다.

| `phase()` | 의미 |
| --- | --- |
| `ANALYSIS` | 개인정보 탐지 및 분석 |
| `TOKENIZATION` | 개인정보 토큰화 |
| `TOKEN_SIMPLIFICATION` | 세션에서 발급한 개인정보 토큰을 유형과 인덱스만 남긴 표기로 간결화 |
| `REDACTION` | 개인정보를 마스킹 |
| `DETOKENIZATION` | 허용된 원문 복원 |
| `SESSION` | 개인정보 보호 세션 처리 |
| `OUTPUT_POLICY` | 최종 출력 정책 적용 |
| `TOOL_INPUT` | 도구 입력 검사 및 원문 공개 |
| `TOOL_EXECUTION` | 도구 실행 경계 검사 |
| `TOOL_OUTPUT` | 도구 실행 결과 보호 |
