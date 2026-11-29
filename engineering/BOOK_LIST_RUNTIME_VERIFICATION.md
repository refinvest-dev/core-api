# Book 목록 Core Boot 연결

Context ADR-088의 [격리 capability](BOOK_LIST_PROXY_VERIFICATION.md)를 일반 Core Boot에서 선택할 수 있다.
`trading-review.book-list-proxy.enabled=true`로 Book 목록 중계를 선택한다. 기본값은 false다.
공용 `trading-review.owner-query-runtime.enabled=true`, TLS, 보호 snapshot 경로와 유한 준비·종료 시간이 필요하다.
Book 단독 구성에서는 metadata/Account 목록 플래그를 생략하거나 false로 둔다.

선택한 클라이언트는 시작 시 한 번 읽은 trust snapshot을 공유한다. Book 목록은 전용 클라이언트와 요청 예산을 사용한다.
Book proxy·앞단 no-store filter는 선택된 경우에만 등록한다. 중복 proxy나 공용 runtime이 빠진 선택은 시작 시 거절한다.
기존 서비스 authority controller와 인증 chain은 한 세트로 조립한다. Spring 인증 전 GET/HEAD 응답에 no-store를 설정한다.

종료 시 metadata·Account·Book의 신규 접수를 함께 닫고, 이미 시작한 요청이 필요한 authority callback은 허용한다.
조회 완료 또는 예산 만료 뒤 authority 접수를 닫고 정리한다. 각 client cleanup은 남은 하나의 종료 예산을 나눠 쓴다.

Book의 현재 primary 권한에는 auth_authority_callers.book_list_allowed가 필요하다.
구 schema에는 [명시 업그레이드 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-book-list-candidate.sql)가 있으며
테이블 변경과 권한 부여는 별도 작업이다. 컬럼이 없으면 Book authority는 503, 기본 FALSE면 거절한다.

[Boot 테스트](../app/src/test/kotlin/com/refinvest/core/config/ownerquery/OwnerQueryBootTest.kt)와
[runtime 테스트](../app/src/test/kotlin/com/refinvest/core/config/ownerquery/OwnerQueryRuntimeTest.kt)에서 독립 선택·중복 거절·401 no-store·CSRF,
정상/강제 drain과 late callback을 검증했다. 로컬 대상 97개, bootJar, Gradle 모듈 경계 검사를 통과했다.
배포 시 실제 key/Member·schema 인계와 부하 검증은 [운영 준비도](OWNER_QUERY_ACTIVATION_READINESS.md)를 따른다.
