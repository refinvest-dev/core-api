# Import 재시도 중계

[ADR-110](https://github.com/refinvest-dev/context/blob/e992366ea31dddbeaa0d587490fd0c59721ec6a3/docs/trading-review/import/TRADING_REVIEW_IMPORT_RETRY_POLICY.md)의 Core 몫이다.
공개 `POST /trading-import-sessions/{importSessionId}/retry`를 Go의 내부 `POST /internal/trading-review/v1/import-sessions/{sessionId}/retry`에 연결한다.
필드와 판정 규칙의 정본은 그 정책이고, 구조는 [검증 접수 중계](IMPORT_VALIDATE_RELAY.md)를 따른다.

**운영 활성화가 아니다.** 기본은 꺼져 있고 그때는 기존 Kotlin 재시도가 그대로 처리한다.

## 선택과 권한

| 항목 | 값 |
|---|---|
| 설정 | `trading-review.import-retry-proxy.enabled`(기본 `false`). owner-query runtime과 TLS가 필요하다 |
| 위임 profile | `OwnerQueryDelegationProfile.IMPORT_RETRY`(쓰기) |
| audience · scope | `refinvest:trading-review:import:v1` · `trading-review:import:retry` |
| caller 권한 | `auth_authority_callers.import_retry_allowed`(기본 `FALSE`) |
| Member 잠금 함수 | `lock_trading_import_retry_member(target_member_id bigint, approved_revision bigint) → boolean` |

- 검증 접수의 설정·scope·권한을 물려받지 않는다. 검증 권한만으로는 재시도가 열리지 않고 그 반대도 같다.
- 켜면 `ImportRetryProxyController`가, 끄면 `LegacyTradingImportRetryController`가 경로를 맡는다. 둘 중 하나만 있지 않으면 부팅을 거절한다.
- 함수는 정책·caller·Member 행을 `FOR SHARE`로 잠그고 읽기만 한다. 허용은 `TRUE`, 차단이나 권한 회수는 `FALSE`, 판정할 수 없으면 `NULL`이다.
  `PUBLIC`의 실행 권한은 없다. Go role에는 schema `USAGE`와 이 함수의 `EXECUTE`만 준다.
- SQL은 명시해서 설치하는 Auth 자산이다. 이 변경은 어느 운영·공유 DB에도 적용하지 않았다.
  새 schema는 [권위 schema](../auth/adapter/persistence/src/main/resources/sql/member-authority-candidate.sql)가 컬럼을 포함한다.
  기존 schema는 [컬럼](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-retry-permission-candidate.sql)을 먼저,
  [함수](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-retry-candidate.sql)를 다음에 적용한다.

## 중계

- `Idempotency-Key` 하나와 canonical 양의 int64 경로 ID만 받는다. query나 body가 있으면 `400 REQUEST_INVALID`이고 Go를 호출하지 않는다.
  `Content-Length: 0`은 body가 없는 요청이다. 이 판정은 Session·원본 삭제 중계와 [같은 함수](../tradingreview/adapter/web/src/main/kotlin/com/refinvest/core/tradingreview/adapter/web/ownerquery/BodilessRequest.kt)를 쓴다.
- Go로 body 없는 POST를 한 번만 보낸다. 재전송하지 않고, Go가 실패해도 Kotlin 재시도로 넘어가지 않는다.
- 결과를 모르면 호출자가 같은 key로 다시 물어본다. Core는 key로 판단하지 않는다.

## 응답

| Go 응답 | 공개 결과 |
|---|---|
| `202`와 경로 ID의 현재 Session | 원문 그대로. 재호출이면 이미 끝난 상태일 수 있다 |
| 정책의 오류표에 있는 status·code·`retryable` | 원문 그대로 |
| `410` | `userAction`과 UTC `occurredAt`까지 원문 그대로. 만료·원본 삭제는 `REUPLOAD_REQUIRED`, 삭제된 자료는 `NONE`이다 |
| 내부 `401`, `403 CALLER_NOT_ALLOWED`, 표에 없는 code, 맞지 않는 `retryable`·안내·시각·Session, 응답 유실 | `502 UPSTREAM_SERVICE_ERROR` |
| 예산 초과 | `504 REQUEST_DEADLINE_EXCEEDED` |

모든 응답은 `Cache-Control: no-store`다. 인증·CSRF 실패도 같다.

## 확인

- 전용 발급, 예산, 한 번의 호출, 응답·오류 변환, 요청 검사, 설정 조합과 부팅 거절, 기존 Kotlin 경로의 유지를 test로 확인한다.
- `PostgresMemberAuthorityTest`는 다른 권한과의 분리, 차단·재허용과 접수의 두 commit 순서, 열린 접수 Tx 동안의 권한 회수 대기, 함수 실행 권한을 실제 PostgreSQL에서 확인한다.
- 결함 14개를 하나씩 심었고 모두 test가 잡았다. 안내 문구, body 허용, 발급 profile, 함수와 조회가 읽는 권한, 경로, `no-store`, `retryable` 등이다.
- [서비스 E2E](https://github.com/refinvest-dev/integration/blob/main/docs/import-retry-main-e2e.md)는 integration의 `-CoreMode import-retry`다.

### 실행

2026-12-29. 이 PC의 loopback socket 오류로 Windows에서 Gradle을 쓸 수 없어 Linux container에서 실행했다. 전용 PostgreSQL 16이며 기존 DB는 쓰지 않았다.

| 검사 | 결과 |
|---|---|
| `verifyAggregateModuleBoundaries`, `:app:bootJar`(JDK 25) | 통과 |
| 전체 `test`(JDK 25, 모든 DB test 포함) | 1,024개 통과, 건너뜀 없음 |
| 문서 링크 | 통과 |

- 미실행: PostgreSQL 17에서의 test, `verify-test-results.py --require-postgres`, 문서·계약 snapshot 검사(core-api#228이 들어온 뒤의 일이다).

integration의 `-CoreMode import-retry`에서 시나리오 10개가 계약 검사와 함께 통과했다(2026-12-29, 로컬 Windows의 임시 schema). 운영 수용이 아니다.
실제 Compute가 거절해 실패한 Session을 이 중계로 재시도했고, 새 Run 하나만 발행됐다. 시험한 Core는 이 중계 commit(`d88c618`)에 #228의 snapshot을 합친 것이다.

## 남은 것

- Context `e992366`의 계약 snapshot은 자동 PR [core-api#228](https://github.com/refinvest-dev/core-api/pull/228)로 들어온다. 이 변경은 `docs/`와 `openapi/`를 고치지 않았다.
- 운영 DB에 컬럼·함수를 적용하고 Go role에 권한을 주는 일.
- 활성화 시점. ADR-110은 검증 접수와 Go Normalization Worker가 켜진 뒤에만 켜도록 한다. 일부 Core만 켠 혼합 배포는 부팅에서 막지 못한다.
