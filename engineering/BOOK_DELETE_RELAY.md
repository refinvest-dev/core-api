# Book DELETE 중계와 삭제 상태 호환성

[ADR-094](https://github.com/refinvest-dev/context/blob/8b67f4905082269db59c8e160b672a1d50ecd609/docs/TRADING_REVIEW_DELETE_BOOK_POLICY.md)의
공개 Book DELETE를 [Go 내부 접수](https://github.com/refinvest-dev/trading-review-api/pull/174)에
연결할 수 있도록 Core 어댑터를 준비했다.

## 중계 경계

- `BookDeletePreparation`은 보호된 설정에서 TLS·서비스 자격·RS256 서명 설정을 읽는다.
  인증된 Member 위임은 `trading-review:owner:books:delete`에만 결속한다.
- 공개 요청에서 canonical Book ID, 단일 `Idempotency-Key`, 본문·query 부재를 확인한다.
  요청 잔여 시간과 위임 만료 중 짧은 값을 사용해 Go 내부 HTTPS DELETE를 보낸다.
- Core는 Go의 허용된 status와 JSON을 검증한 뒤 원문 bytes와 `no-store`를 돌려준다.
  내부 서비스 인증·caller 거절·잘못된 upstream 응답은 `502 UPSTREAM_SERVICE_ERROR`로 답한다.
  준비된 경로에는 자동 재전송이나 Kotlin 쓰기 fallback이 없다. 연결 종료는 접수된 삭제를 취소하지 않는다.
- Main에서 `trading-review.book-delete-proxy.enabled=true`를 명시하면 기존 owner-query runtime이
  Book DELETE만 중계할 수 있다. 이 모드는 `refinvest.trading-review.deletion-enabled=false`를 요구한다.
  Book DELETE는 공통 runtime의 admission·authority·drain을 사용하고, 기존 Core GET이 삭제 상태를 읽는다.

## 검증

Core의 HTTPS 어댑터와 MVC 테스트는 bodyless 요청, 원 key·trace, 접수와 terminal replay의 202 원문,
409·503 원문, 응답 단절 시 단일 전송, 잘못된 payload 차단을 확인한다.
기존 Trading Review 컨트롤러 회귀 테스트와 모듈 경계 검사도 통과했다.
선택된 DELETE 경로의 브라우저 JWT·CSRF 검증은 실제 서비스 간 흐름에서 확인할 항목으로 남긴다.

별도의 로컬 PostgreSQL 격리 schema에서 Core Main의 Flyway V1~21과 삭제 후보 SQL을 적용했다.
Go #174 병합 시점 `5d299fe4f7775cd47a4d6801e123d48cbd7cb07e`의 실제 Book 삭제 Application과 Store가
요청을 커밋했고, 기존 Core HTTPS GET을 브라우저 JWT로 호출했다.

| 검증 경로 | 관찰한 결과 |
|---|---|
| Go 접수 직후 Core 상태 조회 | owner는 `REQUESTED` 및 원 request-time count를 받았고 다른 Member는 `404`를 받았다. |
| 일부 checkpoint 저장 후 조회 | Core는 `PURGING_OBJECTS`와 완료된 primary·Compute 단계, 진행 중인 object 단계를 반환했다. |
| 실패 상태 저장 후 조회 | Core는 `FAILED`와 `DELETION_PARTIALLY_COMPLETED`를 반환했다. |
| Book root 제거 및 완료 후 조회 | Core는 보관된 요청의 `COMPLETED`와 원 count, 진행 중인 backup 단계를 반환했다. |

후반 세 시나리오는 fixture SQL로 진행·실패·완료 상태를 구성했다. 검증 범위는 Core 조회와 DB 표현의 호환성이다.
실제 Go Worker의 purge와 운영 단일 writer 인계는 위 fixture SQL 검증과 별도다.
