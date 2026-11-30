# CreateBook 공개 Core 중계 capability

[Context ADR-090](https://github.com/refinvest-dev/context/blob/d0a91535e630033ca3559d411625ca9f2836b2d2/docs/TRADING_REVIEW_CREATE_BOOK_POLICY.md)의
`POST /trading-accounts/{tradingAccountId}/books`에 Book 생성 중계를 명시 연결한다. 대상은 [Go 내부 POST](https://github.com/refinvest-dev/trading-review-api/pull/146)다.

## 요청과 위임

- 명시 준비한 `ProxyBookCreateUseCase`가 주입된 경우 POST는 단일 정규 양수 int64 Account 경로와 하나의 `Idempotency-Key`를 검사한다. 기존 Core JWT·CSRF 필터 뒤에서 다섯 JSON 문자열 필드를 받아 중계한다. Account POST와 같은 4 KiB 본문 검사와 UTF-16 이름 상한을 사용한다. timezone과 이름 원문을 보존한다.
- [Book 전용 Core Auth](BOOK_CREATE_MEMBER_AUTHORITY.md)에서 인증된 Member의 위임을 발급한다. Core→Go의 응답 예산은 전체 요청 예산과 위임 만료 중 이른 시점이다. 고정 내부 경로, 원 멱등 키, 검증된 trace와 새 내부 자격만 전송한다.
- Core는 Book 생성 중계가 선택된 요청에서 Go 응답을 기다린다. TLS transport의 단일 사용 body publisher가 전송한 POST를 자동 재실행하지 않으며, 중계 실패는 공개 오류로 끝난다. 명시 준비 객체는 소유자가 신규 접수를 중지하고 요청을 정리한 뒤 닫는다.

## 응답과 검증

- 최대 16 KiB JSON을 확인한다. 201의 아홉 필드, 문자열 ID, 계정 경로와 timezone 바인딩, UTC 시각과 ACTIVE 상태를 검사한다. 검증된 성공과 공개 오류는 받아온 status와 JSON 바이트를 보존한다. `503 CREATE_BOOK_OUTCOME_UNKNOWN`의 지정 메시지와 retryable을 유지한다.
- Go의 내부 인증/권한 거절이나 유효하지 않은 상위 응답은 `502`다. 현재 Member가 거절된 공개 `403`, 부모 없음 `404`, 삭제 `410`, 유효하지 않은 신규 timezone `422` 등은 계약 범위에서 중계한다. 로컬 요청 예산 만료는 `504`다.
- Spring MVC 시험에서 선택 경로의 제한, 응답 바이트와 오류, legacy 쓰기 우회 금지와 기본 legacy POST·GET 회귀를 확인했다. TLS fixture로 실제 Core Book 서명과 전송 경로·본문·trace, 201/503 원문 보존 및 응답 유실 시 서버의 호출 횟수를 검증했다.

[일반 Core Boot의 독립 선택과 종료](BOOK_CREATE_RUNTIME_VERIFICATION.md)를 연결했다. 실제 서비스 간 실행 검증은 integration의 수용 기록을 따른다.
