# Raw-only 삭제의 Core Member 권위

[Context Raw-only DELETE wire 후보](../docs/trading-review/deletion/drafts/TRADING_REVIEW_RAW_DELETION_WIRE_DRAFT.md)와
[ADR-098](../docs/trading-review/deletion/TRADING_REVIEW_RAW_DELETION_POLICY.md)의 공개 `DELETE /trading-source-artifacts/{artifactId}`
(내부 `deleteOwnerTradingSourceArtifact`)에 필요한 Core Auth의 전용 발급·현재 권위 검사·Member 잠금 함수를 연결했다.
[Account 삭제](ACCOUNT_DELETE_MEMBER_AUTHORITY.md)와 같은 구조이며 그 권한을 이 operation에 상속하지 않는다.
Core 중계(Preparation·HTTP client·컨트롤러 분기·오류 변환)와 Core 삭제 Worker 설정은 이 변경에 없다.

## 이름과 고정 값

| 항목 | 값 |
|---|---|
| 위임 profile | `OwnerQueryDelegationProfile.IMPORT_ARTIFACT_DELETE` (쓰기) |
| audience · scope | `refinvest:trading-review:import:v1` · `trading-review:import:artifact:delete` |
| 발급 | `IssueImportArtifactDeleteDelegationUseCase` / `IssueImportArtifactDeleteDelegationService` |
| caller 권한 | `auth_authority_callers.artifact_delete_allowed BOOLEAN NOT NULL DEFAULT FALSE` (`core-api`) |
| Member 잠금 함수 | `lock_trading_source_artifact_delete_member(target_member_id bigint, approved_revision bigint) → boolean` |

컬럼·함수 이름은 Context 후보 문서와 Go 격리 fixture(`raw-artifact-delete-authority-candidate.sql`)가 이미 쓰는 이름 그대로다.
Core에서 바꾸지 않았다. 컬럼에 `source_`·`import_` 접두어가 없는 불일치는 후보 문서가 근거와 함께 인정한 것이다.

## 구현

- `IssueImportArtifactDeleteDelegationService`는 인증된 Member에서 subject를 얻고 audience와 scope를 profile로 고정한다.
  호출자가 scope를 고르지 않는다. TTL·signer·`act.sub=core-api`는 기존 발급기를 따른다.
- 프로필 enum이 Member Authority HTTP의 scope 허용 목록이다. 새 scope를 등록하면 `JdbcMemberAuthorityReader`가
  `core-api`의 `artifact_delete_allowed`와 현재 Member·caller·서명 키·폐기 상태·시간 창을 함께 대조하고, 승인 응답은
  원 위임의 hash·identity·audience·scope와 Member revision에 결속된다.
- 기본은 거부다. `artifact_delete_allowed`가 꺼져 있으면 Account·Book 삭제, Upload, 생성·단건·목록 read 권한이
  모두 켜져 있어도 이 scope는 비활성이다. 반대로 이 권한만으로는 다른 scope가 열리지 않는다.
- 새 권위 schema(`member-authority-candidate.sql`)는 컬럼을 포함한다. 기존 schema는
  [권한 컬럼 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-source-artifact-delete-permission-candidate.sql)를
  검토 후 명시 적용한다. 컬럼이 없으면 이 scope는 "권위 확인 불가" 오류로 보수적으로 실패하고 다른 scope는 기존 조회를 쓴다.
- [Auth 소유 잠금 함수 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-source-artifact-delete-candidate.sql)는
  정상 primary의 준비된 정책 행, `core-api`·`trading-review-api` caller 행, Member 행을 이 순서로 `FOR SHARE`로 잠그며 읽기만 한다.
  Member 차단·caller 비활성·`artifact_delete_allowed` 꺼짐·Go 쪽 `authority` 꺼짐은 `FALSE`, 정책 미준비·standby·Member 누락·
  revision 불일치·잘못된 인자는 `NULL`, 현재 허용과 revision 일치는 `TRUE`다. 잠금은 호출한 Go 접수 Tx가 끝날 때까지 유지된다.
  [PostgreSQL 행 잠금](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS)
- 함수 후보는 `PUBLIC`의 EXECUTE를 회수한다. 신뢰할 수 있는 Auth schema에 설치하고 같은 트랜잭션에서 지정한 Go role에
  schema `USAGE`와 함수 `EXECUTE`만 부여한다(후보 파일 머리말의 주석 예시). Go role에 Auth 테이블 권한은 필요 없다.
  [PostgreSQL SECURITY DEFINER 지침](https://www.postgresql.org/docs/17/sql-createfunction.html#SQL-CREATEFUNCTION-SECURITY)

두 SQL은 Auth의 명시 설치 자산이며 이 변경은 어느 DB에도 적용하지 않았다.

## 검증

실행한 검증:

- `IssueImportArtifactDeleteDelegationServiceTest`: 고정 profile·인증 Member·고유 jti·60초 TTL, 인증 principal 없이는 서명하지 않음.
- `AccountListProfileTest`: 모든 profile의 서명 round trip에 새 profile의 audience·scope를 포함하고, 다른 profile 토큰의 scope/aud를
  바꿔 만든 위조(`trading-review:import:artifact:delete` 포함)가 검증에서 거부됨.
- [격리 PostgreSQL 테스트](../app/src/test/kotlin/com/refinvest/PostgresMemberAuthorityTest.kt):
  - 기존 schema의 컬럼 부재 보수적 실패와 명시 후보 적용 후 기본 거부, 다른 모든 grant(Upload·Import 생성/단건/목록·Account/Book 삭제)가
    켜져도 비활성이고 이 grant만 켜면 이 scope만 활성임.
  - 서명 토큰에 결속된 HTTP 응답(`tokenSha256`·`sub`·`actor`·`aud`·`scope`·`policyRevision`), Member 차단 후 비활성.
  - Member 변경과 접수의 두 커밋 순서, caller 권한 철회가 열린 접수 Tx 종료까지 대기하는지, `ready=false`에서의 `NULL`.
  - Auth 테이블 권한 없이 함수 EXECUTE만으로 호출 가능하고 `PUBLIC`은 실행할 수 없음.

실행하지 않은 검증: 운영·공유 DB 적용, 실제 Go Main/Tx와의 결합, Core 중계, 서비스 E2E는 이 변경의 범위가 아니며 실행하지 않았다.
위 테스트는 격리 fixture의 증거이며 운영 활성화·실제 서비스 수용의 증거가 아니다.

## 남은 일

Core 중계(Preparation·HTTP client·컨트롤러 분기·오류 변환)는 [RAW_DELETE_RELAY.md](RAW_DELETE_RELAY.md)에서 연결했다. integration 서비스 E2E, Auth DDL의 운영 적용·Go role 부여,
Core 삭제 Worker 중단과 단일 쓰기 주체 전환([ADR-097](../docs/trading-review/deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md))은 후속이다.
