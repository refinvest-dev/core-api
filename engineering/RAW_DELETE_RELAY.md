# Raw-only 삭제 중계와 삭제 상태 호환성

[ADR-098 정책](../docs/trading-review/deletion/TRADING_REVIEW_RAW_DELETION_POLICY.md)과 [Context wire 후보](../docs/trading-review/deletion/drafts/TRADING_REVIEW_RAW_DELETION_WIRE_DRAFT.md)에 맞춰
공개 `DELETE /trading-source-artifacts/{artifactId}`를 Go의 내부 `DELETE /internal/trading-review/v1/source-artifacts/{artifactId}`
(`deleteOwnerTradingSourceArtifact`)에 연결한다. [Member 권위](RAW_DELETE_MEMBER_AUTHORITY.md)는 선행 변경이며,
구조는 [Account DELETE 중계](ACCOUNT_DELETE_RELAY.md)를 따르되 Raw-only의 receipt·오류 계약을 Account/Book과 섞지 않는다.

## Main 선택과 권한

- Core의 `trading-review.import-artifact-delete-proxy.enabled` 기본값은 `false`다(Go의 `importArtifactDeleteEnabled`, 위임
  profile `IMPORT_ARTIFACT_DELETE`와 같은 이름 계열). 선택하려면 owner-query runtime(`trading-review.owner-query-runtime.enabled`),
  TLS(`server.ssl.enabled`), 보호된 snapshot을 준비하고 `refinvest.trading-review.deletion-enabled=false`로 Core 삭제 Worker를
  중지해야 한다. 하나라도 어긋나면 부팅이 거절된다. 이 변경은 Worker 설정 값을 바꾸지 않고 요구 조건만 강제한다.
- 다른 operation의 설정(metadata, Account·Book 삭제, Upload 등)으로 이 중계가 선택되지 않고 반대도 같다. 위임은
  `IssueImportArtifactDeleteDelegationService` 전용 발급만 쓴다(`aud=refinvest:trading-review:import:v1`,
  `scope=trading-review:import:artifact:delete`).
- Go의 `importArtifactDeleteEnabled`·`deleteArtifactAllowed`와 Core Auth의 `artifact_delete_allowed`·Member 잠금 함수는 각자 준비한다.
  이 설정은 Raw-only DELETE만 선택하며, Core Worker는 Account·Book·ImportSession 삭제와 공유되므로 중단 전에 각 scope의 새 요청과 기존
  미완료 요청을 누가 처리할지 확인한다([ADR-097](../docs/trading-review/deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)).

## 중계

- 컨트롤러는 선택된 경우에만 `ProxyImportArtifactDeleteUseCase`를 쓴다. 이때 `DeleteTradingSourceArtifactUseCase`는 호출하지 않고
  Go 실패를 Kotlin 접수로 fallback하지 않는다. 미선택이면 기존 경로가 그대로다(`NumberUtils` 파싱, 키 누락은 `REQUEST_INVALID`).
- Core는 인증과 CSRF(필터)를 처리한 뒤 query·body·Transfer-Encoding·trailer가 없고 `Idempotency-Key`가 하나인
  (`[A-Za-z0-9._~-]{1,128}`, 대소문자 원문 유지) 요청만 받는다. 요청 예산과 위임 기한 중 짧은 쪽 안에서 HTTPS DELETE를 **한 번**
  보낸다(JDK 자동 재전송 금지 속성 거부 포함). 호출자 취소는 HTTP 교환까지만 전파한다.
- **ID 호환(Raw-only 한정)**: 정책은 기존 공개 경로의 유효한 숫자 표기를 같은 canonical ID로 중계하라고 정한다. 기존 Spring `Long` 경로 변환이
  받던 표기(`007`, `+7`, `0x7`)는 `NumberUtils`로 같은 값을 얻어 canonical 십진수로만 내부에 보낸다. 0·음수·숫자가 아닌 값·`Long` 초과·`;`
  경로 변형은 `400 REQUEST_INVALID`다. `Long.MAX_VALUE`는 손실 없이 전달한다. Account·Book 중계는 기존대로 canonical만 받으며 바꾸지 않았다.
  Go는 canonical 경로만 받으므로 내부 입력 검사는 그대로 엄격하다.
- 공통부 `SubtreeDeleteRelay`·`SubtreeDeleteHttpTransport`·`SubtreeDeleteWebProxy`와 Call/Result 타입을 재사용하고, receipt·오류 계약은
  `DeletionSubtree.RAW_ARTIFACT` 항목으로 분리했다. 타입 이름의 `Subtree`는 이 operation에는 어색하나 공유 포트 타입이라 바꾸지 않았다.

## 응답·오류 변환

| Go 응답 | 공개 결과 |
|---|---|
| `202` Raw-only receipt | 상태·본문 원문을 `Cache-Control: no-store`로 전달 |
| `403 MEMBER_ACCESS_DENIED`, `404`, `410`, `500`, `400` 업무 오류, `503 AUTHORITY_UNAVAILABLE`·`TRADING_REVIEW_UNAVAILABLE`, `504 REQUEST_DEADLINE_EXCEEDED` | 원문 전달 |
| `409 IDEMPOTENCY_PAYLOAD_CONFLICT` | 원문 전달, `retryable:false` |
| `409 CONCURRENT_MODIFICATION` | 원문 전달, `retryable:true`(이 operation에서만 허용, Account·Book 중계는 거부) |
| `503 DELETE_SOURCE_ARTIFACT_OUTCOME_UNKNOWN` | 원문 전달(`retryable:true`, 정해진 메시지). 호출자가 같은 대상·키로 확인하며 Core가 다시 쓰지 않는다 |
| 내부 `401`(`SERVICE_AUTHENTICATION_FAILED`·`USER_DELEGATION_INVALID`), `403 CALLER_NOT_ALLOWED`, 계약 밖 status·코드·본문·header | `502 UPSTREAM_SERVICE_ERROR` |
| 연결 종료·TLS·크기·예산 초과 | `502`(응답 유실), 예산 초과는 `504 REQUEST_DEADLINE_EXCEEDED`. 자동 재전송 없음 |

202 receipt는 `targetType=TRADING_SOURCE_ARTIFACT`·`requestedScope=RAW_ONLY`·요청 ID와 일치하는 `targetId`, `primaryPurgeStatus`·`backupPurgeStatus=NOT_APPLICABLE`,
`backupPurgeDueAt` 없음, `REQUEST_TIME_SNAPSHOT`이면 count가 artifact 1·나머지 0임을 검증한다. 보존된 `LEGACY_PARTIAL`이나 snapshot 누락은 원 count를 그대로 둔다.
공개 오류는 `code/message/traceId/retryable` 네 필드다.

## 기존 상태 GET 호환

기존 `GET /trading-deletion-requests/{deletionRequestId}`의 경로·DTO는 바꾸지 않았다. 격리 PostgreSQL 테스트
(`PostgresTradingReviewStoreTest.deletionStatusReadsRawOnlyAdmissionsStoredByGoThroughEveryStateAndLegacyShape`)가 Go의 접수 SQL과 같은 모양의 행
(`TRADING_SOURCE_ARTIFACT`/`RAW_ONLY`, artifact 1·나머지 0, `REQUEST_TIME_SNAPSHOT`, `backup_purge_due_at` 기록)을 기존 조회 Use Case로 읽는다.
REQUESTED·PURGING_OBJECTS(체크포인트 일부)·COMPLETED·FAILED·snapshot 컬럼 없는 legacy 행에서 target·count·원본 객체와 Compute 진행 상태를 확인하고,
primary·backup purge가 `NOT_APPLICABLE`이며 다른 owner는 `NOT_FOUND`이고 조회가 행을 바꾸지 않음을 확인한다.
공개 응답 DTO도 Raw의 `NOT_APPLICABLE` backup에서는 `backupPurgeDueAt`을 내지 않는다.

## 검증

### 검증 결과

로컬에서 CI와 같은 `./gradlew verifyAggregateModuleBoundaries cleanTest test :app:bootJar --continue --no-build-cache --no-daemon --max-workers=2`를
loopback 임시 PostgreSQL 17(포트 55432, 새 data 디렉터리, 기존 사용자 DB 미사용)에 `*_TEST_JDBC_URL`을 맞춰 실행해 통과했다.
읽을 수 있는 163개 test report에서 864개 테스트, skip·실패 0이다(PostgreSQL 테스트 포함, `PostgresTradingReviewStoreTest` 81개 skip 0).
`scripts/verify-test-results.py --require-postgres`는 로컬 Windows에서 기존 backtest 보고서의 해시 축약 파일명을 열지 못해 실행을 끝내지 못했으며
이 변경과 무관하다(CI Linux에서 확인한다). 다음은 이 변경이 추가·수정한 테스트다.


- TLS fixture(`SubtreeDeleteHttpClientTest`): 경로·빈 body·키 원문·위임 header·trace, Raw receipt 4종(진행·완료·legacy·snapshot 누락)과 오류 11종 원문 보존,
  잘못된 receipt·타 operation의 outcome code·잘못된 retryable·내부 401/403이 `502`로 바뀌고 요청이 정확히 한 번만 나가는지,
  Book·Account 클라이언트가 `CONCURRENT_MODIFICATION`을 계속 거부하는지.
- MVC(`SubtreeDeleteProxyControllerTest`): 선택 시 status·본문·`no-store`·`Long.MAX_VALUE`·키 대소문자 보존과 Kotlin 쓰기 차단,
  `007`·`+7`·`0x7`의 canonical 변환과 잘못된 ID·키·body·query의 `400`, 실패 종류별 공개 오류 네 필드,
  미선택 시 기존 응답·키 누락 오류.
- Boot(`OwnerQueryBootTest`)·구조(`TradingApplicationStructureTest`): 독립 선택, Worker 중지·runtime 필수, 다른 deletion 선택과의 분리, 트랜잭션 없는 relay 구조.

## 남은 일

- 실제 브라우저 JWT·CSRF부터 Core 중계, Go 접수, Core 상태 GET, Worker 완료까지의 서비스 간 E2E는 이 변경에서 하지 않았다
  (integration 저장소의 후속).
- 운영 인계: Core 삭제 Worker 중단과 단일 쓰기 주체 전환([ADR-097](../docs/trading-review/deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)),
  Auth DDL의 운영 적용·Go role 부여, 운영 설정 적용은 별도다. 이 변경은 어떤 DB·운영 설정도 바꾸지 않았다.
- ImportSession 삭제와 ARCHIVED 부모 아래의 신규 Raw-only 접수는 범위 밖이다.
