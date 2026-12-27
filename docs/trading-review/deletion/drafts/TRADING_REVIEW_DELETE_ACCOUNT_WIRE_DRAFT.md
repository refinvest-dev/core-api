# Account DELETE 내부 위임과 wire 후보

상태: **리뷰 후보**. [ADR-096](../TRADING_REVIEW_DELETE_ACCOUNT_POLICY.md)의 업무 의미에 연결한다.
이 문서는 내부 계약과 격리 검증 기준을 정의한다. Core 발급·권위 준비와 Main 활성화는 별도로 검증한다.

## 요청과 권한

| 항목 | 값 |
|---|---|
| 기존 공개 operation | `deleteTradingAccount` · `DELETE /trading-accounts/{tradingAccountId}` |
| 내부 operation | `deleteOwnerTradingAccount` · `DELETE /internal/trading-review/v1/accounts/{accountId}` |
| 서비스·위임 | TLS, Core 서비스 credential과 RS256 사용자 위임 모두 필요 |
| audience·scope | `refinvest:trading-review:account-book:v1` · `trading-review:owner:accounts:delete` |
| caller 권한 | `core-api`의 별도 Account 삭제 권한. Core Auth의 설정은 `account_delete_allowed` |
| 대상과 멱등 키 | canonical 양수 int64 경로 ID, 단일 `Idempotency-Key`, body·query 없음 |

서명·issuer·시간·actor·scope 검증에는 기존 [위임 프로필](../../access/TRADING_REVIEW_OWNER_QUERY_AUTH_POLICY.md)을 사용한다.
서로 다른 operation의 토큰을 교환할 수 없도록 route에서 audience와 단일 scope를 고정한다. 검증된 sub만 owner로 전달한다.
[JWT 검증 기준](https://www.rfc-editor.org/rfc/rfc8725.html#section-3.12)

Go는 Core Auth에 원 위임을 보내 현재 결정과 policy revision을 확인한 뒤 입력을 해석한다. Core Auth는 동일
PostgreSQL primary에 `lock_trading_account_delete_member(target_member_id bigint, approved_revision bigint) → boolean`을
제공하는 안이다. 함수는 현재 Member와 Account DELETE caller 권한을 접수 Tx 끝까지 잠근다. 명시 거절은 false,
정책 미준비·revision 불일치·누락 정보는 NULL이다. Auth가 함수와 권한을 소유하며 Go는 실행 권한만 사용한다.
Go는 신규 접수와 같은 키의 재호출 모두에서 현재 권한을 먼저 잠근다. Member → 멱등 namespace → Account 제어 행 →
Account 순서를 따른다. 멱등 조회가 miss이고 현재 대상이 유효한 경우에만 업무 Tx 밖에서 Snowflake를 할당한다.
최종 Tx는 권한·키·대상을 다시 확인한다. [PostgreSQL 행 잠금](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS)

## 응답과 복구

성공은 기존 `DeletionRequest` 형태의 202다. `TRADING_ACCOUNT`와 `ACCOUNT_SUBTREE`를 고정한다.
원 ID·요청 시각·affected counts와 snapshot provenance를 유지하면서 현재 phase·checkpoint·실패 상태를 반환한다.
상태 그룹은 DB 및 파생 결과, 원본·키 및 임시 사본, Compute 부재 체크포인트에 각각 근거한다.
소유자가 다른 경우와 부재는 같은 404, 소유한 차단 대상의 새 키는 410, 같은 키의 다른 대상은 409다.

| 상태 | 내부 오류 |
|---|---|
| 400 | `REQUEST_INVALID`, `IDEMPOTENCY_KEY_INVALID` |
| 401 | `SERVICE_AUTHENTICATION_FAILED`, `USER_DELEGATION_INVALID` |
| 403 | `CALLER_NOT_ALLOWED`, `MEMBER_ACCESS_DENIED` |
| 404 / 409 / 410 | `RESOURCE_NOT_FOUND` / `IDEMPOTENCY_PAYLOAD_CONFLICT` / `RESOURCE_DELETED` |
| 500 | `INTERNAL_ERROR` |
| 503 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE`, `DELETE_ACCOUNT_OUTCOME_UNKNOWN` |
| 504 | `REQUEST_DEADLINE_EXCEEDED` |

응답은 `no-store`와 기존 오류 envelope를 사용하며 trace를 전달한다.
커밋 결과가 불명확하면 503 `DELETE_ACCOUNT_OUTCOME_UNKNOWN`을 반환하고, 현재 권한 아래 같은 키·Account로 원 요청을 확인한다.
요청 연결 종료는 접수된 정리 작업의 취소 명령을 만들지 않는다.

## 활성화 조건

[내부 Account/Book OpenAPI](../../../../openapi/drafts/trading-review-account-book.yaml)와
[Member authority](../../../../openapi/drafts/trading-review-member-authority.yaml)에 후보를 기록했다.
공개 계약과 기존 삭제 상태 GET은 유지한다. Core 발급과 Auth 함수·권한, 검증된 오류 중계, 같은 primary의 기존 상태 GET 호환,
Worker 및 단일 쓰기 주체 전환을 확인한 뒤 Main 연결을 검토한다.
