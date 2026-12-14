# Account 삭제의 Core Member 권위

[Context Account DELETE wire 후보](https://github.com/refinvest-dev/context/blob/c16c3e05d5fd4ea22a3c8b5b38529420ca12bb5d/docs/TRADING_REVIEW_DELETE_ACCOUNT_WIRE_DRAFT.md)에
따라 Core Auth의 전용 발급·정책 조회와 동일 primary의 Member 잠금 함수를 연결했다.

- `IssueAccountDeleteDelegationService`는 인증된 Member에서 subject를 얻고
  `refinvest:trading-review:account-book:v1`와 `trading-review:owner:accounts:delete`를 고정한다.
- Core Auth의 현재 권위 검사는 `core-api`의 `account_delete_allowed`와 현재 Member·caller·서명 키·폐기 상태를
  대조한 결과를 원 위임에 결속한다. Account DELETE 권한은 기본 거부이며 Book 삭제는 자신의 권한으로 별도 판정한다.
- [기존 schema의 권한 컬럼 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-account-delete-permission-candidate.sql)를
  먼저 준비한다. [Auth 소유 잠금 함수 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-account-delete-candidate.sql)는
  정상 primary의 준비된 정책, 두 caller 행, Member 행을 이 순서로 잠근다. 명시 거절은 `FALSE`, 누락·정책 미준비·revision
  불일치는 `NULL`, 현재 허용과 revision 일치는 `TRUE`다. 함수에서 얻은 잠금은 Go의 접수 트랜잭션이 끝날 때까지 유지된다.
  [PostgreSQL 행 잠금](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS)

두 SQL은 Auth의 명시 설치 자산이다. 신뢰할 수 있는 Auth schema에 함수가 바인딩되도록 설치하고, 같은 설치 트랜잭션에서
지정한 Go role에 필요한 schema `USAGE`와 함수 `EXECUTE`를 부여한다. 함수 후보는 `PUBLIC`의 실행을 회수한다.
[PostgreSQL SECURITY DEFINER 지침](https://www.postgresql.org/docs/17/sql-createfunction.html#SQL-CREATEFUNCTION-SECURITY)

[격리 PostgreSQL 테스트](../app/src/test/kotlin/com/refinvest/PostgresMemberAuthorityTest.kt)는 기존 schema의 보수적 실패,
독립 grant와 서명 토큰에 결속된 HTTP 응답, Member 변경과 접수의 두 커밋 순서, caller 권한 철회의 대기,
Auth 테이블 접근 없이 가능한 명시적 함수 실행을 확인한다. Go Main 등록, Core 중계, 운영 DB 적용과 서비스 E2E는 후속이다.
