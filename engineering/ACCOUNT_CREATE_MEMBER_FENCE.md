# CreateAccount의 Member 권한 잠금

[ADR-089](https://github.com/refinvest-dev/context/blob/a736f4841b68305dee16600fb44e8458c3cf3e26/docs/TRADING_REVIEW_CREATE_ACCOUNT_POLICY.md#ca-p02-회원-차단과-commit)의 같은 PostgreSQL 트랜잭션 요구를 위해 Auth가 [잠금 함수 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-account-create-candidate.sql)를 소유한다. 기존 [Member 권위 SQL](../auth/adapter/persistence/src/main/resources/sql/member-authority-candidate.sql)의 `auth_member_access`를 그대로 사용한다.

## 상태 변경과 잠금 순서

- [기존 제어 Store](../auth/adapter/persistence/src/main/kotlin/com/refinvest/core/auth/adapter/out/persistence/JdbcMemberAuthorityControlStore.kt)는 해당 Member 행을 대상으로 CAS를 수행한다. 차단·재허용은 상태 변경과 revision 증가를 같은 쓰기 트랜잭션에서 커밋한다. 조회 코드와 WAL/복제 경로에 이 행을 직접 갱신하는 대체 경로를 추가하면 잠금 계약을 다시 검증해야 한다.
- Go는 Core 권위 확인을 마친 뒤 업무 트랜잭션에서 `FOR SHARE`로 같은 행을 잠근다. 같은 Member의 생성·재호출은 권한 행을 함께 읽을 수 있고, Core의 `UPDATE`는 Go의 commit이나 rollback을 기다린다. Core가 먼저 갱신을 커밋하면 잠금 조회가 최신 상태와 revision을 확인한다.
- 내부 함수 `lock_trading_account_create_member(bigint, bigint)`는 권위 응답의 owner와 revision을 입력으로 받는다. 같은 revision으로 허용된 행은 `TRUE`, 현재 차단은 `FALSE`, 누락 또는 달라진 허용 revision은 `NULL`이다. 반환 후에도 호출한 업무 트랜잭션이 종료될 때까지 행 잠금을 유지한다.
- 확인한 소스에서 기존 Auth 제어 Store는 Member 권한 행을 갱신하며 Trading Review 테이블을 접근하지 않는다. 새 Go 경로는 권한 행 → `trading_idempotency` → Account 순서다. 기존 Member FK의 key-share와 Authority FK의 RESTRICT도 운영 카탈로그에서 확인한다. Member 탈퇴·정리, 운영 배치나 새 다른 writer가 Auth와 Trading Review를 함께 다룬다면 도입 전에 순서와 revision 연속성을 검증한다.

## 설치와 역할

- 후보는 승인된 Auth 설치 트랜잭션에서 실행한다. `auth_member_access`와 함수를 같은 신뢰 schema에 둔다. 설치 트랜잭션의 `search_path`가 해당 Auth schema의 테이블을 가리키는지 확인한다. SQL 표준 함수 본문은 생성 시 이 relation에 바인딩된다. 실행 중에는 `pg_catalog, pg_temp`만 검색하고 동적 SQL을 쓰지 않는다.
- 함수 owner는 운영용 Auth DDL 역할이다. 함수 본문용 `SELECT`와 PostgreSQL이 행 잠금에 요구하는 대상 테이블의 column `UPDATE` 권한만 쓸 수 있게 구성한다. Go 접속 역할에는 해당 schema `USAGE`와 이 함수의 `EXECUTE`만 부여한다. 함수 소유자 자격, Auth 테이블 직접 권한, 신뢰 schema `CREATE`를 Go 역할에 주지 않는다. 후보 SQL의 `PUBLIC` revoke와 별도 Go 역할 grant를 생성과 같은 설치 트랜잭션에 둔다.
- 동일 primary의 같은 실제 데이터베이스를 사용한다. Go 세션의 검색 경로는 Auth가 제어하는 schema를 가리키도록 설치 단계에서 확인한다. 실운영 DB의 역할 상속, 기본 ACL, schema/history, 전체 writer 잠금 순서와 복구를 확인한 뒤 활성화한다.

이 후보는 Flyway migration에 등록하지 않는다. CreateAccount 전용 위임·caller 허용과 HTTP 중계는 [후속 capability 검증](ACCOUNT_CREATE_PROXY_VERIFICATION.md)을 따른다. 운영 권한 초기화, 테이블 인계 및 실제 상태 변경 운영 절차도 별도다.
