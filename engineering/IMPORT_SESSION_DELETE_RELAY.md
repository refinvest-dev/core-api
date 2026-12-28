# ImportSession 삭제 중계와 삭제 상태 호환성

[ADR-100 정책](../docs/trading-review/deletion/TRADING_REVIEW_DELETE_IMPORT_SESSION_POLICY.md)의 공개 `DELETE /trading-import-sessions/{importSessionId}`를
Go의 내부 `DELETE /internal/trading-review/v1/import-sessions/{sessionId}`(`deleteOwnerTradingImportSession`)에 연결한다.
[Member 권위](IMPORT_SESSION_DELETE_MEMBER_AUTHORITY.md)는 선행 변경이며, 구조는 [Raw-only 삭제 중계](RAW_DELETE_RELAY.md)를 따르되
ImportSession의 receipt·오류 계약을 다른 삭제와 섞지 않는다.

## Main 선택과 권한

- Core의 `trading-review.import-session-delete-proxy.enabled` 기본값은 `false`다(Go의 `importSessionDeleteEnabled`, 위임
  profile `IMPORT_SESSION_DELETE`와 같은 이름 계열). 선택하려면 owner-query runtime(`trading-review.owner-query-runtime.enabled`),
  TLS(`server.ssl.enabled`), 보호된 snapshot을 준비하고 `refinvest.trading-review.deletion-enabled=false`로 Core 삭제 Worker를
  중지해야 한다. 하나라도 어긋나면 부팅이 거절된다. 이 변경은 Worker 설정 값을 바꾸지 않고 요구 조건만 강제한다.
- 다른 operation의 설정(metadata, Account·Book·Raw-only 삭제, Upload 등)으로 이 중계가 선택되지 않고 반대도 같다. 위임은
  `IssueImportSessionDeleteDelegationService` 전용 발급만 쓴다(`aud=refinvest:trading-review:import:v1`,
  `scope=trading-review:import:session:delete`).
- Core Worker는 Account·Book·Raw-only 삭제와 공유되므로 중단 전에 각 scope의 새 요청과 기존 미완료 요청을 누가 처리할지
  확인한다([ADR-097](../docs/trading-review/deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)).

## 중계

- 컨트롤러는 선택된 경우에만 `ProxyImportSessionDeleteUseCase`를 쓴다. 이때 `DeleteTradingImportSessionUseCase`는 호출하지 않고
  Go 실패를 Kotlin 접수로 fallback하지 않는다. 미선택이면 기존 응답과 오류(잘못된 ID·키 누락은 `REQUEST_INVALID`)가 그대로다.
  `retry`와 GET은 바꾸지 않았다.
- Core는 인증과 CSRF(필터)를 처리한 뒤 query·body·Transfer-Encoding·trailer가 없고 `Idempotency-Key`가 하나인
  (`[A-Za-z0-9._~-]{1,128}`, 대소문자 원문 유지) 요청만 받는다. 요청 예산과 위임 기한 중 짧은 쪽 안에서 HTTPS DELETE를 **한 번**
  보낸다. 호출자 취소는 HTTP 교환까지만 전파한다.
- **ID 호환**: ADR-100은 ADR-098의 중계 규칙을 따른다. 기존 Spring `Long` 경로 변환이 받던 표기(`007`, `+7`, `0x7`)는 같은 값의
  canonical 십진수로만 내부에 보낸다. 0·음수·숫자가 아닌 값·`Long` 초과·`;` 경로 변형은 `400 REQUEST_INVALID`다.
- 공통부 `SubtreeDeleteRelay`·`SubtreeDeleteHttpTransport`·`SubtreeDeleteWebProxy`와 Call/Result 타입을 재사용하고, receipt·오류
  계약은 `DeletionSubtree.IMPORT_SESSION` 항목으로 분리했다.

## 응답·오류 변환

| Go 응답 | 공개 결과 |
|---|---|
| `202` ImportSession receipt | 상태·본문 원문을 `Cache-Control: no-store`로 전달 |
| `403 MEMBER_ACCESS_DENIED`, `404`, `410`, `500`, `400` 업무 오류, `503 AUTHORITY_UNAVAILABLE`·`TRADING_REVIEW_UNAVAILABLE`, `504 REQUEST_DEADLINE_EXCEEDED` | 원문 전달 |
| `409 IDEMPOTENCY_PAYLOAD_CONFLICT` | 원문 전달, `retryable:false` |
| `409 CONCURRENT_MODIFICATION` | 원문 전달, `retryable:true`(ImportSession·Raw-only에서만 허용) |
| `503 DELETE_IMPORT_SESSION_OUTCOME_UNKNOWN` | 원문 전달(`retryable:true`, 정해진 메시지). 호출자가 같은 대상·키로 확인하며 Core가 다시 쓰지 않는다 |
| 내부 `401`(`SERVICE_AUTHENTICATION_FAILED`·`USER_DELEGATION_INVALID`), `403 CALLER_NOT_ALLOWED`, 계약 밖 status·코드·본문·header | `502 UPSTREAM_SERVICE_ERROR` |
| 연결 종료·TLS·크기·예산 초과 | `502`(응답 유실), 예산 초과는 `504 REQUEST_DEADLINE_EXCEEDED`. 자동 재전송 없음 |

202 receipt는 `targetType=TRADING_IMPORT_SESSION`, `requestedScope`가 `IMPORT_SESSION_SUBTREE` 또는 보존된 legacy 표기
`IMPORT_SUBTREE`, 요청 ID와 일치하는 `targetId`를 확인한다. `REQUEST_TIME_SNAPSHOT`이면 Account·Book 0, Session 1,
artifact 2 이하이며 나머지 count는 실제 값을 그대로 둔다. 보존된 `LEGACY_PARTIAL`이나 snapshot 누락은 원 count를 바꾸지 않는다.

## 기존 상태 GET 호환

기존 `GET /trading-deletion-requests/{deletionRequestId}`의 경로·DTO는 바꾸지 않았다. 격리 PostgreSQL 테스트
(`PostgresTradingReviewStoreTest.deletionStatusReadsImportSessionAdmissionsStoredByGoThroughEveryStateAndLegacyScope`)가 Go가 저장하는
모양의 행(`TRADING_IMPORT_SESSION`, Session 1·artifact 2, `REQUEST_TIME_SNAPSHOT`)을 기존 조회 Use Case로 읽는다.
REQUESTED·PURGING_OBJECTS(체크포인트 일부)·COMPLETED·FAILED와 `IMPORT_SUBTREE` legacy 행에서 target·count·진행 상태를 확인하고
다른 owner는 `NOT_FOUND`임을 확인한다. 이 행은 테스트가 직접 넣은 것이며 Go 접수를 실행해 만든 것이 아니다.

## 검증

### 추가·수정한 테스트

- TLS fixture(`SubtreeDeleteHttpClientTest`): 경로·빈 body·키 원문·위임 header·trace, 정상·legacy receipt와 오류 원문 보존,
  잘못된 receipt·타 operation의 outcome code·잘못된 retryable·내부 403이 `502`로 바뀌고 요청이 한 번씩만 나가는지.
- MVC(`SubtreeDeleteProxyControllerTest`): 선택 시 status·본문·`no-store`·`Long.MAX_VALUE`·키 보존과 Kotlin 쓰기 차단,
  `007`·`+7`·`0x7`의 canonical 변환, 잘못된 ID·키·body의 `400`, 미선택 시 기존 응답·오류.
- Boot(`OwnerQueryBootTest`)·구조(`TradingApplicationStructureTest`): 독립 선택, Worker 중지·runtime 필수, 다른 선택과의 분리,
  트랜잭션 없는 relay 구조.
- 저장(`PostgresTradingReviewStoreTest`): 위 상태 GET 호환.

### 검증 결과

2026-12-20 Windows에서, 이 작업용 임시 PostgreSQL 17(`127.0.0.1:55432`, DB `refinvest_integration`)을 `*_TEST_JDBC_URL`로 가리켜
실행했다. 운영·공유 DB는 사용하지 않았다.

- `./gradlew verifyAggregateModuleBoundaries cleanTest test :app:bootJar --continue --no-build-cache --parallel --max-workers=4`:
  `verifyAggregateModuleBoundaries`가 `--parallel`에서 다른 모듈의 configuration을 lock 없이 resolve해 실패했고, 여기에 의존하는
  `:app:test`는 실행되지 않았다. CI는 `--parallel`을 쓰지 않는다.
- 이어서 `verifyAggregateModuleBoundaries`를 `--parallel` 없이 다시 실행해 통과했고, `:app:cleanTest :app:test`를 실행해 통과했다.
- `python -B scripts/verify-test-results.py --require-postgres`: 통과(33개 모듈, 923건, 실패·skip 0, PostgreSQL suite 11개 208건).
- `python -B -m unittest discover -s scripts -p test_verify_test_results.py`, `python -B scripts/check-doc-links.py --changed`,
  `git diff --check`: 통과. 인수 없는 전체 링크 검사는 Context 사본 `docs/`의 기존 broken 51건으로 실패하며 이 변경과 무관하다.

`verify-context-doc-sync.ps1`·`verify-contract-sync.ps1`은 `docs/`·OpenAPI snapshot과 Compute 호출을 바꾸지 않아 실행하지 않았다.

## 남은 일

- 브라우저 JWT·CSRF부터 Core 중계, Go 접수, Core 상태 GET, Worker 완료까지의 서비스 간 E2E는 이 변경 뒤에
  [integration#94](https://github.com/refinvest-dev/integration/pull/94)에서 로컬 Windows 격리 fixture의 12개 시나리오를 통과했다([증적](https://github.com/refinvest-dev/integration/blob/96720829e100274d6db1ba0e48d3e50168b700d6/evidence/import-session-deletion-main/2026-12-20-service-e2e.json)).
  브라우저 UI, 커밋 응답 유실·`409`·`504`, 동시 실행, Worker 중단·재시작 등 확인하지 않은 범위는 증적의 `notVerified`를 따른다.
- 운영 인계: Core 삭제 Worker 중단과 단일 쓰기 주체 전환([ADR-097](../docs/trading-review/deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)),
  Auth DDL의 운영 적용·Go role 부여, 운영 설정 적용은 별도다. 이 변경은 어떤 운영 DB·설정도 바꾸지 않았다.
