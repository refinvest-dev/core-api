# Book 삭제의 Member 권위

[Context ADR-094](https://github.com/refinvest-dev/context/blob/8b67f4905082269db59c8e160b672a1d50ecd609/docs/TRADING_REVIEW_DELETE_BOOK_POLICY.md)의
Book DELETE 전용 scope를 기존 Core Member authority에 연결했다. `core-api`의 인증된 사용자 위임은
`refinvest:trading-review:account-book:v1`와 `trading-review:owner:books:delete`에 결속된다.
권위 확인은 읽기나 Book 생성 권한과 별도로 `book_delete_allowed`를 요구한다. 기존 조회는 이 컬럼을 조회하지 않는다.

## Authority DB 준비

새 authority schema는 기본 거부 컬럼을 갖는다. 기존 schema는
[권한 컬럼 설치 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-book-delete-permission-candidate.sql)로 명시 준비한다.
Book 삭제 체크에서 해당 컬럼이 없으면 권위를 확인할 수 없는 오류로 실패한다.

[Auth 소유 함수](../auth/adapter/persistence/src/main/resources/sql/member-authority-book-delete-candidate.sql)는
정상 primary의 ready 정책, 정해진 두 caller 행을 caller ID 순으로, 그 다음 Book owner의 Member 행을
`FOR SHARE`로 잠근다. 차단된 Member나 현재 권한이 꺼진 caller는 `FALSE`, 준비되지 않았거나 필요한 행·revision이
맞지 않으면 `NULL`, 현재 권한과 revision이 일치하면 `TRUE`다. 함수가 반환된 뒤에도 그 잠금은 Go 트랜잭션 종료까지 유지된다.

함수의 SQL body는 Auth 설치 시 신뢰하는 schema에 바인딩한다. 같은 설치 트랜잭션에서 명시적으로 선택한 Go role에
필요한 schema USAGE와 함수 EXECUTE를 부여한다. 후보는 PUBLIC의 EXECUTE를 회수한다.
설치 및 caller 허용은 자동 Flyway migration이나 애플리케이션 기동 단계에서 이루어지지 않는다.

기존 Core 권위 검사로 실제 PostgreSQL에서 기본 거부, 현재 grant의 분리, 확장 전 schema에서의 실패와
정확한 scope·revision 반환을 검증한다. 공개 DELETE 위임 발급·중계와 Go HTTP의 현재 권위 확인은 별도 연결 단계다.
