# CreateBook 위임 발급·현재 권위·Member 잠금

[ADR-090](https://github.com/refinvest-dev/context/blob/d0a91535e630033ca3559d411625ca9f2836b2d2/docs/TRADING_REVIEW_CREATE_BOOK_POLICY.md)의
Book 생성 권한을 Core Auth에 연결했다. Go의 [Book 생성 POST](https://github.com/refinvest-dev/trading-review-api/pull/146)와 같은 scope와 Member revision을 사용한다.

## 위임과 현재 권위

- `IssueBookCreateDelegationUseCase`는 인증된 Member를 기준으로 RS256 위임을 발급한다. `aud=refinvest:trading-review:account-book:v1`, `scope=trading-review:owner:books:create`, `act.sub=core-api`를 고정한다. 시간·jti·키 서명 규칙은 기존 발급기에서 가져온다.
- 기존 권위 POST가 Book 생성에 대해 현재 Member, caller와 authority 자격, issuer/kid/jti 및 시간을 확인한다. `core-api`의 독립 `book_create_allowed`가 필요하다. 현재 권위가 허용되면 Book scope와 Member 정책 revision을 원 위임에 묶어 반환한다.
- `setBookCreateAllowed`는 Core primary의 쓰기 트랜잭션에서 caller revision을 CAS로 갱신한다. 새 schema는 기본 거부로 준비한다. 기존 schema에는 [권한 컬럼 설치 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-book-create-permission-candidate.sql)를 명시 적용한다. 설치 전 Book 생성 권위는 503으로 실패하며 기존 조회와 Account 생성은 해당 컬럼을 요구하지 않는다.

## Tx가 소유하는 권한 잠금

Go는 승인 후 업무 트랜잭션에서 [Auth 잠금 함수](../auth/adapter/persistence/src/main/resources/sql/member-authority-book-create-candidate.sql)
`lock_trading_book_create_member(bigint,bigint)`를 호출한다. 이 함수는 기존 `auth_member_access` 행을 `FOR SHARE`로 잠근다.
일치한 허용 revision은 `TRUE`, 차단된 현재 Member는 `FALSE`, 없는 행·달라진 허용 revision·유효 범위 밖의 입력은 `NULL`이다.
함수 반환 후에도 행 잠금은 Go 트랜잭션이 끝날 때까지 유지된다. Member 제어 `UPDATE`와 같은 행을 사용한다.

SQL은 승인된 Auth 설치 트랜잭션에서 적용한다. Core Auth가 관리하는 schema에 함수를 바인딩하고, 생성과 함께 `PUBLIC` 실행을 회수한다. 해당 schema의 `USAGE`와 함수의 `EXECUTE`만 승인된 Go 역할에 부여한다. 구체적인 DB 역할과 설치 경계는 [Account 잠금의 운영 조건](ACCOUNT_CREATE_MEMBER_FENCE.md#설치와-역할)을 따른다.

## 검증 범위

- 실제 RS256 서명으로 전용 profile을 확인하고, 서명된 read audience와 gateway actor를 거절했다.
- 격리 PostgreSQL과 Core 권위 컨트롤러·보안 필터의 Spring MVC 경로로 default deny, 기존 schema upgrade, 별도 `book_create_allowed` CAS, Account·목록 권한과의 분리 및 현재 승인 revision을 검증했다.
- Core의 실제 Member 제어 Store와 설치 SQL에 대해 `pg_blocking_pids`로 두 커밋 순서를 관찰했다. 재허용 뒤 이전 revision이 승인되지 않고, 명시 함수 권한을 부여한 임시 역할에 Auth 테이블 접근 권한이 없음을 확인했다.

[Core 공개 Book POST 중계](BOOK_CREATE_PROXY_VERIFICATION.md)가 이 발급기를 명시 준비한다. Main 조립, Go와의 실제 서비스 왕복 및 운영 schema·role 설치는 후속이다.
