# ADR-091 Import 생성 공개 POST 중계

`trading-review.import-create-proxy.enabled=true`는 `trading-review.owner-query-runtime.enabled=true`와 보호된 runtime snapshot, Core TLS 설정을 요구한다. Import 전용 RS256 위임은 인증된 Member에서 발급한다. 선택된 POST는 Go로 보내며 legacy 생성 controller는 이 모드에서 등록되지 않는다. 목록 조회는 기존 controller가 담당한다.

## 요청과 응답

- Core는 브라우저 인증·CSRF 뒤 Book ID·단일 원 `Idempotency-Key`·8,192 bytes 이하 JSON의 필드와 Unicode를 검증한다. Go에는 원 요청 본문과 키, 내부 서비스 자격·위임 및 전달 trace를 보낸다.
- Core는 한 번 읽을 수 있는 전송 본문을 사용한다. 시작된 요청은 기존 runtime 요청 추적에 참여하며, 취소는 Go 호출의 수명을 제한한다. 원 요청으로 다시 호출하면 Go가 같은 PostgreSQL primary에서 접수 상태를 확인한다.
- Go 응답은 공개 status·media type·DTO와 Book ID·오류 코드·trace를 검증하고 원 status와 본문을 전달한다. 브라우저 인증·CSRF 오류에도 `Cache-Control: no-store`와 일관된 trace를 사용한다.
- 응답 상한은 2 MiB다. Go의 공개 pin 32 KiB와 저장 quality 1 MiB를 기준으로 잡고 응답 상태·상한을 테스트했다. 대상 DB의 이전 Session·최대 DTO는 운영 이관 수용에서 확인한다.

## 수용 경계

[Context ADR-091](https://github.com/refinvest-dev/context/blob/dc707952681311a914a1cc5198b8bbd9cc81f01a/docs/TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md)과 [Go Main #150](https://github.com/refinvest-dev/trading-review-api/pull/150)의 연결이다. Go의 현재 Member 잠금·pin·ID 구성과 운영 키/권한의 설치는 각 소유자가 공급한다. 기존 Core 키의 대상 이력 및 원 입력 증거는 별도 수용 범위다.

웹·reviewapi adapter와 OwnerQuery Boot의 관련 테스트 94개, 47개 모듈 경계 검사, 일반 Core `bootJar` 빌드를 통과했다. 수용 실행은 integration의 `import-create` 모드로 공유 PostgreSQL의 격리 스키마를 사용한다.
