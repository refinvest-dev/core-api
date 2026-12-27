# CreateImportSession HTTP와 Member 권위 정책

**ADR-091 채택.** 공개 `POST /trading-books/{tradingBookId}/imports`와 내부 `POST /internal/trading-review/v1/books/{bookId}/imports`에 적용한다. 신규 접수·pin·같은 키 재호출에는 [ADR-084](TRADING_REVIEW_IMPORT_CREATE_POLICY.md)와 [ADR-085](../../DECISIONS.md#adr-085--import-pin-hash-terms-snapshot-and-approval-provenance)를 적용한다. [공개 OpenAPI](../../../openapi/core-api.yaml), [내부 OpenAPI](../../../openapi/drafts/trading-review-import.yaml), [Member authority](../../../openapi/drafts/trading-review-member-authority.yaml)를 함께 읽는다. ADR-076의 나머지 operation은 초안 상태다.

## 위임과 중계

- Core는 브라우저 JWT·CSRF를 검사하고 인증 principal에서 Member ID를 얻는다. Go는 전용 서비스 credential과 RS256 위임을 모두 확인한다. `typ=refinvest-user-delegation+jwt`, `aud=refinvest:trading-review:import:v1`, `scope=trading-review:import:create`를 정확히 비교한다. `sub`는 canonical 양수 int64 십진 문자열이며 `act.sub`는 인증된 `core-api`에 바인딩한다. 서명 key 등록·회전과 JWT 상한 4,096 bytes, 최대 수명 60초, `nbf=iat`, clock skew 5초는 기존 Book 생성 profile과 동일하게 적용한다.
- Go ingress와 Core authority의 `createOwnerTradingImportSession` 호출 허용은 각각 명시하며 기본 거부다. Core→Go 자격과 Go→Core 권위 자격은 분리한다. 권위 검사는 현재 Member·caller·issuer/kid/jti 상태를 확인하며 Go는 응답의 checkId·token hash·sub/actor/iss/aud/scope/jti/exp를 원 위임과 대조한다. 승인 응답의 `policyRevision`은 해당 Member의 revision이다. 이 응답을 다른 요청 권한으로 캐시하거나 요청 내부에서 새 권위 RPC로 재시도하지 않는다.
- Main의 생성 중계와 내부 POST는 각각 명시적으로 켜며 기본값은 비활성이다. 중계를 선택한 공개 POST의 쓰기 주체는 Go 한 곳이다. Core는 기한 만료나 상위 서비스 오류에서 POST를 다시 보내거나 기존 Core 쓰기를 호출하지 않는다.

## 저장과 현재 응답

1. Go는 업무 Tx 밖에서 Core authority의 현재 허용을 확인한다. 생성·같은 키 재호출·복구를 결정하는 Tx마다 동일 PostgreSQL primary의 Auth Member 행을 공유 잠금으로 읽고 현재 허용과 승인 revision을 비교한다. 차단이 먼저 커밋되면 `403 MEMBER_ACCESS_DENIED`다. Go가 먼저 잠그면 Member 차단 쓰기는 Go Tx 종료까지 기다린다. 현재 허용 상태라도 revision 불일치·행 부재·권위 확인 장애는 `503 AUTHORITY_UNAVAILABLE`이다. caller/key/jti는 요청별 authority 시점에 확인하며 Member 행 잠금의 보장은 Member 상태에 적용한다.
2. Member 검증 뒤 원 요청 namespace의 멱등 fence, Account·Book의 현재 Guard, 기존 Session의 순서로 접근한다. 경쟁 경로가 동일 순서에 참여하도록 실제 SQL·삭제 writer·FK 잠금을 검증한다. 신규 Session, pin/출처, 완료 매핑은 같은 Tx에서 저장한다. 신규 pin 준비와 영속 ID 발급은 업무 Tx 밖에서 수행한다. 성공한 재호출은 승인 registry의 현재 label·신규 ID에 의존하지 않는다.
3. 신규 접수와 접근 가능한 같은 키 재호출은 모두 `201`이다. Go는 명령의 원 Session ID를 받아 커밋 이후 같은 primary에서 일관된 읽기 Tx로 현재 `TradingImportSession` 전체를 구성한다. 조회 경로는 Member 공유 잠금이 가능한 PostgreSQL `READ WRITE` 모드에서 실행한다. 기존 승인 revision과 현재 Member, owner·요청 Book과의 관계·상위/Session Guard를 다시 확인한다. 조회는 현재 접근 가능한 상태·artifact metadata·공개 pin 및 결과/실패 필드를 사용한다. 원 Session이 `VALIDATING` 또는 terminal 상태로 진행됐으면 현재 상태를 반환한다. raw-only 삭제 이후의 재호출은 현재 보이는 metadata를 반환하며 삭제된 raw 접근을 부여하지 않는다. 현재 접근이 차단되거나 조회에 실패하면 해당 오류를 반환한다. 원 접수 커밋은 유지된다.

## 요청과 응답 경계

- 경로 ID는 canonical 양수 int64의 십진 문자열이다. query·경로 escape·중복 Content-Type/Idempotency-Key·중복/미등록 JSON 필드·잘못된 UTF-8·단독 surrogate를 거절한다. `application/json`의 전송 본문은 두 서버에서 최대 8,192 bytes를 검사한다. 지원하지 않는 본문 형식과 상한 초과는 `400 REQUEST_INVALID`다. 요청의 다섯 필드와 기존 nullable 규칙을 적용한다. `clientRequestReference`의 최대 100 Unicode scalar를 확인하고 디코딩된 문자열의 공백과 Unicode 형태를 유지한다. JSON escape 표기 차이는 같은 문자열 값이다.
- Core는 단일 `Idempotency-Key`를 그대로 전달한다. 외부가 준 Authorization·위임·owner·baggage는 전달 경계에서 제거하고 내부 자격과 유효한 trace를 구성한다. Core는 Go 응답의 status·media type·DTO/오류 코드·trace를 검증하고, 성공 시 요청 Book과 응답 Book을 대조한 뒤 status와 본문 바이트를 보존한다. 응답은 `Cache-Control: no-store`를 적용하며 Core의 JWT·CSRF 거절도 포함한다. Core의 응답 상한은 구현에서 전체 상태·기존 세션의 최대 DTO 검증과 함께 확정한다.
- 요청·권위 검사는 유한한 기한을 사용하고 권위 검사의 예산은 남은 요청 예산 이하다. 이 POST는 세션 접수를 동기 처리한다. 브라우저 취소·응답 유실은 이미 커밋된 접수에 영향을 주지 않는다.

## 공개 오류와 원 키 복구

| 상태 | 코드와 의미 |
|---|---|
| 400 | `REQUEST_INVALID`, `IDEMPOTENCY_KEY_INVALID` |
| 401·403 | 브라우저의 `AUTHENTICATION_REQUIRED`, `CSRF_VALIDATION_FAILED`, 현재 Member 거절의 `MEMBER_ACCESS_DENIED` |
| 404·409·410 | foreign·부재 `RESOURCE_NOT_FOUND`, 접근 가능한 상위에서 다른 입력 `IDEMPOTENCY_PAYLOAD_CONFLICT`, 소유한 비활성·삭제 범위 `RESOURCE_DELETED` |
| 422 | `SOURCE_TIMEZONE_INVALID`, `REVIEW_TIMEZONE_INVALID`, Book과 호환되지 않는 `POSITION_MODE_UNSUPPORTED`, 요청한 정책이 지원 범위 밖인 `VERSION_UNAVAILABLE` |
| 500·502 | 저장 정합성/내부 오류 `INTERNAL_ERROR`, 사용할 수 없는 Go 응답이나 Go ingress의 내부 인증·위임·호출자 거절 `UPSTREAM_SERVICE_ERROR` |
| 503·504 | 권위 장애 `AUTHORITY_UNAVAILABLE`, 공급/DB/조회 가용성 장애 `TRADING_REVIEW_UNAVAILABLE`, 업무 commit 결과 미확정 `CREATE_IMPORT_SESSION_OUTCOME_UNKNOWN`, 요청 기한 만료 `REQUEST_DEADLINE_EXCEEDED` |

공개 오류는 `code`, `message`, `traceId`, `retryable`을 사용한다. `502`·`503`·`504`의 `retryable`은 true다. `CREATE_IMPORT_SESSION_OUTCOME_UNKNOWN`의 메시지는 `ImportSession 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.`로 고정한다. 확인된 업무 commit 미확정은 요청 기한과 겹쳐도 `503` 의미를 유지한다. 확인된 commit 뒤 조회가 실패하면 현재 접근/조회 오류를 사용한다.

동일 키와 입력을 새 유효 인증으로 제출하면 같은 PostgreSQL primary의 원 요청 fence에서 재판정한다. commit이 확인되면 원 ID로 현재 응답을 조립하고, rollback이 확인되면 같은 키를 선점해 진행할 수 있다. 단일 SELECT miss로 rollback을 확정하지 않는다. 응답 유실·`502`·`503`·`504` 뒤 클라이언트도 원 키와 원 입력을 유지한다.

## 수용 기준

| 검사 | 실제 구현에서 필요한 증거 |
|---|---|
| 위임과 중계 | JWT/CSRF, scope·audience·actor·operation 교차 거절, 내부 거절의 502 변환, no-store·trace·원 응답 바이트, 응답 유실 뒤 Core POST 호출 횟수 |
| PostgreSQL 권위와 Guard | 차단/저장이 먼저인 경합 양방향, 재허용 revision 변경, 응답 조회 전 차단, 키·Guard·삭제·기존 writer 잠금 순서 |
| 신규와 기존 재호출 | 하나의 Session/pin/매핑, current 변경·승인 공급 장애·진전 상태·raw-only·archive/full 삭제·손상 데이터, 기존 Session의 완전한 공개 DTO |
| 입력과 복구 | Unicode scalar 100/101, 단독 surrogate와 U+FFFD, escape 값 등가, 신규 승인 미지원과 공급 장애 구분, 실제 COMMIT 응답 유실·조회 실패 뒤 원 키 복구 |
| 서비스 실행 | Core·Go 독립 활성화와 종료, 실제 권위 왕복·동일 primary·SQL role, 레거시 재고와 단일 쓰기 주체 전환 |
