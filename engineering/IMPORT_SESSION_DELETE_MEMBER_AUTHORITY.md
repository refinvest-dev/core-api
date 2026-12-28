# ImportSession 삭제의 Core Member 권위

[ADR-100](../docs/trading-review/deletion/TRADING_REVIEW_DELETE_IMPORT_SESSION_POLICY.md)의 공개 `DELETE /trading-import-sessions/{importSessionId}`
(내부 `deleteOwnerTradingImportSession`)에 필요한 Core Auth의 전용 발급·현재 권위 검사·Member 잠금 함수를 연결했다.
ADR-100 적용 순서의 첫 단계다. [Raw-only 삭제](RAW_DELETE_MEMBER_AUTHORITY.md)·[검증 접수](IMPORT_VALIDATE_MEMBER_AUTHORITY.md)와
같은 구조이며 그 권한을 이 operation에 상속하지 않는다. Core 중계(Preparation·HTTP client·컨트롤러 분기·오류 변환),
Core의 기존 ImportSession 삭제 동작과 삭제 Worker 설정은 이 변경에 없다.

## 이름과 고정 값

| 항목 | 값 |
|---|---|
| 위임 profile | `OwnerQueryDelegationProfile.IMPORT_SESSION_DELETE` (쓰기) |
| audience · scope | `refinvest:trading-review:import:v1` · `trading-review:import:session:delete` |
| 발급 | `IssueImportSessionDeleteDelegationUseCase` / `IssueImportSessionDeleteDelegationService` |
| caller 권한 | `auth_authority_callers.import_session_delete_allowed BOOLEAN NOT NULL DEFAULT FALSE` (`core-api`) |
| Member 잠금 함수 | `lock_trading_import_session_delete_member(target_member_id bigint, approved_revision bigint) → boolean` |

audience와 scope는 ADR-100이 채택한 값이다. 함수와 caller 권한 이름은 ADR-100이 wire 후보에서 정하도록 남겼고 Context에
해당 후보 문서가 아직 없어, Core의 기존 명명(`lock_trading_<operation>_member`, `<operation>_allowed`)으로 정했다.
Go 접수는 잠금 함수를 호출자가 주입하는 구조라 이 이름을 아직 참조하지 않는다. Context에 이름을 기록하는 것은 후속이다.

## 구현

- `IssueImportSessionDeleteDelegationService`는 인증된 Member에서 subject를 얻고 audience와 scope를 profile로 고정한다.
  호출자가 scope를 고르지 않는다. TTL·signer·`act.sub=core-api`는 기존 발급기를 따른다.
- 프로필 enum이 Member Authority HTTP의 scope 허용 목록이다. 새 scope를 등록하면 `JdbcMemberAuthorityReader`가
  `core-api`의 `import_session_delete_allowed`와 현재 Member·caller·서명 키·폐기 상태·시간 창을 함께 대조하고, 승인 응답은
  원 위임의 hash·identity·audience·scope와 Member revision에 결속된다.
- 기본은 거부다. `import_session_delete_allowed`가 꺼져 있으면 같은 audience의 생성·단건·목록·업로드·검증·Raw-only 삭제 권한과
  Account·Book 삭제 권한이 모두 켜져 있어도 이 scope는 비활성이다. 반대로 이 권한만으로는 다른 scope가 열리지 않는다.
- 새 권위 schema(`member-authority-candidate.sql`)는 컬럼을 포함한다. 기존 schema는
  [권한 컬럼 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-session-delete-permission-candidate.sql)를
  검토 후 명시 적용한다. 컬럼이 없으면 이 scope는 "권위 확인 불가" 오류로 보수적으로 실패하고 다른 scope는 기존 조회를 쓴다.
- [Auth 소유 잠금 함수 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-session-delete-candidate.sql)는
  정상 primary의 준비된 정책 행, `core-api`·`trading-review-api` caller 행, Member 행을 이 순서로 `FOR SHARE`로 잠그며 읽기만 한다.
  Member 차단·caller 비활성·`import_session_delete_allowed` 꺼짐·Go 쪽 `authority` 꺼짐은 `FALSE`, 정책 미준비·standby·Member 누락·
  revision 불일치·잘못된 인자는 `NULL`, 현재 허용과 revision 일치는 `TRUE`다. 잠금은 호출한 Go 접수 Tx가 끝날 때까지 유지되므로
  위임 발급 뒤의 caller 권한 회수도 접수 Tx에서 `FALSE`가 된다.
  [PostgreSQL 행 잠금](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS)
- 함수 후보는 `PUBLIC`의 EXECUTE를 회수한다. 신뢰할 수 있는 Auth schema에 설치하고 같은 트랜잭션에서 지정한 Go role에
  schema `USAGE`와 함수 `EXECUTE`만 부여한다(후보 파일 머리말의 주석 예시). Go role에 Auth 테이블 권한은 필요 없다.
  [PostgreSQL SECURITY DEFINER 지침](https://www.postgresql.org/docs/17/sql-createfunction.html#SQL-CREATEFUNCTION-SECURITY)

두 SQL은 Auth의 명시 설치 자산이며 이 변경은 어느 운영·공유 DB에도 적용하지 않았다.

## 검증

실행한 검증:

- `IssueImportSessionDeleteDelegationServiceTest`: 고정 profile·인증 Member·고유 jti·60초 TTL, 인증 principal 없이는 서명하지 않음.
- `AccountListProfileTest`: 모든 profile의 서명 round trip에 새 profile의 audience·scope를 포함하고, 다른 profile 토큰의 scope를
  `trading-review:import:session:delete`와 채택하지 않은 `trading-review:import:delete`로 바꿔 만든 위조가 검증에서 거부됨.
- [격리 PostgreSQL 테스트](../app/src/test/kotlin/com/refinvest/PostgresMemberAuthorityTest.kt)의 `ImportSession deletion ...` 5건:
  - scope 교차: 기존 schema의 컬럼 부재 보수적 실패와 명시 후보 적용 후 기본 거부, 검증·Raw-only 삭제·Upload·Import 생성/단건/목록·
    Account/Book 삭제 grant가 모두 켜져도 비활성이고, 이 grant만 켜면 이 scope만 활성임.
  - 서명 토큰에 결속된 HTTP 응답(`tokenSha256`·`sub`·`actor`·`aud`·`scope`·`policyRevision`), Member 차단 후 비활성.
  - 함수: `import_session_delete_allowed`만 평가하는지, `core-api` ingress 꺼짐·Go `authority` 꺼짐은 `FALSE`,
    revision 불일치·Member 누락·잘못된 인자·`ready=false`는 `NULL`.
  - Member 차단·재허용과 접수의 두 커밋 순서, caller 권한 철회가 열린 접수 Tx 종료까지 대기하는지.
  - Auth 테이블 권한 없이 함수 EXECUTE만으로 호출 가능하고 `PUBLIC`은 실행할 수 없음.

실행 환경과 결과(2026-12-20, Windows):

- 로컬의 임시 PostgreSQL 17 클러스터(`127.0.0.1:55432`, DB `refinvest_integration`, CI 전용 credential)를 `*_TEST_JDBC_URL`로 가리켰다.
  운영·공유 DB는 사용하지 않았다.
- `./gradlew verifyAggregateModuleBoundaries cleanTest test :app:bootJar --continue`: 첫 실행은 `:app`의
  `ComputeHttpTimeoutTest.pollingTimesOutBeforeHeadersAndDuringBodyDelivery` 1건이 `SocketException`으로 실패했다.
  그 테스트를 단독으로, 이어서 `:app:test` 전체를 다시 실행해 통과했다. 이 변경은 Compute HTTP 코드를 바꾸지 않는다.
- `python -B scripts/verify-test-results.py --require-postgres`: 통과(33개 모듈, 917건, 실패·skip 0, PostgreSQL suite 11개 207건).
  `PostgresMemberAuthorityTest`는 48건 모두 실행됐다.
- `python -B -m unittest discover -s scripts -p test_verify_test_results.py`, `python -B scripts/check-doc-links.py --changed`: 통과.

실행하지 않은 검증: 운영·공유 DB 적용, 실제 Go Main/Tx와의 결합, Core 중계, 서비스 E2E는 이 변경의 범위가 아니다.
`verify-context-doc-sync.ps1`·`verify-contract-sync.ps1`은 `docs/`·OpenAPI snapshot과 Compute 호출을 바꾸지 않아 실행하지 않았다.

위 테스트는 격리 fixture의 증거이며 운영 활성화·실제 서비스 수용의 증거가 아니다.

## 남은 일

- Go HTTP·Main([trading-review-api#257](https://github.com/refinvest-dev/trading-review-api/pull/257)), Core [DELETE 중계와 상태 호환](IMPORT_SESSION_DELETE_RELAY.md),
  서비스 E2E([integration#94](https://github.com/refinvest-dev/integration/pull/94))는 후속 변경에서 연결했다. Go의 접수 Tx는 위 잠금 함수를 호출한다.
- 함수·권한 이름의 Context 기록.
- Auth DDL(컬럼·함수)의 운영 적용, Go runtime role의 USAGE·EXECUTE 부여, 단일 쓰기 주체 전환
  ([ADR-097](../docs/trading-review/deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)).
