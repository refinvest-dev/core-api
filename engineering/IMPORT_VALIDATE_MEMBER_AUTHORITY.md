# Import validate의 Core Member 권위

[Context Import validate wire 후보](https://github.com/refinvest-dev/context/blob/359f9e8270c4653e586ac29327bf8b6589cdda9a/docs/TRADING_REVIEW_IMPORT_VALIDATE_WIRE_DRAFT.md)(Core `docs/` snapshot에는 아직 없다)와
[ADR-099](../docs/trading-review/import/TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md)의 공개 `POST /trading-import-sessions/{importSessionId}/validation`
(내부 `validateOwnerTradingImportSession`)에 필요한 Core Auth의 전용 발급·현재 권위 검사·Member 잠금 함수를 연결했다.
[Raw-only 삭제](RAW_DELETE_MEMBER_AUTHORITY.md)·[Account 삭제](ACCOUNT_DELETE_MEMBER_AUTHORITY.md)와 같은 구조이며 그 권한을
이 operation에 상속하지 않는다. Core 중계(Preparation·HTTP client·컨트롤러 분기·오류 변환), Core의 기존 Validate 동작,
Normalization Worker·Retry는 이 변경에 없다.

## 이름과 고정 값

| 항목 | 값 |
|---|---|
| 위임 profile | `OwnerQueryDelegationProfile.IMPORT_VALIDATE` (쓰기) |
| audience · scope | `refinvest:trading-review:import:v1` · `trading-review:import:validate` |
| 발급 | `IssueImportValidateDelegationUseCase` / `IssueImportValidateDelegationService` |
| caller 권한 | `auth_authority_callers.import_validate_allowed BOOLEAN NOT NULL DEFAULT FALSE` (`core-api`) |
| Member 잠금 함수 | `lock_trading_import_validate_member(target_member_id bigint, approved_revision bigint) → boolean` |

컬럼·함수 이름과 함수 본문 형태(선택지 A, Raw-only 형)는 Context 후보 문서의 권장안 그대로다. Core에서 바꾸지 않았다.
함수 이름은 Go 격리 fixture(`import_validate_test.go`)와 같다. 컬럼 이름은 후보가 새로 제안한 것이며 Go 설정 key
`validateImportAllowed`와는 별개의 설정이다.

## 구현

- `IssueImportValidateDelegationService`는 인증된 Member에서 subject를 얻고 audience와 scope를 profile로 고정한다.
  호출자가 scope를 고르지 않는다. TTL·signer·`act.sub=core-api`는 기존 발급기를 따른다.
- 프로필 enum이 Member Authority HTTP의 scope 허용 목록이다. 새 scope를 등록하면 `JdbcMemberAuthorityReader`가
  `core-api`의 `import_validate_allowed`와 현재 Member·caller·서명 키·폐기 상태·시간 창을 함께 대조하고, 승인 응답은
  원 위임의 hash·identity·audience·scope와 Member revision에 결속된다.
- 기본은 거부다. `import_validate_allowed`가 꺼져 있으면 같은 audience의 생성·단건·목록·업로드·Raw-only 삭제 권한과
  Account·Book 삭제 권한이 모두 켜져 있어도 이 scope는 비활성이다. 반대로 이 권한만으로는 다른 scope가 열리지 않는다.
  미채택 Retry 후보의 `trading-review:import:admit` scope는 등록하지 않았고 위조 위임으로도 통과하지 못한다.
- 새 권위 schema(`member-authority-candidate.sql`)는 컬럼을 포함한다. 기존 schema는
  [권한 컬럼 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-validate-permission-candidate.sql)를
  검토 후 명시 적용한다. 컬럼이 없으면 이 scope는 "권위 확인 불가" 오류로 보수적으로 실패하고 다른 scope는 기존 조회를 쓴다.
- [Auth 소유 잠금 함수 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-validate-candidate.sql)는
  정상 primary의 준비된 정책 행, `core-api`·`trading-review-api` caller 행, Member 행을 이 순서로 `FOR SHARE`로 잠그며 읽기만 한다.
  Member 차단·caller 비활성·`import_validate_allowed` 꺼짐·Go 쪽 `authority` 꺼짐은 `FALSE`, 정책 미준비·standby·Member 누락·
  revision 불일치·잘못된 인자는 `NULL`, 현재 허용과 revision 일치는 `TRUE`다. 잠금은 호출한 Go 접수 Tx가 끝날 때까지 유지되므로
  위임 발급 뒤의 caller 권한 회수도 접수 Tx에서 `FALSE`가 된다(Context 선택지 A).
  [PostgreSQL 행 잠금](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS)
- 함수 후보는 `PUBLIC`의 EXECUTE를 회수한다. 신뢰할 수 있는 Auth schema에 설치하고 같은 트랜잭션에서 지정한 Go role에
  schema `USAGE`와 함수 `EXECUTE`만 부여한다(후보 파일 머리말의 주석 예시). Go role에 Auth 테이블 권한은 필요 없다.
  [PostgreSQL SECURITY DEFINER 지침](https://www.postgresql.org/docs/17/sql-createfunction.html#SQL-CREATEFUNCTION-SECURITY)

두 SQL은 Auth의 명시 설치 자산이며 이 변경은 어느 운영·공유 DB에도 적용하지 않았다.

## 검증

실행한 검증:

- `IssueImportValidateDelegationServiceTest`: 고정 profile·인증 Member·고유 jti·60초 TTL, 인증 principal 없이는 서명하지 않음.
- `AccountListProfileTest`: 모든 profile의 서명 round trip에 새 profile의 audience·scope를 포함하고, 다른 profile 토큰의 scope를
  `trading-review:import:validate`·`trading-review:import:admit`으로 바꿔 만든 위조가 검증에서 거부됨.
- [격리 PostgreSQL 테스트](../app/src/test/kotlin/com/refinvest/PostgresMemberAuthorityTest.kt):
  - scope 교차: 기존 schema의 컬럼 부재 보수적 실패와 명시 후보 적용 후 기본 거부, Raw-only 삭제·Upload·Import 생성/단건/목록·
    Account/Book 삭제 grant가 모두 켜져도 validate 비활성이고, 이 grant만 켜면 이 scope만 활성이며 나머지 scope는 모두 비활성.
  - 서명 토큰에 결속된 HTTP 응답(`tokenSha256`·`sub`·`actor`·`aud`·`scope`·`policyRevision`), Member 차단 후 비활성.
  - 함수: `import_validate_allowed`만 평가하는지(다른 grant가 켜져도 `FALSE`, 이 grant만 켜면 `TRUE`이고 Raw-only 삭제 함수는 `FALSE`),
    `core-api` ingress 꺼짐·Go `authority` 꺼짐은 `FALSE`, revision 불일치·Member 누락·잘못된 인자·`ready=false`는 `NULL`.
  - Member 차단·재허용과 접수의 두 커밋 순서(차단 commit 뒤 `FALSE`, 재허용 뒤 이전 revision은 `NULL`, 새 revision `TRUE`)와
    열린 접수 Tx 안에서 차단 writer가 대기하는 경합.
  - caller 권한 철회가 열린 접수 Tx 종료까지 대기하고 commit 뒤 함수가 `FALSE`인지, `ready=false`에서 `NULL`.
  - Auth 테이블 권한 없이 함수 EXECUTE만으로 호출 가능하고 `PUBLIC`은 실행할 수 없음.

실행 환경과 결과(2026-12-18, Windows):

- 격리 PostgreSQL 17.6을 로컬의 임시 클러스터(`127.0.0.1:55432`, DB `refinvest_integration`, CI 전용 credential)로 띄워 `*_TEST_JDBC_URL`을 가리켰다.
  운영·공유 DB는 사용하지 않았다.
- `./gradlew verifyAggregateModuleBoundaries cleanTest test :app:bootJar --continue`: 통과(`BUILD SUCCESSFUL`). 위 새 테스트를 포함한다.
  `PostgresMemberAuthorityTest`는 43개 모두 실행(skip 0, 실패 0)이고 새 테스트 5개(`Import validate ...`)가 포함된다.
- `python -B -m unittest discover -s scripts -p test_verify_test_results.py`: 통과.
- `python -B scripts/check-doc-links.py --changed`: 통과.

실행하지 않았거나 통과로 보고하지 못하는 검증:

- `python -B scripts/verify-test-results.py --require-postgres`: 이 Windows 작업 트리에서 실패했다. 변경과 무관한
  `backtest/adapter/persistence/build/test-results/test/`의 보고서 파일 이름(`TEST-com.refin-79G1MM2TANMQ0.core....MetricsTest.xml`)을
  스크립트가 열지 못한 오류(`No such file or directory`, 파일 자체는 존재)다. 원인은 조사하지 않았고 CI의 Linux runner에서의 gate 결과는 확인하지 못했다.
- 운영·공유 DB 적용, 실제 Go Main/Tx와의 결합, Core 중계, 서비스 E2E는 이 변경의 범위가 아니며 실행하지 않았다.
- `verify-context-doc-sync.ps1`·`verify-contract-sync.ps1`은 `docs/`·OpenAPI snapshot과 Compute 호출을 바꾸지 않아 실행하지 않았다.

위 테스트는 격리 fixture의 증거이며 운영 활성화·실제 서비스 수용의 증거가 아니다.

## 남은 일

- Core 중계(Preparation·HTTP client·컨트롤러 위임·오류 변환)는 [IMPORT_VALIDATE_RELAY.md](IMPORT_VALIDATE_RELAY.md)가 추가했다. 선택하지 않으면 Core의 기존 Validate 동작이 그대로다.
- Go 격리 fixture(`internal/modules/tradingrecord/tests/integration/importcreate/import_validate_test.go`)는 함수를 Member 행만 읽는
  단순형으로 쓴다. 이 함수는 Raw-only 형이므로 Go fixture가 `auth_authority_callers`의 `core-api`·`trading-review-api` 행과
  `import_validate_allowed`를 포함하도록 맞추는 것이 후속이다. 맞추기 전에는 Go 쪽에서 caller 거절을 검증하지 못한다.
- Auth DDL(컬럼·함수)의 운영 적용과 Go runtime role의 USAGE·EXECUTE 부여는 이 변경이 하지 않는다. 적용 전에 Go의 `SELECT`가 운영 DB에서
  함수 부재로 실패하지 않도록 이름을 Go 문서와 대조한다.
- Context 후보가 미확정으로 둔 Go `importValidateSettings`(RetryPolicy 운영 값)와 grant 갱신 기한 해석은 정하지 않았다.
- Normalization Worker·결과 발행·Retry·Core writer 전환은 ADR-099의 전환 조건을 따르는 별도 작업이다.
