# CreateAccount Core Boot 선택과 종료

[Core의 생성 전용 중계](ACCOUNT_CREATE_PROXY_VERIFICATION.md)를 일반 Core Boot에서 `trading-review.account-create-proxy.enabled=true`로 명시 선택할 수 있다. 기본값은 false다. 공용 TLS runtime `trading-review.owner-query-runtime.enabled=true`에 보호 snapshot과 준비·종료 시간 설정을 공급한다.

- 읽기와 쓰기 선택은 독립적이다. Account 생성만 선택해도 단일 Member authority와 전용 중계 Bean을 준비한다. 중복 Bean, 공용 runtime 없는 쓰기 선택, TLS 없는 선택은 시작 시 실패한다.
- 브라우저의 기존 로그인과 CSRF 검사 전에도 선택된 POST 응답에는 no-store를 적용한다. 공개 POST의 검증·중계는 생성 전용 capability를 사용하며 중계 실패에서 Core의 기존 쓰기를 호출하지 않는다.
- 종료는 신규 중계 접수를 닫고, 진행 중 생성·재호출에 필요한 권위 callback이 끝나도록 기다린다. 이후 권위 접수를 닫고 하나의 남은 예산으로 각 client를 정리한다.

실제 HTTP 활성화 전 운영에서는 [기존 Auth 권한 SQL](ACCOUNT_CREATE_MEMBER_FENCE.md)과 생성 operation 허용, 동일 primary와 Go Snowflake state, 사용 중인 Core 쓰기 주체의 인계를 확인한다.
