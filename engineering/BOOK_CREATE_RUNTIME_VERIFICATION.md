# CreateBook Core Boot 선택과 종료

[Book 생성 전용 중계](BOOK_CREATE_PROXY_VERIFICATION.md)는 `trading-review.book-create-proxy.enabled=true`로 선택한다. 기본값은 false다. 활성화 시 `trading-review.owner-query-runtime.enabled=true`, 보호 snapshot, 준비·종료 예산과 TLS 서버가 필요하다.

## 조립과 수명

- Book 생성은 단건 조회, 목록, Account 생성과 각각 선택한다. Book 생성 단독 구성에도 전용 중계 Bean과 공용 Member authority가 하나씩 연결된다. 준비 시 기존 보호 snapshot을 한 번 읽는다. 선택과 Bean 구성이 어긋나면 시작에 실패한다.
- Book 생성 POST의 `Cache-Control: no-store`는 기존 JWT·CSRF 검사보다 먼저 적용한다. Book 목록 GET에는 별도 목록 설정을 적용한다.
- 종료 시 신규 중계 접수를 닫고 진행 중 Book 생성이 필요한 Member authority callback을 계속 받는다. 중계 처리가 끝난 뒤 authority 접수를 닫고 남은 종료 예산으로 소유 client를 정리한다.

Boot 검증은 Book 단독·공동 선택과 잘못된 활성화 조합, JWT·CSRF 거절에 붙는 캐시 헤더를 검사한다. 수명 검증은 종료가 진행되는 동안 기존 Book 요청의 callback을 허용하고 중계 신규 접수는 종료하는지를 확인한다. 운영 전에는 [Book 권위 SQL](BOOK_CREATE_MEMBER_AUTHORITY.md), Go의 독립 선택, 같은 primary와 ID 노드, 기존 Core 쓰기 주체의 인계를 확인한다.
