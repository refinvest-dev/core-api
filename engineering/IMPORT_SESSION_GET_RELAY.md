# ImportSession 단건 GET Core 중계

[ADR-092](https://github.com/refinvest-dev/context/blob/ed73a7b13efef47754694da76a4f463847f46630/docs/TRADING_REVIEW_IMPORT_SESSION_READ_POLICY.md)의
공개 `GET /trading-import-sessions/{importSessionId}`를 Go 내부 단건 GET에 연결한다.
Core는 브라우저 인증과 위임을, Go는 PostgreSQL 스냅샷에서 소유권·삭제·Session의 현재 상태 결정을 맡는다.

## 위임과 권한

Core는 인증 principal에서 Member ID를 읽고 `refinvest:trading-review:import:v1` /
`trading-review:import:session:read`로 RS256 서명한다. 생성 POST와 조회에 각각 독립된 권한을 사용한다.
Core의 기존 Member authority 요청·응답 구조로 원 토큰과 현재 caller·Member·key·jti를 확인한다.
현재 caller나 Member의 서비스 접근이 차단되면 권위가 거절한다.

[기존 권위 schema용 후보 SQL](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-session-get-permission-candidate.sql)의
`import_session_get_allowed`는 기본 false다. 명시적으로 허용하려면 Core primary의 write Tx에서
`setImportSessionGetAllowed`로 `core-api`의 caller revision을 비교·갱신한다.
컬럼이 준비되지 않은 DB의 GET 권위 조회는 일시 장애로 응답한다. 이 후보 SQL은 자동 migration 경로 밖에 있다.

## 실행 선택과 응답

- `trading-review.owner-query-runtime.enabled=true`의 보호 설정과 TLS를 준비한다.
  `trading-review.import-session-get-proxy.enabled=true`를 별도로 지정하면 단건 GET은 하나의 Core 중계
  controller를 선택한다. 기본 모드에서는 기존 Core 단건 조회가 처리하며 POST·목록·업로드·삭제의 경로 선택은 각각 독립적이다.
- Core는 canonical 양수 int64 ID, body와 query 부재를 검증하고 별도 서비스 자격과 위임, trace만 전달한다.
  단건 조회는 CSRF 토큰이나 멱등성 키를 요구하지 않는다.
- Core와 Go가 생성·조회에서 공유하는 Session DTO를 검증한다. 조회는 Session ID를 요청과 대조한다.
  정상 응답과 계약이 허용한 오류의 상태·본문 바이트를 그대로 전달하며 `Cache-Control: no-store`를 적용한다.
  내부 Go 인증 오류, 불완전한 DTO, 잘못된 오류/trace 등은 `502 UPSTREAM_SERVICE_ERROR`로 반환한다.
  중계 실패에서 legacy 조회를 실행하지 않는다.
- Core의 Go 응답 수신 상한은 생성에도 사용하는 2 MiB다. 기존 Go projection의 quality와 pin 상한을 근거로
  같은 제한을 사용한다. 실제 이관 대상 legacy 데이터의 최대 DTO, schema 호환성과 운영 시간 예산은 활성화 전 검증한다.
  브라우저 수명은 Core의 비동기 응답·Go 요청에만 전달한다.

로컬 PostgreSQL에서 신규 컬럼의 기본 거부, 생성/조회 권한 교차 거절, 누락된 권한 컬럼, caller revision CAS,
Member 차단을 검증했다. 중계 테스트는 다섯 Session 상태와 응답 원문·Session ID, 잘못된 조회 오류,
공개 요청 검증과 502 변환을 확인한다.
