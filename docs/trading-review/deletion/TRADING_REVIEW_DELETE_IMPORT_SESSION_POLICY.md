# ImportSession 삭제의 위임·접수·완료 정책

[ADR-100](../../DECISIONS.md#adr-100--importsession-deletion-delegation-and-completion)은 Go가 소유하는
`DeleteTradingImportSession`에 적용한다. 공개 `DELETE /trading-import-sessions/{importSessionId}`와
`GET /trading-deletion-requests/{deletionRequestId}`는 [기존 API](../TRADING_REVIEW_API.md)를 따른다.
공개·내부 OpenAPI와 Member Authority에 반영했다. 구현과 수용 상태는 각 구현 저장소의 상태 문서에서 확인하며
운영 활성화는 후속이다.

삭제 범위와 보관은 [데이터 수명주기 §6~8](../TRADING_DATA_LIFECYCLE.md#6-사용자-삭제-의미), 제공 범위와 운영 전환은
[ADR-097](TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)을 바꾸지 않는다. 이 문서는 ADR-097이 구현 전으로 미룬
내부 위임·오류·접수 조건을 정한다. Retry와 quality report는 포함하지 않는다.

## 채택한 선택

| # | 선택 | 결정 | 근거 |
|---|---|---|---|
| 1 | 위임 scope | `trading-review:import:session:delete` | 기존 초안의 `trading-review:import:delete`는 원본 삭제 `…:artifact:delete`와 범위가 구분되지 않는다. |
| 2 | 신규 접수의 부모 상태 | Account·Book 모두 ACTIVE | 현재 Core·ADR-098과 같다. ARCHIVED 부모 아래 접수 확대는 별도 제품 정책으로 검토한다. |
| 3 | 다른 Session의 Revision이 대상 기록에 의존 | 접수를 커밋하지 않고 `500 INTERNAL_ERROR` | ADR-101을 지키는 Writer가 만들 수 없는 상태다. 아래 [종속 범위](#종속-범위와-최신-포인터) 참조. |
| 4 | 손상된 매핑 | `500 INTERNAL_ERROR` | ADR-094·098과 같다. 현재 Core는 `404`이므로 전환 전에 남은 매핑과 원 요청을 대조한다. |

## 내부 HTTP와 Member 권위

| 항목 | 계약 |
|---|---|
| Go 경로와 operation | `DELETE /internal/trading-review/v1/import-sessions/{sessionId}`, `deleteOwnerTradingImportSession` |
| 위임 프로필 | `typ=refinvest-user-delegation+jwt`, `aud=refinvest:trading-review:import:v1`, `scope=trading-review:import:session:delete`를 정확히 확인한다. 기존 Import의 RS256·키·TTL 규칙을 따른다. |
| 호출자 허용 | Go ingress와 Core Member Authority에 같은 operation을 각각 등록한다. 기본값은 거부다. 초기 호출자는 `core-api`이며 서비스 인증의 주체와 `act.sub`가 일치해야 한다. 원본 artifact·Book·Account 삭제 권한이나 Session 조회 권한으로 호출할 수 없다. |
| 입력 | canonical 양수 int64 십진 ID와 ASCII `[A-Za-z0-9._~-]` 1~128자의 단일 `Idempotency-Key`를 받는다. query와 body는 없으며 owner·scope·generation은 서버가 결정한다. |

Core의 인증·CSRF·숫자 ID 정규화·응답 중계, 자동 재전송과 Kotlin 쓰기 fallback 금지, 그리고 접수 Tx의 Member 정책 행
공유 잠금과 revision 검증은 [ADR-098의 같은 절](TRADING_REVIEW_RAW_DELETION_POLICY.md#내부-http와-member-권위)을 따른다.
현재 권위 검증은 최초 접수, 원 키 재호출, 새 키 결속에 모두 적용한다. Core Auth의 잠금 함수와 caller 권한은
원본 삭제와 별개로 두며 이름은 아래와 같다.

### 구현된 이름

Core와 Go가 이미 구현한 이름을 기록한다. 하나라도 바꾸면 이 표와 Core·Go를 함께 맞춘다. wire에는 드러나지 않으므로
OpenAPI에 옮기지 않는다. 기본값은 모두 거부 또는 비활성이며, 이 기록은 운영 적용이나 활성화를 뜻하지 않는다.

| 항목 | 이름 | 소유 |
|---|---|---|
| Member 잠금 함수 | `lock_trading_import_session_delete_member(target_member_id bigint, approved_revision bigint) → boolean` | [Core Auth](https://github.com/refinvest-dev/core-api/blob/7ac06a69bb7e5f5963f4987620066ee08d9983c3/auth/adapter/persistence/src/main/resources/sql/member-authority-import-session-delete-candidate.sql) |
| caller 권한 컬럼 | `auth_authority_callers.import_session_delete_allowed` | Core Auth |
| 위임 profile | `IMPORT_SESSION_DELETE` | Core Auth |
| Core 중계 선택 | `trading-review.import-session-delete-proxy.enabled` | Core |
| Go 접수 선택 | owner 구성의 `importSessionDeleteEnabled` | Go |
| Go caller 허용 | owner 구성의 `callers[].deleteImportSessionAllowed` | Go |
| Go Worker | `TRADING_REVIEW_WORKER_MODE=import-session-deletion`, 설정 접두어 `TRADING_REVIEW_IMPORT_SESSION_DELETE_` | [Go](https://github.com/refinvest-dev/trading-review-api/blob/3fe1b5a080a5642271d27cca440cf2e3e86399c6/internal/platform/config/deletion_worker.go) |

잠금 함수의 `true`는 접수 계속, `false`는 명시 거절인 `403 MEMBER_ACCESS_DENIED`, `NULL`과 호출 오류는 권위를 확정할 수
없는 `503 AUTHORITY_UNAVAILABLE`이다. 요청 취소와 기한 초과는 각각의 의미를 유지한다. Core 중계를 켜려면
`refinvest.trading-review.deletion-enabled=false`여야 한다.

## 접수, 원 키와 요청 영수증

원 namespace `(owner, deleteTradingImportSession, key)`와 fingerprint를 유지한다. Fingerprint는 canonical Session ID
한 필드의 `decimal(byte length) + NUL + UTF-8 bytes`에 대한 SHA-256 소문자 hex다.
현재 권위와 namespace를 확인한 후, 대상 조회에 앞서 키의 기존 결속을 판단한다.

| 입력과 영속 상태 | 결과 |
|---|---|
| 같은 키·같은 대상에 온전한 매핑이 있음 | 보존된 owner·target type·ID·scope를 확인하고 원 요청의 현재 상태를 `202`로 반환한다. Session이나 부모 행이 제거된 뒤에도 적용한다. |
| 같은 키·다른 유효 ID | 대상 존재 여부를 조회하기 전에 `409 IDEMPOTENCY_PAYLOAD_CONFLICT`를 반환한다. |
| 새 키·같은 대상의 원 요청이 있음 | 새 키를 원 요청에 영속 결속하고 같은 영수증을 `202`로 반환한다. 동시 접수에서도 원 요청은 하나다. |
| 매핑·원 요청 연결이 손상됨 | `500 INTERNAL_ERROR`. 키를 재할당하거나 원 요청을 재생성하지 않는다. |
| 새 키·새 대상 | 현재 저장 관계와 Guard를 검증한 뒤 한 Tx에서 접수한다. |

과거 `IMPORT_SUBTREE`와 현재 `IMPORT_SESSION_SUBTREE`는 같은 논리적 범위로 대조한다. 신규 요청은
`IMPORT_SESSION_SUBTREE`를 저장하고 기존 요청의 표기는 바꾸지 않는다. 원 요청의 ID·generation·요청 시각·count와
provenance는 보존한다. `COMPLETED`와 `FAILED`도 같은 요청 ID의 `202`이며 재호출은 삭제를 다시 실행하지 않는다.
terminal 실패의 복구는 별도 remediation으로 처리한다.

최초 접수는 `Session → Book → Account`를 서버의 저장 관계로 따라가며 잠금 아래 다시 확인한다.

| 새 대상의 상태 | 결과 |
|---|---|
| 대상이 없거나 다른 owner | 구분하지 않는 `404 RESOURCE_NOT_FOUND` |
| 소유한 Session이고 Account·Book이 ACTIVE이며 삭제로 차단되지 않음 | 접수. Session 상태는 `RECEIVED`·`VALIDATING`·`ACCEPTED`·`REJECTED`·`PROCESSING_FAILED`를 모두 허용한다. |
| 소유한 대상이지만 부모가 ACTIVE가 아니거나 삭제로 차단됨 | `410 RESOURCE_DELETED` |
| 저장된 소유·부모 관계가 어긋남 | `500 INTERNAL_ERROR` |

하나의 실제 Tx에서 다음을 함께 저장한다. 하나라도 실패하면 전체를 rollback한다.

- Session과 두 원본의 접근·업로드·검증·재시도·grant 차단, Session 삭제 generation 증가와 tombstone
- `TRADING_IMPORT_SESSION / IMPORT_SESSION_SUBTREE` DeletionRequest, 원 매핑, 필수 checklist
- 요청 시점 count와 정리할 원본·실행·dispatch·Revision의 identity
- Analysis·재처리 소유자가 만든 inventory와 차단

count는 Account·Book 0, Session 1이며 나머지는 아직 존재하는 논리 identity별로 한 번 센다.
`snapshotStatus=REQUEST_TIME_SNAPSHOT`이다. Analysis·재처리의 빈값·미확인·미구현을 0으로 기록하지 않는다.
`VALIDATING` Session을 `PROCESSING_FAILED`로 바꾸지 않는다. 그 전이는 Session이 남는 원본 삭제의 규칙이며,
Session 삭제는 정상 조회를 차단하고 늦은 결과를 generation 검사로 폐기한다.
Run의 불변 `sourceDeletionGeneration`은 덮어쓰지 않는다.

## 종속 범위와 최신 포인터

정리 대상 Revision은 다음의 합집합이다.

1. 대상 Session이 만든 Revision
2. 대상 Session의 evidence에 묶인 canonical record 행을 membership에 포함한 Revision
3. 위 Revision을 lineage 부모로 둔 descendant. 더 늘어나지 않을 때까지 2와 3을 적용한다.

정리 대상 Revision은 manifest·membership·derived data까지 전체를 제거하며 membership을 고쳐 남기지 않는다.
다른 Session의 evidence로 저장된 record와, 이 합집합에 들지 않은 Session·Revision은 보존한다.

판정과 정리는 [ADR-101](../../DECISIONS.md#adr-101--canonical-record-rows-per-source-evidence)의 record key를 따른다.
`recordId`만으로 행을 찾지 않고 `sourceEvidenceSnapshotId`를 함께 비교한다. 다른 Session에 같은 거래가 있어 `recordId`가
같아도 종속이 아니며, 그 record와 Revision은 보존한다.

정상 데이터에서는 1만 생긴다. ADR-101은 record 행을 Session마다 다른 evidence에 묶고, Revision은 자기 Session의 행만
참조한다. 재처리 descendant는 아직 발행되지 않는다.

그래도 접수는 2와 3을 검사한다. 다른 Session의 Revision이 발견되면 접수를 커밋하지 않고 `500 INTERNAL_ERROR`로
처리하며 운영 조사 대상으로 남긴다. 그 Revision만 조용히 남기거나, 만든 Session을 설명 없이 빈 상태로 만들지 않기 위해서다.
재처리 발행처럼 여러 Session의 결과를 잇는 기능을 활성화하기 전에, Revision이 정리된 다른 Session의 상태와 응답을 먼저
정하고 이 규칙을 대체한다.

Book의 최신 Revision 포인터는 primary 정리와 같은 Tx에서 Book 잠금 아래 갱신한다. 포인터가 정리 대상을 가리킬 때만
남은 Revision 중 `revisionNumber`가 가장 큰 것 또는 null로 바꾼다. 접수 뒤 다른 Session이 발행한 최신 포인터는 유지한다.
접수부터 정리까지 Book 응답에 기존 포인터 ID가 보일 수 있으나 해당 Revision과 종속 결과의 조회는 접수 시점부터 차단한다.

## 공개 응답과 접수 deadline

| 상태 | 코드 또는 의미 |
|---|---|
| 202 | 커밋한 접수 또는 현재 권한으로 확인한 원 요청의 기존 `DeletionRequest` DTO |
| 400 | `REQUEST_INVALID`, `IDEMPOTENCY_KEY_INVALID` |
| 401 | `AUTHENTICATION_REQUIRED` |
| 403 | `CSRF_VALIDATION_FAILED`, `MEMBER_ACCESS_DENIED` |
| 404 | `RESOURCE_NOT_FOUND` |
| 409 | `IDEMPOTENCY_PAYLOAD_CONFLICT` 또는 롤백이 확인된 재시도 가능 경합의 `CONCURRENT_MODIFICATION` |
| 410 | `RESOURCE_DELETED` |
| 500 | `INTERNAL_ERROR` |
| 502 | `UPSTREAM_SERVICE_ERROR` |
| 503 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE`, `DELETE_IMPORT_SESSION_OUTCOME_UNKNOWN` |
| 504 | `REQUEST_DEADLINE_EXCEEDED` |

공개 오류는 기존 `code/message/traceId/retryable` 네 필드를 사용한다. 커밋 응답 유실은 같은 primary의 원 namespace
직렬화와 영수증으로 확인한다. 끝내 확인할 수 없으면 `503 DELETE_IMPORT_SESSION_OUTCOME_UNKNOWN`과 `retryable: true`,
메시지 `가져오기 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 가져오기로 다시 시도해 주세요.`를 반환한다.
`502/503/504`나 연결 종료 뒤에는 유효한 인증과 같은 대상·키로 결과를 확인한다. 접수 deadline과 Worker timeout의 분리,
24시간 live purge SLA의 기준 시각, 기존 상태 GET의 호환 조건은
[ADR-098](TRADING_REVIEW_RAW_DELETION_POLICY.md#공개-응답과-접수-deadline)과 같다.

## Worker 완료와 겹치는 삭제

Worker는 접수 때 고정한 범위와 유효한 lease를 사용하고 Compute·Object Storage 호출은 DB Tx 밖에서 수행한다.
`COMPLETED`에는 여섯 항목의 실제 부재가 모두 필요하다.

| 순서 | 항목 | 확인할 부재 |
|---|---|---|
| primary 정리 전 | `COMPUTE_RUNTIME`, `TEMPORARY_COPIES` | 모든 Normalization 실행의 `ABSENT`, 업로드·Run·원본 임시 사본 |
| primary 정리 | `PRIMARY_DATA`, `DERIVED_RESULTS` | Session·원본 metadata·evidence·종속 Revision과 기여 record, 종속 Analysis·재처리 결과와 파일 |
| 객체 정리 | `RAW_OBJECTS`, `RAW_KEYS` | 두 원본 객체와 키·접근 수단 |

취소 응답, lease 만료, TTL, 원격 `404`만으로 완료하지 않는다. 폐기 ACK처럼 거래 내용이 없는 전달 control은 primary 정리 뒤에도
전송을 마칠 때까지 남을 수 있다. [Runtime 부재 계약](../compute-protocol/TRADING_RUNTIME_DELETION.md)

- **먼저 접수된 원본 삭제:** Session 삭제를 막지 않는다. Session 요청은 원본 요청이 완료되거나 그 remediation이 완료될 때까지
  primary 정리를 보류하고, 같은 자원 identity와 실제 부재가 확인된 증거만 사용한다. 원본 요청은 Session 요청을 기다리지 않는다.
- **나중에 접수된 원본 삭제:** 새 대상이면 Session 차단에 따라 `410`이다. 보존된 원본 요청의 재호출은 ADR-098을 따른다.
- **나중에 접수된 Book·Account 삭제:** 상위 요청이 Session 요청의 증거를 기다리고 대조한다. Session 요청의 ID·count·상태를
  상위 요청으로 바꾸거나 대신 완료하지 않는다. [ADR-094](TRADING_REVIEW_DELETE_BOOK_POLICY.md) ·
  [ADR-096](TRADING_REVIEW_DELETE_ACCOUNT_POLICY.md)
- **발행과의 경합:** 발행이 먼저 커밋하면 그 Revision을 접수 범위에 포함한다. 접수가 먼저 커밋하면 발행을 폐기한다.

Claim, 의존 관계 저장, 실제 SQL 잠금 순서는 Go 저장 설계에서 검증한다.

## 수용 조건과 적용 순서

[삭제 시나리오](../TRADING_REVIEW_ACCEPTANCE.md#tr-acc-delete-009--delete-during-normalization)
`TR-ACC-DELETE-009/011/012/013`에 다음 증거를 연결한다.

- 전용 권한의 교차 사용 거절, Member 차단과 접수의 양쪽 커밋 순서, 재호출에서 현재 권위 확인, 실제 Core 중계와 기존 상태 GET.
- 다섯 Session 상태의 접수, 원 키·새 키의 동일 대상 경합, 타 대상 키 충돌, legacy scope 표기와 count 보존, 접수 Tx 롤백과
  커밋 응답 유실 복구.
- 업로드·검증·grant·발행과의 양쪽 커밋 순서, 앞선 원본 삭제와 뒤따른 Book·Account 삭제, Worker 중단·재시작·부분 실패.
- 같은 Book의 다른 Session·Revision 보존, 최신 포인터의 이전 Revision·null·변경 없음 세 경우, 다른 Session의 종속 Revision 탐지.
- [같은 거래가 겹치는 두 Session](../TRADING_REVIEW_ACCEPTANCE.md#tr-acc-import-018--overlapping-new-import-remains-a-separate-revision) 중
  하나를 삭제한 뒤 남은 Revision의 record·evidence가 온전하고 `ledgerContentHash`가 다시 계산되는지 확인한다.

적용 순서는 Core Auth 권한·잠금 후보 → Go 저장 설계 → Go 접수 → Go Worker → HTTP·Main → Core 중계 →
실제 서비스 E2E다. 각 단계의 전용 operation은 기본 비활성으로 시작한다.
Analysis·재처리의 영속 모델을 활성화하려면 그 소유자의 inventory·차단·정리가 이 Tx와 완료 판정에 먼저 참여해야 한다.
Session 삭제의 정리는 ADR-101의 migration·발행 Writer·Analytics 입력 Reader와 함께 전환한다.
운영 전환은 [ADR-097](TRADING_REVIEW_DELETION_HANDOFF_POLICY.md#운영-인계-순서)의 조건을 따른다.

## OpenAPI 반영과 소비자 검증

[공개 DELETE](../../../openapi/core-api.yaml), [내부 Import DELETE](../../../openapi/drafts/trading-review-import.yaml)와
[Member Authority](../../../openapi/drafts/trading-review-member-authority.yaml)에 반영했다. 기존 공개 스펙에 빠진 `410`은 실제
Core의 차단 응답을 명시하고, `500/502/503/504`는 Go 위임의 오류와 결과 미확정을 표현한다. 공개·내부 `202`는 같은
ImportSession 타입의 기존 DeletionRequest를 반환한다. 신규 count는 Account·Book 0, Session 1, 원본 최대 2이며
나머지는 요청 시점의 실제 수다. legacy의 부분·누락 count와 `IMPORT_SUBTREE` 표기는 그대로 허용한다.
공유 상태 GET의 경로나 DTO는 그대로다.

공개 경로의 숫자 ID 표기 호환, 키 원문 보존, 내부 인증 오류의 `502` 변환과 재시도 구분은
[ADR-098의 소비자 확인 항목](TRADING_REVIEW_RAW_DELETION_POLICY.md#openapi-반영과-소비자-검증)을 같은 방식으로 검증한다.
정적 검사는 schema·예제·exact scope와 교차 프로필·오류 상태를 확인한다. snapshot 전파와 실제 동작은 후속이다.
