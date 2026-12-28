# ImportSession 목록의 Core 공개 중계

[ADR-093](../docs/trading-review/import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)의 공개 GET을
[임시 저장 전송](IMPORT_SESSION_LIST_STAGED_TRANSPORT_VERIFICATION.md)에 연결한다.
기존 공개 path와 응답 계약을 사용한다. 브라우저가 보낸 identity·위임 헤더는 사용하지 않는다.

## 전용 권한과 요청 처리

- Spring Security가 확인한 Member로 RS256 위임을 발급한다. audience는
  `refinvest:trading-review:import:v1`, scope는 `trading-review:import:sessions:list`다.
  서명 뒤에는 요청 잔여 시간과 위임 만료 중 더 이른 시각을 적용한다.
- Member authority는 Core primary의 `import_session_list_allowed`를 매 요청 확인한다.
  기존 권위 schema의 [준비 SQL](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-session-list-permission-candidate.sql)은
  권한을 기본 false로 추가한다. 명시 허용은 기존 caller revision과 같은 primary write Tx가 필요하다.
  준비 SQL은 운영 환경에 자동 적용하지 않는다.
- 공개 경로에서 Book ID를 그대로 읽고 양수 int64의 canonical decimal을 요구한다.
  query는 UTF-8로 한 번만 디코딩하고 `page` 0~2,147,483,647 및 `size` 1~100을 각각 한 번 허용한다.
  값이 없으면 기본값 0과 20을 쓴다. 빈 query·중복·unknown key·본문 framing은 거절한다.
- staging이 전체 DTO 또는 안전 오류를 확인한 뒤에 상태와 본문을 쓴다. 소켓이 읽기를 멈추면
  Servlet 쓰기 준비 신호까지 대기하고 취소나 deadline이 대기를 끝낸다. 취소 신호는 staging 전송으로 전달한다.
  Spring의 시작·종료 수명은 staged send와 파일 정리를 완료한 뒤 해당 요청을 drain 완료로 계산한다.
  쓰기 중 오류로 응답을 중단할 때 이미 시작된 응답을 두 번째 오류 본문으로 덮어쓰지 않는다.

## 선택과 준비

기본 경로는 기존 Kotlin 목록이다. 별도 flag가 선택되면 해당 공개 GET을 목록 중계 Controller가 소유하며
실패 시 로컬 DB 조회로 대체하지 않는다. 기존 [Owner Query runtime 준비](OWNER_QUERY_BOOT_VERIFICATION.md)의
TLS, 보호 snapshot, 공통 drain을 사용하고 다음 설정을 명시한다.

| 설정 | 값 |
|---|---|
| `trading-review.owner-query-runtime.enabled` | `true` 및 기존 TLS·snapshot·수명 설정 |
| `trading-review.import-session-list-proxy.enabled` | `true` |
| `trading-review.import-session-list-proxy.staging-directory` | 전용 디렉터리 절대 경로. 파일 권한은 임시 저장 정책에 따름 |
| `trading-review.import-session-list-proxy.page-bytes` | 검증할 페이지 바이트 수. 전송 상한 128 MiB 이내 |
| `trading-review.import-session-list-proxy.staging-bytes` | 인스턴스 예약 총량. 페이지 한 건 이상 |

운영값은 Go Main·Core·Member authority를 함께 실행해 확인한다. 전환 시 Go 목록 경로와 권한 schema를 먼저 준비한다.
실제 브라우저가 포함된 TLS 요청 수명과 큰 페이지의 두 서버 비용, 운영 DB·키·쓰기를 포함한 전환은 후속 수용 범위다.

## 검증

- [PostgreSQL authority 시험](../app/src/test/kotlin/com/refinvest/PostgresMemberAuthorityTest.kt)은 기본 거부, schema 미준비,
  독립 grant와 revision 불일치, 현재 Member 차단을 검증한다. 생성·단건 grant로 목록 권한을 얻을 수 없다.
- [Boot 선택 시험](../app/src/test/kotlin/com/refinvest/core/config/ownerquery/OwnerQueryBootTest.kt)은 두 공개 구현의
  상호 배제, 목록 설정 누락 실패와 브라우저 인증 오류의 `no-store`를 확인한다.
- [실제 Tomcat 소켓 시험](../app/src/test/kotlin/com/refinvest/ImportSessionListServletTest.kt)은 입력 경계, 원문과
  공개 오류, 송신 중 reset, 읽지 않는 소켓의 deadline을 검증한다.
- [Spring→TLS fixture 시험](../app/src/test/kotlin/com/refinvest/core/config/ownerquery/OwnerQueryPreparationTest.kt)은
  공개 요청→목록 서명→검증한 원문 전달을 확인한다. 업스트림 본문이 일부만 도착한 상태에서 브라우저 연결이 끊겨도
  요청 예산 안에 파일을 정리하고 다음 요청을 받는다. 헤더를 쓰기 전 연결 종료의 즉시 감지는 이 시험에서 확인되지 않았다.

본문 전달은 쓰기가 가능한 시점까지 대기하는 비차단 Servlet 응답 스트림을 사용한다.
[Jakarta ServletOutputStream 계약](https://jakarta.ee/specifications/servlet/6.1/apidocs/jakarta.servlet/jakarta/servlet/ServletOutputStream.html)
