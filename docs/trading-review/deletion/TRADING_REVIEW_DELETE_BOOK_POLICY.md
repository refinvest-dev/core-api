# Book 삭제 접수 및 재호출 정책

**상태 ADR-094 채택.** 공개 `DELETE /trading-books/{tradingBookId}`와 내부
`DELETE /internal/trading-review/v1/books/{bookId}` 하나에 적용한다. 기존 operation은 각각
`deleteTradingBook`과 `deleteOwnerTradingBook`이다. Go 위임을 활성화할 때 적용하는 정책이다.
[서비스 경계](../TRADING_REVIEW_SERVICE_BOUNDARY.md), [공개 API](../TRADING_REVIEW_API.md), [삭제 수명](../TRADING_DATA_LIFECYCLE.md)을 함께 읽는다.

## 삭제할 수 있는 Book

신규 요청은 인증된 owner의 고정된 Account→Book 관계와 현재 상태를 검증한다. Account와 Book 각각
`ACTIVE` 또는 `ARCHIVED`를 허용한다. 보관은 업무 실행을 멈춘 상태이며 owner의 개인정보·거래 데이터 삭제 요청을 막을 이유가 없다.
이 허용은 Book 삭제에 적용한다. Book 생성·Import·분석 접수나 Account 삭제 규칙은 각 계약을 따른다.

현재 Kotlin Core의 DELETE는 Account와 Book이 둘 다 ACTIVE인 경우만 접수한다. 따라서 ARCHIVED 허용은
Go 위임을 선택한 경로에서 검증할 동작 차이다. 요청 범위는 기존 `TRADING_BOOK / BOOK_SUBTREE`로 고정한다.
Book 아래 전체 Trading Review 데이터를 대상으로 하며 상위 Account와 다른 Book은 보존한다.
[현재 Core 접수 코드](https://github.com/refinvest-dev/core-api/blob/d96a523e1dedaa213aa2ab0356645ce9e4f5a520/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/book/delete/DeleteTradingBookService.kt)

| 새 키의 Book 대상 | 결과 |
|---|---|
| 소유한 Book과 Account가 각각 ACTIVE 또는 ARCHIVED이며 삭제 Guard가 유효 | 접근 차단과 접수 저장이 모두 커밋된 뒤 `202` |
| 소유한 Book 또는 검증한 상위 Account가 삭제 중·삭제 실패 상태이거나 보관 중 tombstone으로 차단됨 | `410 RESOURCE_DELETED`. 새 요청과 세대를 만들지 않는다. |
| 다른 owner, 또는 현재 대상도 인정된 소유 tombstone도 없음 | 존재 정보가 드러나지 않는 `404 RESOURCE_NOT_FOUND` |
| 소유·상위 관계나 보관 상태가 저장 데이터의 불변식에 어긋남 | `500 INTERNAL_ERROR`. 데이터 손상을 정상 부재로 응답하지 않는다. |

## 삭제 전용 위임과 현재 Member 권한

- Core는 브라우저 JWT와 CSRF를 검증하고 내부용 헤더를 재구성한다. Go는 Core 대상 서비스 자격과 RS256 사용자 위임을 모두 확인한다.
  `typ=refinvest-user-delegation+jwt`, `aud=refinvest:trading-review:account-book:v1`,
  `scope=trading-review:owner:books:delete`를 정확히 비교한다. 초기 `core-api` caller는 서비스 주체와 `act.sub`가 일치해야 한다.
- Go의 `deleteOwnerTradingBook` 허용과 Core authority의 해당 operation 허용을 각각 등록한다. 기본값은 거부다.
  기존 generic `trading-review:owner:delete`, 읽기·생성·상태 조회 scope로 신규 접수나 같은 키 재호출을 허용하지 않는다.
  `sub`는 검증된 Member의 canonical 양수 int64 십진 문자열이다. 요청의 owner/body/role을 권위로 사용하지 않는다.
- Go는 업무 조회 전 별도 Core 대상 자격으로 현재 Member·caller·key/jti와 operation 권한을 검증한다.
  응답의 checkId·원 token hash·`sub/actor/iss/aud/scope/jti/exp`를 대조하고 승인된 `policyRevision`을 받는다.
  업무 트랜잭션 밖의 권위 호출을 요청 간 캐시하거나 자동 반복하지 않는다.
- 신규 접수와 재호출 모두 같은 primary의 Auth 정책·Member 권위에서 현재 revision과 해당 쓰기 권한을 잠금 아래 재검증하고,
  잠금은 Tx 종료까지 유지한다. Member 차단이 먼저 커밋되면 `403 MEMBER_ACCESS_DENIED`다. 삭제 확인이 먼저 잠갔다면
  Member 차단은 해당 Tx 종료까지 기다린다. 다시 허용됐어도 revision이 바뀌었거나 권위를 판단할 수 없으면
  `503 AUTHORITY_UNAVAILABLE`이다. Go는 Auth 상태를 쓰지 않는다. [위임과 권위 공통 기준](../access/TRADING_REVIEW_OWNER_QUERY_AUTH_POLICY.md)

## 키와 기존 요청의 복구

원 namespace `(owner, deleteTradingBook, key)`를 유지한다. key는 기존 ASCII
`[A-Za-z0-9._~-]` 1~128자와 대소문자를 그대로 쓴다. fingerprint는 canonical Book ID 한 필드에 대해
`decimal(byte length) + NUL + UTF-8 bytes`를 SHA-256으로 계산한 소문자 hex다.
다른 scope나 세대, actor, 시각을 fingerprint에 추가하지 않으며 레거시 key·ID·hash를 변환하지 않는다.

현재 권한과 원 namespace의 직렬화가 먼저다. 이후 owner에 결속된 매핑과 보관 요청의 정합성에 따라 판정한다.

| 기존 키의 결과 | 응답과 부작용 |
|---|---|
| 같은 Book에 정상적으로 결속 | 현재 `DeletionRequest`의 `202`. Book 또는 상위 Account가 이미 제거됐어도 원 요청의 owner·target type·target ID·scope가 일치하면 재호출할 수 있다. |
| 같은 namespace의 키를 다른 유효 Book ID에 사용 | `409 IDEMPOTENCY_PAYLOAD_CONFLICT`. 새 대상의 존재나 현재 상태를 조회해 응답에 드러내지 않는다. |
| 확정 매핑의 대상을 찾을 수 없거나 request 연결이 손상됨 | `500 INTERNAL_ERROR`. 정상 보관 종료와 저장 손상을 구분하고 원 키를 새 요청에 배정하지 않는다. |

현재 Core는 확정 매핑 뒤 request를 읽지 못하면 404로 응답한다. Go 경로는 보관 기간에 남아야 하는 연결의 손상을
500으로 구분하므로 실제 인계 데이터에서 남은 매핑과 원 요청의 참조를 검증해야 한다.

정상 재호출은 원 ID·세대·요청 시각·원 affected counts/provenance를 보존하고, 현재 단계와 안전한 오류만 읽는다.
`FAILED`와 `COMPLETED`도 같은 `202`로 반환하며 Worker 실행, 새 ID 할당, 정리 작업 및 세대 증가를 유발하지 않는다.
원 요청이 terminal 실패했을 때의 운영 remediation은 [Lifecycle](../TRADING_DATA_LIFECYCLE.md)의 별도 control 절차를 따른다.
logical mapping은 원 삭제 control과 함께 완료 또는 복구 후 P180D 보관한다. 미해결 control을 이 기간을 근거로 만료하지 않는다.
보관이 정상 종료되고 대상과 tombstone이 모두 없으면 `404`다. [저장 및 보관 기준](../TRADING_REVIEW_PERSISTENCE.md)
과거 owner라는 이유만으로 현재 Auth 권한을 우회하지 않는다.

COMMIT 응답이 유실되면 같은 primary에서 원 namespace의 fence와 원 receipt로 판정한다. 별도 SELECT miss로
rollback을 확정할 수 없다. 끝내 확인하지 못하면 `503 DELETE_BOOK_OUTCOME_UNKNOWN`, `retryable: true`,
메시지 `Book 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 Book으로 다시 시도해 주세요.`를 사용한다.
브라우저 연결 종료와 `502/503/504`도 미접수나 취소의 증거가 아니므로 새 유효 인증과 같은 키·Book으로 복구한다.

## 한 트랜잭션의 접수 결과

1. 등록된 operation의 Member 권위 → 원 request namespace → 필요한 control fence → Account → Book 순서로 잠근다.
   요청 key를 선점한 사실만으로 삭제를 허용하지 않는다. 신규 opaque Request ID는 업무 Tx 밖에서 Snowflake로 할당한다.
   기존 요청 재호출은 request owner 검증으로 끝나며 Root 잠금이나 새 ID를 요구하지 않는다.
2. 신규 요청은 잠금 아래 현재 소유권과 Guard를 다시 확인한다. Book 사전 조회는 상위 Account를 찾는 데만 사용한다.
   Book 한 건과 해당 subtree의 Session·artifact·Revision·AnalysisRun·ReprocessingRun을 요청 시점에 고정한다.
   아직 존재하는 논리 identity별로 한 번 세고, stage chunk나 과거 child 요청의 수를 합산하지 않는다.
   NormalizationRun은 AnalysisRun count에 포함하지 않는다. 새 요청의 accounts는 0, books는 1이다.
3. Workflow가 하나의 실제 PostgreSQL Tx에서 Record의 접근 차단·Book generation 증가·tombstone·DeletionRequest·
   정확한 count/고정 checklist·복구 가능한 영향 범위·원 mapping과 Analysis 소유의 차단·정리 의도를 함께 커밋한다.
   Analysis inventory는 Analysis 참여자가 만들며, 빈값·미확인·미구현을 0으로 기록하지 않는다.
   회원 재검증·범위 고정·저장 중 하나라도 실패하면 원자 변경 전체를 rollback한다.
4. 커밋 이후 `202`에서 기존 `DeletionRequest` DTO를 돌려준다. 신규 `affectedResources.snapshotStatus`는
   정확한 `REQUEST_TIME_SNAPSHOT`이고, 기존 `LEGACY_PARTIAL`과 기존 snapshotStatus 누락은 원 값을 보존한다.
   접수 후 정상 조회·Import·grant·발행은 Guard가 차단한다. Compute·Storage의 취소/삭제는 Worker가 Tx 밖에서 수행한다.

READ COMMITTED에서 여러 문장을 사용하려면 membership을 바꾸는 모든 writer가 같은 Scope Guard에 참여한다.
잠금·물리 inventory와 영향 참조 보존을 검증할 수 없으면 해당 범위의 DELETE 전환을 보류한다.
실제 부재와 완료 판정은 기존 [수명 정책](../TRADING_DATA_LIFECYCLE.md), [Runtime 삭제](../compute-protocol/TRADING_RUNTIME_DELETION.md)를 따른다.

## 공개 wire와 전환 순서

경로 ID에는 canonical 양수 int64 십진 문자열을, 응답에는 기존 문자열 ID와 `DeletionRequest` DTO를 사용한다.
요청은 단일 `Idempotency-Key`를 갖는 body 없는 DELETE다. Go 선택 시 query·body로 범위·owner 또는 취소 동작을 지정할 수 없다.
이 규칙은 Core가 과거 허용했을 수 있는 숫자 별칭과 부가 입력의 호환성을 소비자 검증에서 확인한다.
Core는 검증된 Go status·본문을 보존하고 trace를 연결하며 `no-store`를 적용한다. 서비스 인증·위임 검사에 실패한 내부 응답은
브라우저 로그인 실패와 구분하여 `502 UPSTREAM_SERVICE_ERROR`로 중계한다. Core의 DELETE 자동 재전송과 Kotlin 쓰기 fallback은 허용하지 않는다.

| 공개 status | 코드 또는 의미 |
|---|---|
| 202 | 접수 또는 현재 권한으로 확인한 동일 요청의 현 상태 |
| 400 | `REQUEST_INVALID`, `IDEMPOTENCY_KEY_INVALID` |
| 401 | `AUTHENTICATION_REQUIRED` |
| 403 | `CSRF_VALIDATION_FAILED`, `MEMBER_ACCESS_DENIED` |
| 404 | `RESOURCE_NOT_FOUND` |
| 409 | `IDEMPOTENCY_PAYLOAD_CONFLICT` |
| 410 | `RESOURCE_DELETED` |
| 500 | `INTERNAL_ERROR` |
| 502 | `UPSTREAM_SERVICE_ERROR` |
| 503 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE`, `DELETE_BOOK_OUTCOME_UNKNOWN` |
| 504 | `REQUEST_DEADLINE_EXCEEDED` |

오류는 기존 네 필드 `code/message/traceId/retryable`만 반환한다. 타인 여부, 내부 토큰, 삭제 대상의 위치, SQL 상세는 노출하지 않는다.
이 표를 [공개 OpenAPI](../../../openapi/core-api.yaml), [내부 Book DELETE](../../../openapi/drafts/trading-review-account-book.yaml),
[Member authority](../../../openapi/drafts/trading-review-member-authority.yaml)에 반영했다. 두 DELETE는 같은
`BookDeletionRequest` projection과 공통 업무 응답을 사용한다. 내부 인증·caller 오류는 Core가 공개 `502`로 변환한다.
`503/504`는 같은 요청의 결과를 확인할 수 있도록 retryable이다. 정적 검사는 schema와 예제를 검증하며, 현재 권한과 키 재호출의
실제 결과는 아래 수용 검증에서 확인한다.

기존 공개 `GET /trading-deletion-requests/{deletionRequestId}`는 기존 인증된 owner의 상태 조회다.
이 결정으로 새 status scope/permission을 부여하지 않는다. 초기에는 Core의 read-only GET이 같은 primary에서 Go가 저장한
request를 진행·완료·실패까지 올바르게 읽는지 검증한다. 실패하면 호환 가능한 status 경로가 함께 준비될 때까지 DELETE 위임을 켜지 않는다.
전환 전 legacy mapping/history와 실제 Snowflake·restore를 검증한다. Go Worker가 해당 Book 범위를 처리할 수 있고,
해당 데이터에 쓰는 Core의 Trading Review 경로와 Worker가 중단됐는지 확인한 뒤 단일 쓰기 주체로 전환한다.

## 수용 근거

| 기준 | 실제 구현에서 확보할 증거 |
|---|---|
| 위임 | 삭제 전용 caller·scope 외 입력 거절, 실제 DB에서 Member 차단과 삭제 접수가 각각 먼저 커밋하는 두 경합, replay의 차단·재허용 |
| 대상 | ACTIVE/ARCHIVED Account×Book, owned 410, foreign/absent 404, 범위 밖 Account·Book과 다른 owner 보존 |
| 멱등 | 인계된 Kotlin key·fingerprint·ID, 삭제된 Root의 replay, 같은 키의 다른 대상 409, 다른 키 경합 410·세대 한 번 |
| 원자성 | 영향 inventory가 각 writer 경합 순서에서 요청 시점 기준으로 일치. Analysis 저장 실패, timeout, COMMIT 응답 유실의 rollback/복구 |
| 소비자 | 202의 현재 DTO와 진행 중·완료·실패 status polling, 오류·no-store·trace, 실제 Go unavailable의 Core fallback 부재 |

[Book 삭제와 동일 키 정본 시나리오](../TRADING_REVIEW_ACCEPTANCE.md)는 전체 purge와 실제 완료를 별도로 검증한다.
이 결정의 상태로 Analysis 부재·백업 복원·Worker·운영 활성화의 검증을 완료 처리하지 않는다.
