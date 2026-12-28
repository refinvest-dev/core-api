# CreateAccount 쓰기 및 재호출 정책

상태 **ADR-089 채택(2026-11-30)**. 공개 `POST /trading-accounts`와 내부
`POST /internal/trading-review/v1/accounts`의 Account 생성·재호출에 적용한다.
공개 [OpenAPI](../../../openapi/core-api.yaml), [내부 operation](../../../openapi/drafts/trading-review-account-book.yaml),
[Member authority 계약](../../../openapi/drafts/trading-review-member-authority.yaml)을 함께 읽는다.
내부 OpenAPI의 기본 상태는 설계 문서이며 runtime 단계는 별도다. Book 생성·삭제, Import·Worker와 ADR-074/075의 나머지 후보는 각각 기존 채택 범위를 따른다.

## CA-P01 위임과 쓰기 주체

- Core가 기존 로그인과 CSRF를 검사하고 인증 principal에서 Member를 식별한다. 브라우저가 보낸 owner, 내부 자격이나 위임 header로 소유자를 정하지 않는다.
- Core→Go의 서비스 자격과 RS256 사용자 위임을 동시에 검증한다. `typ=refinvest-user-delegation+jwt`,
  `aud=refinvest:trading-review:account-book:v1`, `scope=trading-review:owner:accounts:create`에 정확히 일치해야 한다.
  현재 초기 caller는 `core-api`이며 `act.sub`를 실제 서비스 주체에 묶는다. `sub`는 양수 int64의 정규 십진 문자열이다.
  위임 수명·clock/크기 상한 수치는 실행 설계에서 이 profile에 명시한다.
- Go 호출자의 `createOwnerTradingAccount` 허용과 Core primary의 해당 operation 허용은 별도이며 기본 거부다.
  Core는 현재 Member·caller·issuer/kid/jti를 확인한다. Go→Core authority 자격은 Core→Go 자격과 분리한다.
  응답의 checkId·token hash·sub/actor/iss/aud/scope/jti/exp를 원 위임과 비교한다. 허용 결과 캐시는 두지 않는다.
- 단건·목록 scope와 초안의 공용 `trading-review:owner:create`로 생성 또는 재호출할 수 없다.
  전환 뒤 Go가 TR Account와 멱등 매핑을 쓴다. Core는 Member 권위와 인증·중계를 소유한다.
  독립적으로 선택하며 기본값은 비활성이다. Go를 선택한 POST는 실패하더라도 Core의 legacy 쓰기로 넘기거나 중계에서 자동 재전송하지 않는다.

## CA-P02 회원 차단과 commit

보장 기준은 **Core의 회원 차단 commit과 Go의 생성 또는 재호출 Tx 종료 순서**다. 같은 PostgreSQL primary에서 권한과 업무 Tx가 실제로 경합할 수 있어야 이 경로를 선택할 수 있다.

1. Go는 Tx 밖에서 Core authority를 확인하고 허용 응답의 Member와 `policyRevision`을 보관한다.
2. Go는 실제 생성 또는 재호출에 쓰는 Tx에서 해당 Member의 Auth 권한 행을 잠그고 허용 상태와 받은 revision을 검사한다.
   이 잠금과 Core의 회원 차단·재허용 갱신은 경합하며, 잠금은 Go의 Tx 종료까지 유지한다. 권한 검사 뒤 owner 범위의 멱등 키와 Account 상태를 결정한다.
3. 차단이 먼저 commit되면 Go는 403으로 거절하고 Account와 멱등 매핑을 쓰지 않는다. Go가 먼저 잠금을 보유하면 Core의 차단은 Go Tx 종료 이후 commit한다.
   차단 뒤 재허용으로 revision이 바뀌어도 이전 승인으로 진행하지 않는다. 허용 행이 있지만 revision이 달라진 경우 현재 Tx를 종료하고 새 authority 판정이 필요하다.
   같은 HTTP 요청에서 확인을 자동 반복하지 않는다. 확인할 수 없는 권한 상태는 503을 반환한다.

Core의 상태 갱신과 Go의 검사가 같은 권한 행을 사용하고 이를 우회하는 writer가 없는지 확인한다.
권한 DB 사용은 Auth가 제공하는 최소 접근 범위로 둔다. Go가 Auth 상태를 쓰거나 Auth 업무 테이블을 인계받지 않는다.
동일 Tx 접근과 전체 잠금 순서, 권한/timeout/오류 분류의 실제 증거가 준비될 때까지 기본 비활성을 유지한다.
권한 callback과 ID 공급의 외부 작업은 Account Tx 밖에서 수행한다. 이미 확정된 생성은 차단이나 연결 종료로 취소되지 않으며, 앞서 끝난 재호출 응답의 소급 회수는 보장하지 않는다.
이 commit 보장은 Member 차단을 대상으로 한다. caller·kid·jti는 접수 시의 현재 authority 검사를 받는다.

## CA-P03 키, 재호출과 결과 미확정

- 클라이언트는 논리 요청마다 `Idempotency-Key` 하나를 생성한다. 기존 ASCII `[A-Za-z0-9._~-]` 1~128자와 대소문자, `(owner, createTradingAccount, key)` 범위를 보존한다.
  fingerprint는 기존 venue·displayName의 UTF-8 길이 접두 SHA-256을 그대로 사용한다. Account와 멱등 완료 매핑을 같은 Tx에서 commit한다.
- 현재 권한 확인 뒤 기존 매핑의 소유자와 삭제 상태를 먼저 확인한다. 접근 가능한 같은 입력은 동기 201에 **같은 Account ID와 현재 ACTIVE/ARCHIVED metadata**를 반환한다.
  접근 가능한 다른 입력은 409다. 소유한 삭제가 상태 또는 retained tombstone으로 확인되면 입력 불일치가 함께 있어도 410이다.
  기존 Core의 fingerprint 우선과 다른 경우다. 기존 매핑이 가리키는 Account가 없고 삭제 증거도 없거나, 매핑이 손상됐으면 저장 정합성 오류로 처리한다.
  새 요청에서 기존 매핑이 없다는 판정은 아래의 직렬화 경계를 거쳐야 한다.
- 이전 Tx 결과가 불명확하면 primary의 원 키와 경합하는 멱등 저장 경로에서 다시 판정한다. 다른 connection의 SELECT miss만으로 rollback을 확정하지 않는다.
  기존 commit이면 현재 권한과 Guard를 통과해 같은 ID를 복구한다. 이전 Tx가 rollback되고 원 키를 확보하면 같은 키로 생성할 수 있다.
  결과를 확인할 수 없으면 503 `CREATE_ACCOUNT_OUTCOME_UNKNOWN`이며 `retryable: true`와 같은 키·같은 입력 안내를 반환한다.
- 브라우저 단절, 중계 응답 유실·검증 실패, timeout은 생성 실패나 미접수의 증거가 아니다. 중계가 내부 인증/operation 오류나 사용할 수 없는 upstream 응답을 받으면 502, 요청 예산이 만료되면 504로 매핑한다.
  응답 없이 끝났거나 502/503/504로 결과가 불명확하면 같은 키·입력과 새 유효 인증으로 복구한다. Core의 자동 POST 재시도나 새 키 발급을 사용하지 않는다.
- 기존 삭제·보존 정책 안에서 멱등 매핑과 삭제 증거를 대조한다. 보호 중인 키가 삭제·복구 뒤 조용히 신규 생성으로 돌아가는지 확인하고, 증거와 키가 따로 소실될 가능성이 있으면 이관 전에 해소한다.
  이 결정으로 새 TTL이나 보관 기간을 정하지 않는다.

## CA-P04 HTTP 호환과 오류

공개 DTO의 `venue`, `displayName`과 201 응답의 Account 필드를 보존한다. 이름은 유효한 문자열의 **UTF-16 코드 단위 1~100**을 HTTP 경계에서 적용한다.
보충 문자는 두 단위로 센다. NUL과 잘못된 UTF-8/단독 surrogate는 거절하고 유효한 문자열의 공백·정규화 형식은 그대로 유지한다.
응답은 canonical 양수 int64 문자열 ID와 저장된 생성 시각을 사용한다. 오류 envelope는 `code/message/traceId/retryable`이며,
검증된 trace 문맥을 연결한다. 응답은 no-store로 전달하고 자격·원문·내부 오류 원인은 노출하지 않는다.

| 공개 상태 | 의미 |
|---|---|
| 400/401 | 기존 요청·멱등 키 오류, Core 브라우저 인증 오류 |
| 403 | Core CSRF 또는 현재 Member 접근 거절 |
| 409 / 410 | `IDEMPOTENCY_PAYLOAD_CONFLICT` / `RESOURCE_DELETED` |
| 500 | 예상 밖 정합성 또는 내부 오류 |
| 502 | `UPSTREAM_SERVICE_ERROR` |
| 503 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE`, 확인되지 않은 commit의 `CREATE_ACCOUNT_OUTCOME_UNKNOWN` |
| 504 | `REQUEST_DEADLINE_EXCEEDED` |

확인되지 않은 결과의 503 메시지는 `계정 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.`로 고정한다.
중계는 확인된 같은 코드의 응답을 보존한다. 재시도 가능 표시는 이전 write의 성공·실패나 자동 재시도를 약속하지 않는다.

## 실제 수용 기준

| 범위 | 확인할 증거 |
|---|---|
| 위임 | 인증/CSRF 거절·읽기/공용 생성 scope·다른 audience/actor·현재 caller 거절에서 업무 조회/쓰기 없음 |
| 권한 경합 | 동일 primary에서 차단 먼저·생성 먼저·재호출 경합·차단 뒤 재허용·rollback과 만료, 실제 잠금/role/일관된 순서 |
| 멱등 | 기존 fingerprint, 동시 동일/상이 payload, 실제 COMMIT 응답 유실과 미확정 결과, 원 키 복구, 삭제+불일치 410, 손상 매핑 500 |
| 호환 | 같은 ID와 저장 시각, UTF-16 100/101 및 보충 문자, 실제 HTTP 오류·trace/no-store·시작과 종료 |
| 이관 | 기존 DB·ID/backup restore, key/Member 상태 및 단일 TR 쓰기 주체. 선택 실패 뒤 기존 writer로 재접수하지 않음 |

정적 검사는 계약 shape와 조합을 검증한다. 권한 DB 잠금·role, 장애 주입, Core→Go Main 경로와 운영 인계는 실제 증거가 필요하다.
