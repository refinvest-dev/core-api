# Account DELETE 중계와 삭제 상태 호환성

[Context 내부 wire 후보](https://github.com/refinvest-dev/context/blob/c16c3e05d5fd4ea22a3c8b5b38529420ca12bb5d/docs/TRADING_REVIEW_DELETE_ACCOUNT_WIRE_DRAFT.md)에
맞춰 공개 `DELETE /trading-accounts/{tradingAccountId}`를 Go의 Account DELETE에 연결한다.

## Main 선택과 권한

- Core의 `trading-review.account-delete-proxy.enabled` 기본값은 `false`다. 선택할 때는 owner-query
  runtime, TLS, 보호된 snapshot을 준비하고 `refinvest.trading-review.deletion-enabled=false`로 Core
  삭제 Worker를 중지한다. Core와 Go의 변경은 함께 준비한 뒤 Account DELETE에 적용한다.
- Go에서 `accountDeleteEnabled`와 Core의 `deleteAccountAllowed`를 준비한다. Core Auth는
  `trading-review:owner:accounts:delete` 위임과 별도 `account_delete_allowed` 권한을 사용한다.
  Go가 동일 primary에서 현재 Member의 권한과 Account 소유권을 확인한다.
- 이 설정은 Account DELETE만 선택한다. Core Worker는 Book·원본 삭제에도 공유되므로, 중단하기 전에
  각 scope의 새 요청과 기존 미완료 요청을 누가 처리할지 확인한다.

## 중계와 검증

Core는 canonical ID, 단일 `Idempotency-Key`, 빈 body·query를 검사하고 요청 예산과 위임 기한 내에서
Go에 HTTPS 요청을 한 번 전달한다. 검증한 응답의 상태와 원문을 `no-store`로 전달한다.
업스트림 인증·형식 오류는 502로 변환하고, Go가 보낸 `DELETE_ACCOUNT_OUTCOME_UNKNOWN`은 원문으로 전달한다.
재시도는 호출자가 같은 Account와 키를 사용한다. 연결 취소의 범위는 HTTP 교환까지다.
기존 Core `GET /trading-deletion-requests/{deletionRequestId}`가 공유 DB에서 현재 상태를 읽는다.

- TLS fixture와 MVC 검증은 Account별 경로·receipt·오류 코드, 원문 보존, 선택 시 Kotlin 쓰기 차단과 미선택 시 기존 동작을 확인한다.
- 격리 PostgreSQL 검증은 Go 접수 형식의 Account 행에서 기존 조회 Use Case가 target과 원 count를 읽고 다른 owner를 차단하는지 확인한다.
- 실제 Core 브라우저 JWT·CSRF부터 Go 접수와 Core 상태 GET까지 이어지는 서비스 간 E2E, Worker 완료, 운영 인계는 별도다.
