# Import Artifact 업로드의 Core 중계

Core의 `POST /trading-import-sessions/{importSessionId}/artifacts`는 ADR-095에 따라 Go로 중계할 수 있다.
기능 설정 기본값은 기존 Core 업로드다. 기능을 선택한 프로세스는 기존 Controller 대신 Go 중계
Controller만 등록한다. 기존 JWT Cookie와 CSRF 검증을 통과한 뒤, 인증 principal에서 업로드 전용
RS256 위임을 발급한다. 같은 요청을 기존 writer로 다시 실행하거나 본문을 재전송하지 않는다.
[Context ADR-095](../docs/trading-review/import/TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md)

## 설정과 전송

- `trading-review.import-artifact-upload-proxy.enabled=true`는 기존
  `trading-review.owner-query-runtime.enabled=true`, HTTPS, 보호된 runtime snapshot을 요구한다.
  metadata 및 Import 생성·조회 설정과 독립적이다. Go listener의 업로드 선택과 `core-api` grant,
  Core Member Authority의 업로드 operation 허용, Go의 Auth 잠금 함수 접근을 먼저 준비한다.
- `spring.servlet.multipart.enabled=false`를 유지한다. Main은 기능을 선택한 상태에서
  `MultipartResolver`가 조립되면 시작을 거절한다. Core는 요청 본문을 파싱하거나 임시 파일에 쓰지 않는다.
  Servlet ReadListener는 Go로 전달하는 HTTP client의 수요가 있을 때만 최대 16 KiB씩 읽는다.
  전체 envelope 상한은 50 MiB + 64 KiB이며 선언 길이와 별개로 실제 읽기에도 적용한다.
- Core는 단일 `Idempotency-Key`, `Content-Type`과 multipart 바이트를 보존한다. outbound HTTP/1.1은
  chunked 방식으로 보내고 `Expect: 100-continue`를 사용한다. JDK client는 대기 시간이 지나면 본문
  전송을 시작할 수 있다. Go는 인증·권위·Session preflight를 통과한 뒤 본문을 읽는다.
  내부 자격과 하위 trace는 Core가 생성한다.
- snapshot의 `maxInFlight`와 `requestTimeout`을 사용한다. 전송 기한은 위임 발급 시간을 포함한
  유한 예산으로 계산한다. Go가 내부 응답을 돌려줄 여유를 두도록 운영에서 Core budget을 맞춘다.
  기한 도래와 본문을 받던 중 감지한 연결 중단은 relay를 종료한다. 등록의 커밋 불명확 응답을 받으면 정확한
  상태와 본문을 보존해 원 키 재호출이 가능하다.
- Go 응답은 크기·헤더·코드·trace와 성공 Artifact의 Session ID 및 필드 구조를 확인한 뒤 원문을 넘긴다.
  내부 caller/위임 거절 또는 계약에 어긋나는 응답은 502로 변환한다. 공개 응답은 `Cache-Control: no-store`다.

## 수용 범위

- Boot 테스트는 선택 시 writer가 하나만 등록되고, 서명한 JWT Cookie와 CSRF를 거쳐야 공개 Controller에
  도달하는지 확인한다. [Boot 테스트](../app/src/test/kotlin/com/refinvest/core/config/ownerquery/OwnerQueryBootTest.kt)
- 실제 Tomcat과 별도 TLS fixture는 브라우저가 EOF를 보내기 전에 원문 앞부분이 도착하는지와 나머지
  multipart bytes, 위임 scope, 자격·trace, 응답 원문, stall·연결 중단을 확인한다.
  [소켓 중계 테스트](../app/src/test/kotlin/com/refinvest/core/config/ownerquery/OwnerQueryPreparationTest.kt)
- 실제 Core→Go Main→PostgreSQL/Recovery Worker 연결과 최대 파일·동시성 heap 수용은 통합 환경에서 검증한다.
  [Go Main과 선행 수용](https://github.com/refinvest-dev/trading-review-api/pull/169)
