# ImportSession 재시도 접수 정책

**ADR-110 채택(2026-12-29).** 공개 `POST /trading-import-sessions/{importSessionId}/retry`(`retryTradingImportSession`)를 Core가 Go로
위임할 때의 권한·재시도 대상·재호출·응답을 정한다. 공개·내부 OpenAPI와 Member Authority에 반영했으며 Core·Go 구현, 실제 수용은 후속이다.

[ADR-099](TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md)는 검증 접수만 정하고 Writer 전환 전에 Retry를 채택·구현하도록 남겼다.
이 정책은 ADR-099의 구조를 따르고 다른 점만 새로 정한다. ADR-064~067의 실행·입력 identity·결과 계약, ADR-084·085의 pin과
ADR-104의 결과 쌍은 바꾸지 않는다. ImportSession을 다시 분석하는 재처리(ADR-062)와 Worker의 자동 재시도는 범위가 아니다.

## 채택한 결정

| # | 결정 | 택하지 않은 안 |
|---|---|---|
| 1 | 저장된 `failure.retryable`이 `true`인 실패만 사용자가 재시도한다. 현재는 `TEMPORARY_DEPENDENCY_FAILURE` 하나다. | raw가 남은 모든 `PROCESSING_FAILED`를 허용한다. 원인이 그대로면 같은 실패를 되풀이한다. |
| 2 | 이미 진행 중일 때 온 새 key는 새 Run 없이 현재 Session을 `202`로 받고 기록된다. ADR-099와 같다. | Core처럼 `409 RESOURCE_STATE_CONFLICT`. 두 번 누른 사용자가 오류를 본다. |
| 3 | raw 만료를 먼저 판단해 정리 전후 모두 `410 SOURCE_ARTIFACT_EXPIRED`다. | ADR-099처럼 slot 상태를 먼저 본다. 같은 만료가 정리 전후로 `EXPIRED`와 `DELETED`로 갈린다. |
| 4 | 새 Run의 RetryPolicy·결과 전달 정책은 재시도 접수 시점의 Go 배포 설정이다. | 이전 Run의 값을 복사한다. 설정이 원인인 실패를 고칠 수 없다. |
| 5 | 조회의 `failure.retryable`은 실패 시점의 값이다. 공개 schema의 설명을 그렇게 고쳤다. | 조회할 때마다 raw 상태로 다시 계산한다. 단건·목록 조회 계약도 함께 바뀐다. |

## 위임과 현재 권한

[ADR-099의 위임과 현재 권한](TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md#위임과-현재-권한)을 그대로 적용하고 다음만 다르다.

| 항목 | 값 |
|---|---|
| 내부 operation | `retryOwnerTradingImportSession` · `POST /internal/trading-review/v1/import-sessions/{sessionId}/retry` |
| audience · scope | `refinvest:trading-review:import:v1` · `trading-review:import:retry` |
| Go ingress와 Core Member Authority | 각각 명시 허용, 기본 거부. 다른 Import operation의 허용을 상속하지 않는다. |
| Core Auth 이름 후보 | caller 권한 `import_retry_allowed`, Member 잠금 함수 `lock_trading_import_retry_member` |
| Go 설정 key 후보 | `callers[].retryImportAllowed` |

내부 OpenAPI 초안의 `trading-review:import:admit`은 Validate와 Retry를 묶은 이름이었다. Validate가 전용 scope로 갈라졌으므로
Retry도 전용 scope를 쓴다. 위 표의 "후보"는 Core Auth와 Go 설정의 내부 이름이라 wire에 드러나지 않으며 구현 때 확정한다.
이름은 [Validate 후보](drafts/TRADING_REVIEW_IMPORT_VALIDATE_WIRE_DRAFT.md#이름-결정과-규칙-대조)의 규칙을 따르고 함수의 반환 의미도 같다.

## 요청과 재호출

입력은 canonical 양수 int64 Session ID와 단일 `Idempotency-Key`뿐이다. query와 body는 없으며 있으면 `400 REQUEST_INVALID`다.
버전, 시간대, 파일을 바꾸는 입력은 받지 않는다. 바꾸려면 새 Session을 만든다.

멱등 namespace는 owner + `retryTradingImportSession` + `Idempotency-Key`다. fingerprint는 기존 Core 형식을 유지하며 parts는
Session ID, 빈 문자열, `retry`다. Core에서 접수한 key도 Go에서 같은 요청으로 판별된다.

처리 순서는 인증·권위 → owner·현재 Guard → key claim → Session 상태 → raw → `failure.retryable` → 원 pin이다.

| 상황 | 결과 |
|---|---|
| 같은 key·같은 Session | 원 접수의 현재 Session. 새 Run이 다시 실패했어도 또 실행하지 않는다. |
| 같은 key·다른 Session | `409 IDEMPOTENCY_PAYLOAD_CONFLICT` |
| 새 key, `PROCESSING_FAILED` | 아래 접수 조건을 확인하고 새 Run을 접수한다. |
| 새 key, `VALIDATING`이며 active Run 일치 | key를 같은 Session에 완료 mapping으로 남기고 현재 Session을 반환한다. 새 Run은 없다. |
| 새 key, `VALIDATING`이지만 active Run 불일치 | `409 RESOURCE_STATE_CONFLICT` |
| 새 key, `RECEIVED`·`ACCEPTED`·`REJECTED` | `409 RESOURCE_STATE_CONFLICT` |

- 같은 key의 재호출에는 raw 만료, `failure.retryable`, 버전 실행 가능성을 다시 적용하지 않는다. owner·부모·삭제 Guard는 적용한다.
- 화면은 사용자가 재시도를 누를 때마다 새 key를 만들고, 응답을 받지 못한 요청을 다시 보낼 때만 같은 key를 쓴다.
- 재시도가 성공한 뒤 같은 key로 다시 부르면 `ACCEPTED` Session을 받으며 `createdLedgerRevisionId`가 그 Revision이다. 새 key는 충돌이다.

동시에 온 서로 다른 새 key는 Session 행 잠금으로 순서가 정해진다. 먼저 commit한 요청이 Run 하나를 만들고 나머지는 `VALIDATING` 행을 따른다.

## 접수 조건

접수 Tx에서 owner, Account·Book `ACTIVE`, Session 삭제 미접수, Session과 Book의 관계를 다시 확인한다. 이 조건은 재호출에도 적용한다.
Member의 최종 효력 확인은 ADR-099와 같다. 새 key가 `PROCESSING_FAILED` Session에 왔을 때는 다음 순서로 판단한다.

| 순서 | 조건 | 어긋날 때 |
|---|---|---|
| 1 | 두 raw 모두 현재 시각이 `rawExpiresAt`보다 앞선다. | `410 SOURCE_ARTIFACT_EXPIRED` |
| 2 | 두 raw의 retention이 모두 `ACTIVE`다. | `410 SOURCE_ARTIFACT_DELETED` |
| 3 | 저장된 `failure.retryable`이 `true`다. | `409 RESOURCE_STATE_CONFLICT` |
| 4 | 승인 catalog가 Session의 원 pin을 exact로 지원한다. | `422 VERSION_UNAVAILABLE` |
| 5 | Session pin과 Artifact로 다시 만든 입력이 이전 Run의 입력과 같다. | `409 ARTIFACT_IDENTITY_CONFLICT` |

raw를 `failure.retryable`보다 먼저 보는 이유는 안내가 달라지기 때문이다. raw 만료로 실패한 Session은 `retryable=false`로 저장된다.
순서를 바꾸면 이 Session에 재업로드 안내 대신 뜻이 없는 `409`가 간다. raw 만료 시각은 정리 뒤에도 남으므로 1은 정리 여부와 무관하다.

Session의 active Run은 `TERMINAL_FAILURE`여야 한다. Artifact 행이 없거나 이전 Run을 복원할 수 없으면 저장 정합성 오류이며
`500 INTERNAL_ERROR`다. `PROCESSING_FAILED`까지 온 Session에는 두 역할의 Artifact가 이미 있었으므로 `MISSING_REQUIRED_ARTIFACT`는 쓰지 않는다.

### 사용자가 재시도할 수 없는 실패

[Versioning의 실패 표](../TRADING_VERSIONING.md)에서 입력·source·결과 무결성 실패는 `retryable=false`와 `WAIT_FOR_RECOVERY`다.
같은 표의 "원인 조사 후 새 Run"은 이 공개 요청이 아니라 운영 복구를 가리킨다.

- 이 요청은 저장된 실패를 재시도 가능으로 바꾸지 않는다. 원인이 고쳐졌는지 접수 시점에 판단할 근거가 없다.
- 운영 복구로 새 Run을 시작하는 절차, 권한, 감사는 별도 결정이다. 정하기 전에는 없다.
- 실패한 Session의 raw는 업로드 후 24시간까지만 남는다. 그 안에 복구하지 못하면 사용자는 새 Session에 다시 올린다.

재시도 횟수의 상한은 두지 않는다. raw 만료가 전체 기간을 제한하고, 한 번에 Run 하나만 실행된다.

## 새 Run과 원자성

| 항목 | 새 Run의 값 |
|---|---|
| `inputSetHash`, VersionSet, Artifact, 시간대, position mode, terms, deletion generation | 이전 Run과 같다. |
| 결과 schema/hash 쌍 | 이전 Run과 같다. 신규 접수 설정이 V2로 바뀌었어도 V1 Run의 재시도는 V1이다(ADR-104의 3). |
| logical key | 위 값이 같으므로 이전 Run과 같다. |
| Run ID, attempt token, Dispatch ID, Compute key | 모두 새 값이다(ADR-064). |
| `retryOf` | 이전 Run. 이전 Run과 그 실패 기록은 고치지 않는다. |
| RetryPolicy, 결과 전달 정책, grant 갱신 기한 | 재시도 접수 시점의 Go 배포 설정으로 새로 고정한다. 예산도 처음부터 센다. |

새 Run·attempt·Dispatch, `VALIDATING` 전이와 active Run 교체, 공개 failure 해제, 감사 event `EXPLICIT_RETRY`, key mapping을 한 Tx에서
확정하거나 모두 rollback한다. Session에서 failure를 비워도 이전 실패는 이전 Run과 감사에 남는다. Compute 제출은 commit 뒤 Worker가 한다.

이전 Run의 Compute 결과가 늦게 도착하면 active Run이 아니므로 발행하지 않는다. 재시도는 `rawExpiresAt`을 늘리지 않는다.
실행 중에 raw가 만료되면 새 Run은 `SOURCE_ARTIFACT_EXPIRED`로 끝난다.

V1 결과를 V2로 바꿔 분석하려는 요청은 재시도가 아니다. [ADR-104](TRADING_REVIEW_NORMALIZATION_V2_ADMISSION_POLICY.md)대로 다시 올린다.

## 응답과 오류

성공은 `202`와 현재 전체 `TradingImportSession`, `Cache-Control: no-store`다. 응답 시점에 이미 terminal일 수 있다.

| 공개 상태 | 코드 |
|---|---|
| 400 | `REQUEST_INVALID`, `IDEMPOTENCY_KEY_INVALID` |
| 401·403 | `AUTHENTICATION_REQUIRED`, `CSRF_VALIDATION_FAILED`, `MEMBER_ACCESS_DENIED` |
| 404 | 타인 소유·부재 `RESOURCE_NOT_FOUND` |
| 409 | `IDEMPOTENCY_PAYLOAD_CONFLICT`, `RESOURCE_STATE_CONFLICT`, `ARTIFACT_IDENTITY_CONFLICT`, `CONCURRENT_MODIFICATION` |
| 410 | `SOURCE_ARTIFACT_EXPIRED`, `SOURCE_ARTIFACT_DELETED`, `RESOURCE_DELETED` |
| 422 | `VERSION_UNAVAILABLE` |
| 500·502 | `INTERNAL_ERROR`, `UPSTREAM_SERVICE_ERROR` |
| 503·504 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE`, `RETRY_IMPORT_SESSION_OUTCOME_UNKNOWN`, `REQUEST_DEADLINE_EXCEEDED` |

`410`은 기존 `TradingImportRetryError`를 유지하고 `userAction`을 함께 준다. `SOURCE_ARTIFACT_EXPIRED`와 새로 더한
`SOURCE_ARTIFACT_DELETED`는 `REUPLOAD_REQUIRED`, `RESOURCE_DELETED`는 `NONE`이다. `occurredAt`은 거절한 시각이다.

응답 body의 `retryable`은 같은 HTTP 요청을 다시 보내도 되는지를 뜻하며 Session의 `failure.retryable`과 다르다.
값은 ADR-099와 같다. `409 CONCURRENT_MODIFICATION`과 502·503·504만 `true`다.

commit 결과를 확인하지 못하면 `503 RETRY_IMPORT_SESSION_OUTCOME_UNKNOWN`이며 클라이언트는 같은 key로 다시 보낸다.
이때 새 key를 써도 먼저 접수된 Run이 실행 중이면 새 Run은 생기지 않는다. 그 Run이 이미 실패했다면 새 key는 한 번 더 실행한다.

## 조회의 `failure.retryable`

공개 schema는 이 값을 "현재 active raw와 generation에서 retry 가능한 경우만 true"라고 설명했다. 그러나 Go와 Core는 실패할 때 저장한 값을
그대로 반환하므로, raw가 나중에 만료되거나 삭제되면 `true`가 남은 채 재시도는 `410`이 된다.

값은 그대로 두고 설명을 "실패가 확정된 시점에 재시도할 수 있었는지"로 고쳤다. 화면은 `failure.retryable`과 두 Artifact의
`rawReparseAvailable`을 함께 보고 재시도 단추를 보여 준다. 두 값은 이미 같은 응답에 있다. 최종 판단은 접수가 한다.

## 기존 Core 동작과 달라지는 것

[core-api 80ad9c8의 Retry](https://github.com/refinvest-dev/core-api/blob/80ad9c8/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/normalization/retry/RetryTradingImportSessionService.kt)·
[접수 준비](https://github.com/refinvest-dev/core-api/blob/80ad9c8/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/normalization/NormalizationAdmissionFactory.kt)와
대조했다.

| 항목 | Core | 이 결정 |
|---|---|---|
| 새 key, 진행 중인 Run | `409 RESOURCE_STATE_CONFLICT` | `202` 현재 Session과 key 기록 |
| raw 만료·삭제로 이미 실패한 Session | `retryable=false`가 앞서 `409` | `410`과 재업로드 안내 |
| 만료 전에 삭제된 raw slot | `410 SOURCE_ARTIFACT_EXPIRED` | `410 SOURCE_ARTIFACT_DELETED` |
| 실행 가능 판단 | current 전체와 일치 | 승인 catalog의 원 pin exact 지원 |
| 접수 commit 미확정 | 전용 코드 없음 | `503 RETRY_IMPORT_SESSION_OUTCOME_UNKNOWN` |

재시도 대상, fingerprint, 원 terms와 결과 쌍 보존, 정책 값을 현재 설정에서 읽는 동작은 Core와 같다.

raw를 판단하는 순서는 ADR-099와 다르다. 이 정책은 만료를 slot 상태보다 먼저 본다. Validate는 업로드 직후의 요청이라 정리까지 끝난 raw를 만날 일이 드물지만,
Retry는 실패를 뒤늦게 본 사용자의 요청이라 흔하다. ADR-099의 순서는 바꾸지 않는다.

## 계약 반영

- 공개 OpenAPI: 전용 오류와 `no-store`를 선언하고 `TradingImportRetryError`에 `SOURCE_ARTIFACT_DELETED`를 더했다. 이미 선언한
  경로와 `202` schema는 그대로다. Core 중계는 `x-go-proxy-enabled: false`다.
- 내부 Import OpenAPI와 Member Authority: scope `trading-review:import:retry`를 반영했다. Go route는 `x-runtime-enabled: false`다.
- [수용 기준](../TRADING_REVIEW_ACCEPTANCE.md#2-idempotency-contract)의 멱등 표, [Versioning](../TRADING_VERSIONING.md)의 실패 표,
  [API](../TRADING_REVIEW_API.md)의 재시도 문단을 이 정책에 맞췄다.

`docs/`와 `openapi/`는 구현 저장소에 전파되는 snapshot이다. 갱신은 각 저장소의 후속이다.

## 활성화와 전환 조건

- Core 중계와 Go route는 기본 비활성으로 구현한다. Validate, 정규화 Worker, 결과 발행이 준비된 뒤에만 켠다.
- 전환 전에 Core가 만든 `PROCESSING_FAILED` Session을 조사한다. 승인 snapshot이 없는 Session은 Go에서 `422 VERSION_UNAVAILABLE`이므로
  Core writer를 멈추기 전에 재시도를 마치거나 재업로드 대상으로 정한다.
- 정규화 전환을 위해 접수를 멈춘 동안에는 재시도도 `503 TRADING_REVIEW_UNAVAILABLE`이다.

## 구현 수용

| 경계 | 필요한 실행 증거 |
|---|---|
| 권위 | scope 교차 거절(특히 validate), 접수 중 Member 차단·revision 경합, authority 장애 |
| 대상 | 실패 code별 허용·거절, `RECEIVED`·`VALIDATING`·`ACCEPTED`·`REJECTED`의 새 key |
| raw | 만료 직전·같음·직후, 정리 전·후의 만료, 만료 전 삭제, 한 역할만 만료·삭제 |
| 재호출 | 같은·다른 key 동시 요청에서 새 Run 하나, 새 Run이 다시 실패한 뒤 같은 key와 새 key, commit 응답 유실 |
| 보존 | 이전 Run·실패·감사 불변, `retryOf`, `inputSetHash`·terms·결과 쌍 동일, 설정 변경 뒤 새 정책 값 |
| 경합 | Raw-only·Session·Book·Account 삭제와의 양방향 commit 순서, 이전 Run의 늦은 결과 폐기 |
| 원자성 | 중간 DB 실패의 전체 rollback, 접수 실패 시 Run·Dispatch·mapping 부재 |
| 서비스 | 일시 장애로 실패 → 재시도 → 새 Run의 Revision 발행(`TR-ACC-IMPORT-ORCH-010`), 만료 뒤 `410`(`ORCH-011`) |

모두 미실행이다. 정적 계약 검사는 구현이나 실제 동작의 증거가 아니다.
