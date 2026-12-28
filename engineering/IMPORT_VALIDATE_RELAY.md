# Import 검증 접수 중계

[ADR-099 정책](../docs/trading-review/import/TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md)과 Go의 내부 검증 계약에 맞춰 공개
`POST /trading-import-sessions/{importSessionId}/validation`을 Go의 내부
`POST /internal/trading-review/v1/import-sessions/{importSessionId}/validation`에 연결한다.
[Member 권위](IMPORT_VALIDATE_MEMBER_AUTHORITY.md)는 선행 변경이며, 구조는 Session을 돌려주는 Create·Upload·Get 중계
(`ImportSessionRelayCall`·`OwnerQueryHttpTransport`·`OwnerResponseFraming`·`ImportSessionProjectionValidator`)를 따른다.
Raw-only 삭제 계열(`SubtreeDelete*`)은 receipt 모양이 삭제 전용이라 쓰지 않았다.

## 선택과 권한

- Core의 `trading-review.import-validate-proxy.enabled` 기본값은 `false`다. `trading-review.<operation>-proxy.enabled` 이름 계열
  (`import-create-proxy`, `import-artifact-upload-proxy`, `import-artifact-delete-proxy`)과 Go의 `importValidateEnabled`, 위임 profile
  `IMPORT_VALIDATE`를 맞춘 것이다.
- 선택하려면 owner-query runtime(`trading-review.owner-query-runtime.enabled`), TLS(`server.ssl.enabled`), 보호된 snapshot이 필요하다.
  runtime이 꺼진 채 선택하거나 TLS가 없으면 부팅이 거절된다. 선택 여부와 Bean·컨트롤러·필터 구성이 어긋나면
  (`ProxyImportValidateUseCase`·`ImportValidateProxyController`·`ImportValidateProxyHeadersFilter`가 각각 정확히 1개, 미선택이면 0개,
  선택 시 `LegacyTradingImportValidateController` 0개) 부팅이 거절된다.
- 다른 operation의 설정(metadata, ReadAllowed, Create, Upload, 삭제 등)으로 이 중계가 선택되지 않고 반대도 같다. 위임은
  `IssueImportValidateDelegationService` 전용 발급만 쓴다(`aud=refinvest:trading-review:import:v1`,
  `scope=trading-review:import:validate`).
- **Worker 조건(미확정)**: Raw-only 삭제와 달리 이 중계는 Core Worker 설정을 부팅 조건으로 강제하지 않는다. 근거가 없어 요구도 금지도 정하지 않았다.
  - Core의 `TradingNormalizationDispatchScheduler`(`refinvest.compute.enabled`와
    [정규화만 끄는 설정](../operations/NORMALIZATION_CUTOVER.md#core-scheduler-switch))는 Run의 dispatch·poll·결과 수신·ACK를 맡고,
    [정규화 cutover](../operations/NORMALIZATION_CUTOVER.md)는 PAUSE 동안에도 이 설정을 `true`로 유지하라고 한다.
  - Go에는 Normalization Worker와 결과 발행이 아직 없고, ADR-099는 그 준비 전에 이 route를 활성화하지 말라고 한다(Session이 `VALIDATING`에 머문다).
  - Go가 접수한 Run을 Core scheduler가 읽어 처리할 수 있는지는 확인되지 않았다(Go 문서의 "Core의 Run 복원 규칙이 읽을 수 있다"는 미확인).
  - Kotlin과 Go 접수는 같은 pause gate와 잠금 순서(Account→Book→Session)를 쓴다. Core `/retry`는 Retry 채택 전까지 Kotlin 접수다.
  - 따라서 이 설정을 운영에서 켜는 판단은 위 항목이 확정된 뒤의 별도 작업이다. 이 변경은 어떤 Worker 설정 값도 바꾸지 않는다.
- 일부 Core 인스턴스만 선택한 혼합 배포는 부팅에서 막을 수 없다. 운영 조건으로 남긴다.

## 중계

- 선택되면 컨트롤러는 `ProxyImportValidateUseCase`만 쓴다. `ValidateTradingImportSessionUseCase`는 호출하지 않고 Go 실패를 Kotlin 접수로 fallback하지 않는다.
  미선택이면 기존 `LegacyTradingImportValidateController`(기존 동작을 옮긴 것)가 그대로 처리한다.
- 인증·CSRF 필터 이후 `Idempotency-Key`가 하나(`[A-Za-z0-9._~-]{1,128}`, 원문 유지)이고 query·Content-Encoding·trailer가 없는 요청만 받는다.
  `ImportValidateProxyHeadersFilter`가 인증·CSRF 실패 응답에도 `Cache-Control: no-store`를 붙인다.
- 요청 예산과 위임 만료 중 짧은 쪽 안에서 HTTPS POST를 **한 번**만 보낸다. 예산이 0 이하이면 호출 없이 `504 REQUEST_DEADLINE_EXCEEDED`다.
  자동 재전송은 없다(JDK `jdk.httpclient.enableAllMethodRetry` 거부, body publisher 1회 구독). 위임 발급 실패는 Go를 호출하지 않고 `502`다.
  Outbound 대기 중 DB Tx·lock은 없다(Service에 `@Transactional` 없음).
- `Idempotency-Key`는 그대로 Go에 전달하고 Core는 키로 판단하지 않는다. 같은 키·입력의 재시도는 Go가 판단한다.
- **경로 ID**: 기존 공개 OpenAPI(`canonical-positive-int64-path`, `^[1-9][0-9]{0,18}$`)와 Create·Get·Upload 중계처럼 canonical 양의 십진수만 받는다.
  그 밖의 표기(`007`, `+7`, `0x7`, 0, 음수)는 `400 REQUEST_INVALID`다.

### body 의미와 기존 Kotlin 해석의 차이

| 입력 | 미선택(Kotlin 접수) | 선택(중계) |
|---|---|---|
| `{}` | 현재 버전 고정 | 원문 그대로 Go에 전달(현재 버전 고정) |
| `{"targetVersionSet":{...}}` | 객체의 `toString()`을 요청 버전으로 사용 | 원문 그대로 전달, Go가 canonical화·검증 |
| `{"targetVersionSet":null}` | 지정 없음 | 원문 그대로 전달(지정 없음) |
| `targetVersionSet`이 객체·null이 아님 | 허용(문자열화) | `400 REQUEST_INVALID` |
| 그 밖의 필드 | 필드가 `targetVersionSet` 하나뿐이면 허용 | `400 REQUEST_INVALID`(Go와 동일) |
| 중복 key(중첩 포함) | Jackson 기본 동작 | `400 REQUEST_INVALID` |
| 64 KiB 초과·빈 body·잘못된 UTF-8 | 제한 없음 | `400 REQUEST_INVALID` |
| Content-Type | 폭넓은 JSON 해석 | 하나의 `application/json`(선택적 `charset=utf-8`)만 |
| 경로 ID | Spring `Long` 변환(`007`·`+7`·`0x7` 허용) | canonical만 |

body는 검증만 하고 **원문 바이트를 그대로** 보낸다. canonical화·실수·깊이·정수 규칙은 Go의 `CanonicalText`가 다시 판단하며(중복 key, 실수, 깊이 16 초과 등은 Go의 `400 REQUEST_INVALID`),
Core는 이 규칙을 복제해 결과를 바꾸지 않는다.

## 응답·오류 변환

| Go 응답 | 공개 결과 |
|---|---|
| `202` + 현재 Session(`Cache-Control: no-store`, 경로 ID와 같은 Session) | 상태·본문 원문을 `no-store`로 전달. 최초 접수와 replay를 구분하지 않으며 replay의 이미 종료된 상태(ACCEPTED·REJECTED·PROCESSING_FAILED, Raw 삭제 슬롯 포함)도 정상 |
| `400 REQUEST_INVALID`·`IDEMPOTENCY_KEY_INVALID`, `404 RESOURCE_NOT_FOUND`, `409 IDEMPOTENCY_PAYLOAD_CONFLICT`·`RESOURCE_STATE_CONFLICT`·`ARTIFACT_ROLE_CONFLICT`, `410 RESOURCE_DELETED`·`SOURCE_ARTIFACT_DELETED`·`SOURCE_ARTIFACT_EXPIRED`, `422 MISSING_REQUIRED_ARTIFACT`·`VERSION_UNAVAILABLE`, `500 INTERNAL_ERROR`, `403 MEMBER_ACCESS_DENIED` | 원문 전달, `retryable:false` |
| `409 CONCURRENT_MODIFICATION` | 원문 전달, `retryable:true`(이 코드에서만 409의 retryable 허용) |
| `503 AUTHORITY_UNAVAILABLE`·`TRADING_REVIEW_UNAVAILABLE`, `504 REQUEST_DEADLINE_EXCEEDED` | 원문 전달, `retryable:true` |
| `503 VALIDATE_IMPORT_SESSION_OUTCOME_UNKNOWN` | 원문 전달(`retryable:true`, 메시지 `검증 접수 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.`). 호출자가 같은 키·입력으로 확인하며 Core가 다시 쓰지 않는다 |
| 내부 `401`(`SERVICE_AUTHENTICATION_FAILED`·`USER_DELEGATION_INVALID`), `403 CALLER_NOT_ALLOWED` | `502 UPSTREAM_SERVICE_ERROR` |
| 표에 없는 status·코드, 다른 operation의 outcome code, 바뀐 메시지, 맞지 않는 `retryable`, 잘못된 Session 모양·타 Session ID, `no-store`·Content-Type·Content-Encoding 위반, 크기 초과 | `502 UPSTREAM_SERVICE_ERROR` |
| 연결 종료·TLS·응답 유실 | `502`. 요청은 정확히 한 번만 나가며 재전송하지 않는다 |
| 예산 초과 | `504 REQUEST_DEADLINE_EXCEEDED` |

`retryable`은 `503`·`504`와 `CONCURRENT_MODIFICATION`에서만 `true`여야 하며 어긋나면 `502`다. 공개 오류는 `code/message/traceId/retryable` 네 필드다.
공유 `ImportSessionProjectionValidator`가 Session의 상태·모양을 검증하므로 정상 replay가 `502`가 되지 않는다.

## 검증

### 검증 결과

(PR 본문과 보고에 실행 결과를 기록한다. 아래는 이 변경이 추가·수정한 테스트다.)

- Decoder(`ImportValidateResponseDecoderTest`): 202의 Session 상태별 모양과 경로 ID 일치, 잘못된 본문, 위 오류 표의 모든 행과 `retryable`, 잘못된 retryable 거부,
  내부 `401`·`403 CALLER_NOT_ALLOWED`·표 밖 코드·타 operation 코드·바뀐 메시지·타 trace의 `502`.
- HTTP client(TLS fixture, `ImportValidateHttpClientTest`): 호출당 POST 1회, body 바이트·`Idempotency-Key`·위임 header·trace, replay·오류 원문 보존,
  숨은 실패와 header 위반, 응답 유실 시 정확히 1회, 잘못된 요청(경로 ID·body 크기 2..65536·키)이 네트워크에 닿지 않음, 위임 실패.
- Service(`ProxyImportValidateServiceTest`): 예산 계산(요청 예산·위임 만료 중 짧은 쪽), 예산 0 이하의 504, signer 실패의 502와 Gateway 미호출, Gateway 정확히 1회.
- MVC(`ImportValidateProxyControllerTest`): 선택 시 202·`no-store`·키 보존과 Kotlin 접수 차단, 잘못된 ID·키·body·query의 `400`, 오류 종류별 공개 오류 네 필드.
  미선택(`TradingImportControllerTest`): 기존 Kotlin 접수와 body 규칙 유지.
- Boot(`OwnerQueryBootTest`)·구조(`TradingApplicationStructureTest`): 독립 선택, runtime·TLS 필수, 선택 시 JWT·쿠키·CSRF 뒤 실패해도 Kotlin fallback 없음(`502`),
  트랜잭션 없는 relay 구조.

## 남은 일

- 미확정: 위 Worker 조건(Core scheduler가 Go 접수 Run을 소비하는지, Go Worker·결과 발행, Retry 채택), `refinvest.compute.enabled`의 취급,
  Context 후보가 정하지 않은 RetryPolicy 운영 값·grant 갱신 기한 해석. 이 변경은 이 값들을 정하지 않았다.
- Go 격리 fixture의 caller 행(`auth_authority_callers`) 정렬은 [Member 권위](IMPORT_VALIDATE_MEMBER_AUTHORITY.md)의 후속 그대로다.
- Auth DDL의 운영 적용·Go runtime role 부여·운영 설정 적용은 이 변경이 하지 않았다. 서비스 간 E2E(integration 저장소)도 하지 않았다.
- 전환 전 `RECEIVED` Session의 처리, 보존·만료 정책, 혼합 인스턴스 배포 일관성은 운영 인계에서 정한다.
- 공개 OpenAPI의 `x-go-proxy-enabled`는 context 정본이 소유하며 이 변경에서 바꾸지 않았다.
