# ImportSession 검증 접수 위임과 재호출 정책

**ADR-099 채택.** Core가 Go로 위임하는 공개
`POST /trading-import-sessions/{importSessionId}/validation`과 내부
`POST /internal/trading-review/v1/import-sessions/{sessionId}/validation`에 적용한다. 공개·내부 OpenAPI와 Member
Authority에 반영했으며 Core·Go 구현, 실제 수용은 후속이다.

Retry, quality report, ImportSession 삭제, filename 필수성(IC-P01)과 보조 응답 필드(IC-P04)는 이 결정에 포함하지
않는다. ADR-064~067의 실행·입력 identity·결과 계약과 ADR-084·085의 pin은 바꾸지 않는다.

## 위임과 현재 권한

1. Core가 브라우저 JWT Cookie와 CSRF를 확인하고 인증 principal의 Member로 위임을 발급한다. Go는 전용 서비스
   credential과 RS256 위임을 모두 확인한다. `aud=refinvest:trading-review:import:v1`,
   `scope=trading-review:import:validate`를 정확히 비교한다. 그 밖의 header·claim·TTL·key 규칙은
   [ADR-091의 위임 profile](TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md#위임과-중계)을 따른다.
2. Go ingress와 Core Member Authority에서 `validateOwnerTradingImportSession` 호출 허용을 각각 명시하고 기본
   거부한다. 다른 Import operation의 scope나 활성화 설정을 상속하지 않는다.
3. Go는 자원 조회 전에 Core authority로 현재 Member·caller·issuer/kid/jti를 확인한다. 권위 RPC는 DB Tx 밖에서
   실행한다.

이 scope는 Validate만 쓴다. 재시도는 [ADR-110](TRADING_REVIEW_IMPORT_RETRY_POLICY.md)의 전용 scope를 쓴다.

## 버전과 terms

`targetVersionSet`은 실행 버전을 고르는 값이 아니라 Session에 고정된 pin을 확인하는 값이다.

| 입력 | 결과 |
|---|---|
| `{}` 또는 `targetVersionSet: null` | Session의 원 pin을 사용한다. current를 새로 선택하거나 저장하지 않는다. |
| 명시한 값이 Session pin과 canonical exact 일치 | 같은 pin으로 접수한다. |
| 명시한 값이 다름(일부 필드만 보낸 값 포함) | `422 VERSION_UNAVAILABLE` |
| 배포가 원 pin을 exact로 실행할 수 없음 | `422 VERSION_UNAVAILABLE`. 가까운 버전이나 current로 대체하지 않는다. |

- 실행 가능 여부는 승인된 지원 catalog에 원 pin의 exact 조합이 있는지로 판단한다. current 전체와 같아야 한다는
  조건은 두지 않는다. current와 같다는 사실만으로 실행 가능성을 증명하지도 않는다.
- terms는 [Create 이전 승인에서 고정한 snapshot](../TRADING_VERSIONING.md#초기-profile과-terms-snapshot)의
  실제 값을 전달한다. 접수 시점의 current 설정을 읽지 않는다.
- pin 또는 승인 snapshot이 없는 기존 Session은 신규 접수하지 않고 `422 VERSION_UNAVAILABLE`로 거절한다.
  current 값으로 채우지 않는다. 이 Session의 처리는 아래 전환 조건에 둔다.
- 결과 schema/hash pair는 [Versioning 정본](../TRADING_VERSIONING.md#normalization-결과-버전-선택과-배포-전환)의 신규 접수
  정책을 따라 접수 때 Run에 고정한다.

## 접수 순서와 재호출

멱등 namespace는 owner + `validateTradingImportSession` + `Idempotency-Key`다. fingerprint는 기존 Core 형식
(part별 UTF-8 byte 길이 + `:` + 값의 SHA-256)을 유지하며 parts는 Session ID, 요청 target의 canonical JSON 또는 빈
문자열, `validate`다. 생략·`null`과 명시한 같은 pin은 실행 입력이 같아도 fingerprint가 다르다.

처리 순서는 인증·권위 → owner·현재 Guard → key claim → 상태 → 신규 접수 조건이다. 원 요청 replay에는 현재 버전
실행 가능성, raw 만료와 pin 비교를 다시 적용하지 않는다.

| 상황 | 결과 |
|---|---|
| 같은 key·같은 fingerprint | 원 접수의 현재 Session. terminal이어도 새 Run·Dispatch를 만들지 않는다. |
| 같은 key·다른 fingerprint | `409 IDEMPOTENCY_PAYLOAD_CONFLICT` |
| 새 key, `VALIDATING`이며 active Run 일치 | 새 key를 같은 Session에 완료 mapping으로 남기고 현재 Session을 반환한다. |
| 새 key, `VALIDATING`이지만 active Run 불일치 | `409 RESOURCE_STATE_CONFLICT` |
| 새 key, `ACCEPTED`·`REJECTED`·`PROCESSING_FAILED` | `409 RESOURCE_STATE_CONFLICT` |

새 key에 명시한 target이 Session pin과 다르면 위 상태와 관계없이 `422 VERSION_UNAVAILABLE`이다. 저장된 mapping으로
원 요청을 판별할 수 없으면 신규 접수로 간주하지 않는다.

## 접수 조건과 원자성

접수 Tx에서 다음을 모두 다시 확인한다.

- 요청 owner의 Session이고 Account·Book이 `ACTIVE`이며 Session에 삭제가 접수되지 않았다. 이 조건은 replay에도
  적용한다.
- Session과 Book의 owner·관계·position mode가 일치하고 저장된 source/review timezone이 있다.
- Session이 `RECEIVED`이고 deletion generation이 현재 값이다.
- `TRADE_HISTORY`와 `POSITION_HISTORY` Artifact가 정확히 하나씩이며 retention이 `ACTIVE`다. raw 만료 시각과 같거나
  지났으면 만료다. dialect candidate는 `AUTO` 또는 역할에 맞는 값이다.

역할의 Artifact가 없으면 `422 MISSING_REQUIRED_ARTIFACT`, 있지만 retention이 `ACTIVE`가 아니면
[업로드 정책](TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md)과 같이 `410 SOURCE_ARTIFACT_DELETED`, `ACTIVE`지만
만료됐으면 `410 SOURCE_ARTIFACT_EXPIRED`다.

Member의 최종 효력은 [ADR-095](TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md)와 같이 접수 Tx에서 같은
PostgreSQL primary의 Member 현재 행을 공유 잠금으로 읽어 쓰기 허용과 승인 revision을 확인한다. 차단이 먼저
commit되면 `403 MEMBER_ACCESS_DENIED`, 확인할 수 없거나 revision이 달라졌으면 `503 AUTHORITY_UNAVAILABLE`이다.

NormalizationRun·attempt·Dispatch, Session의 `VALIDATING` 전이와 active Run, 원 key mapping은 한 Tx에서 모두
확정하거나 rollback한다. Compute 제출은 commit 뒤 영속 Dispatch를 선점한 Worker가 한다. Upload·Book·Account·
Raw-only 삭제와 공통인 SQL 잠금 순서는 구현 전에 기존 writer와 대조한다.

접수 때 ADR-065의 RetryPolicy, ADR-067의 결과 전달 정책, ADR-064의 grant 갱신 기한을 Run에 고정한다. 값은 Go
배포 설정이 공급하며 의미는 바꾸지 않는다.

## 응답과 오류

성공은 `202`와 현재 허용되는 전체 `TradingImportSession`이다. 처리가 빨랐다면 응답 시점에 이미 terminal일 수
있으며 `VALIDATING`을 보장하지 않는다. commit 뒤 응답 유실이나 조회 실패는 미접수를 뜻하지 않는다. commit 결과를
확인하지 못하면 `503 VALIDATE_IMPORT_SESSION_OUTCOME_UNKNOWN`과 `retryable: true`를 반환하고, 클라이언트는 새 유효
인증으로 같은 key와 입력을 보낸다. 한 번의 조회 miss를 rollback으로 확정하지 않는다. 응답에는
`Cache-Control: no-store`를 적용한다.

| 공개 상태 | 코드 |
|---|---|
| 400 | `REQUEST_INVALID`, `IDEMPOTENCY_KEY_INVALID` |
| 401·403 | `AUTHENTICATION_REQUIRED`, `CSRF_VALIDATION_FAILED`, `MEMBER_ACCESS_DENIED` |
| 404 | 타인 소유·부재 `RESOURCE_NOT_FOUND` |
| 409 | `IDEMPOTENCY_PAYLOAD_CONFLICT`, `RESOURCE_STATE_CONFLICT`, `ARTIFACT_ROLE_CONFLICT`, `CONCURRENT_MODIFICATION` |
| 410 | `RESOURCE_DELETED`, 만료 raw의 `SOURCE_ARTIFACT_EXPIRED`, `ACTIVE`가 아닌 raw slot의 `SOURCE_ARTIFACT_DELETED` |
| 422 | `MISSING_REQUIRED_ARTIFACT`, `VERSION_UNAVAILABLE` |
| 500·502 | `INTERNAL_ERROR`, 내부 위임·caller 거절 또는 검증 불가 upstream 응답의 `UPSTREAM_SERVICE_ERROR` |
| 503·504 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE`, `VALIDATE_IMPORT_SESSION_OUTCOME_UNKNOWN`, `REQUEST_DEADLINE_EXCEEDED` |

`409 CONCURRENT_MODIFICATION`은 rollback이 확인된 경합이며 `retryable: true`다. 그 밖의 4xx와 500은 `false`,
502·503·504는 `true`다.

접수 전 실패는 Run·Dispatch·mapping을 남기지 않는다. 접수 뒤의 결정적 source 오류는 `REJECTED`, 운영·무결성
실패는 `PROCESSING_FAILED`다(ADR-065).

## 기존 Core 동작과 달라지는 것

[core-api 93a3ee7의 Validate](https://github.com/refinvest-dev/core-api/blob/93a3ee7/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/normalization/validate/ValidateTradingImportSessionService.kt)·
[접수 준비](https://github.com/refinvest-dev/core-api/blob/93a3ee7/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/normalization/NormalizationAdmissionFactory.kt)·
[Guard](https://github.com/refinvest-dev/core-api/blob/93a3ee7/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/normalization/NormalizationAdmissionGuard.kt)와
대조했다.

| 항목 | Core | 이 결정 |
|---|---|---|
| terms | 접수 시점의 current 설정 | Create 승인 snapshot |
| 실행 가능 판단 | current 전체와 일치 | 승인 catalog의 원 pin exact 지원 |
| 같은 key·다른 명시 target | pin 비교가 앞서 `422` | key claim이 앞서 `409 IDEMPOTENCY_PAYLOAD_CONFLICT` |
| `ACTIVE`가 아닌 raw slot | `422 MISSING_REQUIRED_ARTIFACT` | `410 SOURCE_ARTIFACT_DELETED` |
| 접수 commit 미확정 | 전용 코드 없음 | `503 VALIDATE_IMPORT_SESSION_OUTCOME_UNKNOWN` |

상태별 새 key 처리, 오류의 나머지와 원 fingerprint 형식은 Core 동작을 유지한다.

## 계약 반영과 전환 조건

- 공개·내부 OpenAPI와 Member Authority에 반영했다. Core 중계는 `x-go-proxy-enabled: false`, Go route는
  `x-runtime-enabled: false`다. consumer의 contract snapshot 갱신은 각 저장소의 후속이다.
  Core Auth의 Member 잠금 함수·caller 권한 이름과 Go 설정 key 대응은 [리뷰 후보](drafts/TRADING_REVIEW_IMPORT_VALIDATE_WIRE_DRAFT.md)에서 별도로 검토한다.
- `VALIDATING`을 바로 단정하는 integration harness는 현재 상태 확인과 단일 접수 증거로 바꾼다.
- Normalization Worker와 결과 발행이 준비되기 전에는 이 route를 활성화하지 않는다. 접수만 켜면 Session이
  `VALIDATING`에 머문다. 발행에 필요한 Ledger 계약은 별도 채택 대상이다.
- Writer 전환 전에 [Retry](TRADING_REVIEW_IMPORT_RETRY_POLICY.md)를 구현한다. 없으면 `PROCESSING_FAILED` Session을 다시 실행할 수 없다.
- 전환 전에 Core가 만든 `RECEIVED` Session을 조사한다. 승인 snapshot이 없는 Session은 Go에서 검증할 수 없으므로
  Core writer 중단 전에 접수를 마치거나 raw 만료·재업로드로 처리할 대상을 정한다.

## 구현 수용

| 경계 | 필요한 실행 증거 |
|---|---|
| 권위 | scope 교차 거절, 접수 중 Member 차단·재허용 revision 경합, authority 장애, 두 commit 순서 |
| Guard | 업로드·Book·Account·Raw-only 삭제와의 양방향 commit 순서, generation 변경, 전체 writer 잠금 순서 |
| 버전 | 생략·`null`·명시 pin·다른 버전, current 교체, 미지원 pin, snapshot 없는 Session |
| 입력 | role 누락·중복, raw 만료 직전·같음·직후, 삭제된 slot |
| 재호출 | 같은·다른 key 동시 요청에서 Run/Dispatch 하나, 상태별 새 key, commit 응답 유실 뒤 같은 key |
| 원자성 | 중간 DB 실패의 전체 rollback, 접수 실패 시 Run·Dispatch·mapping 부재 |

모두 미실행이다.
