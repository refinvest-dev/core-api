# CreateAccount Core 중계 capability

[Context ADR-089](https://github.com/refinvest-dev/context/blob/a736f4841b68305dee16600fb44e8458c3cf3e26/docs/TRADING_REVIEW_CREATE_ACCOUNT_POLICY.md), [Go 내부 POST #143](https://github.com/refinvest-dev/trading-review-api/pull/143) 기준이다. 공개 `POST /trading-accounts`의 명시적 중계 capability를 구현한다.

## 발급과 현재 권위

- Auth의 `IssueAccountCreateDelegationService`는 로그인 principal에서 Member를 받아 `refinvest:trading-review:account-book:v1`와 `trading-review:owner:accounts:create`를 고정한다. `act.sub`는 초기 caller `core-api`이며 RS256·60초 TTL·5초 clock 허용·4096 bytes 상한을 Go와 맞춘다.
- 현재 권위 Reader는 이 profile에만 `auth_authority_callers.account_create_allowed`를 요구한다. 설치 기본값은 FALSE다. Auth 제어 Store의 변경은 같은 primary의 쓰기 Tx와 caller revision CAS가 필요하다. Go의 별도 caller 허용과 Member 행 잠금은 [Core Auth 잠금 설계](ACCOUNT_CREATE_MEMBER_FENCE.md)에 이어 각각 적용된다.
- 신규 설치 후보와 [기존 schema용 permission 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-account-create-permission-candidate.sql)를 함께 문서화한다. 기존 schema에서 새 컬럼이 없으면 생성 권위 확인이 실패하고 기존 조회용 SQL은 계속 사용할 수 있다. 별도 SQL 함수 권한과 운영 caller 승인은 배포 전에 명시 적용한다.

## 브라우저와 Go의 중계 계약

- 명시 준비한 `ProxyAccountCreateUseCase`를 Controller에 주입하면 POST가 기존 브라우저 인증 경로 뒤에서 이 capability를 선택한다. 입력 검사는 선택된 요청에 한해 4 KiB strict UTF-8 JSON, exact `venue/displayName`, UTF-16 1~100, 단일 ASCII 멱등 키를 확인한다. Go 요청은 이 두 scalar와 키만 재구성하고 브라우저의 owner·내부 인증·위임 header를 복사하지 않는다.
- 중계는 단일 예산 안에서 위임을 발급하고 TLS 요청을 보낸다. HTTP 리다이렉트를 사용하지 않고, 전송 손실 때 호출한 POST를 다시 실행하거나 Core의 기존 쓰기로 전환하지 않는다. JDK는 요청 본문 전송 전에 연결을 재시도할 수 있다. 본문 publisher는 단 한 번만 본문을 공급한다. [JDK HTTP 구성](https://docs.oracle.com/en/java/javase/25/core/java-networking.html)
- Go 응답 헤더와 최대 16 KiB JSON을 검증한다. 201의 다섯 필드와 int64 문자열 ID·현재 상태·UTC 시각, 오류의 status/code/message/retryable와 같은 trace를 확인한다. 허용된 201이나 오류는 검증한 **원문 바이트**를 no-store로 전달한다. 예를 들어 `503 CREATE_ACCOUNT_OUTCOME_UNKNOWN`의 메시지를 교체하지 않는다. 내부 인증·caller 거절, 유효하지 않은 응답, 일반 전송 유실은 502이고 요청 예산 만료는 504다.

## 검증과 배포 연결

기존 Kotlin TLS fixture에서 실제 발급과 signature·profile, 원 멱등 키·입력, 503 바이트 보존을 확인한다. 응답을 끊은 별도 호출에서 수신 POST가 한 번인지 검사한다. 실제 PostgreSQL fixture에서 legacy schema/독립 permission·CAS·현재 authority를 실행한다. MVC 시험은 선택 경로의 필드·키 처리와 201/503 바이트, 502/504, 기존 쓰기 우회 여부를 확인한다.

[Core Main 선택과 종료 경계](ACCOUNT_CREATE_RUNTIME_VERIFICATION.md)에 기본 OFF Bean·no-store 필터와 drain을 조립했다. 실제 Core→Go→Core authority 왕복은 integration에서 검증한다. Core [#166](https://github.com/refinvest-dev/core-api/pull/166)과 Web [#51](https://github.com/refinvest-dev/web/pull/51)은 별도 Context 스냅샷 전파다. 운영 DB 적용·단일 writer 전환은 수용 뒤 진행한다.
