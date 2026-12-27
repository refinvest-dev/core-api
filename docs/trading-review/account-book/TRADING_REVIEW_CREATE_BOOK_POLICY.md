# CreateBook 쓰기 및 재호출 정책

**상태 ADR-090 채택.** 공개 `POST /trading-accounts/{tradingAccountId}/books`와 내부
`POST /internal/trading-review/v1/accounts/{accountId}/books`에 적용한다. [공개 OpenAPI](../../../openapi/core-api.yaml),
[내부 operation](../../../openapi/drafts/trading-review-account-book.yaml), [Member authority](../../../openapi/drafts/trading-review-member-authority.yaml)를 함께 읽는다.
Book 조회의 ARCHIVED 허용은 [ADR-083](TRADING_REVIEW_BOOK_METADATA_POLICY.md)을 따른다.

## CB-P01 위임과 쓰기 주체

- Core에서 브라우저 로그인과 CSRF를 확인하고 인증 principal로 Member를 식별한다. Go는 서비스 자격과 RS256 위임을 모두 검증한다.
  `typ=refinvest-user-delegation+jwt`, `aud=refinvest:trading-review:account-book:v1`, `scope=trading-review:owner:books:create`를 정확히 비교한다.
  초기 caller는 `core-api`이며 `act.sub`를 인증된 서비스 주체에 묶는다. `sub`는 canonical 양수 int64 십진 문자열이다.
- Go의 `createOwnerTradingBook` 허용과 Core authority의 해당 operation 허용은 각각 명시하며 기본 거부다.
  목록·단건·Account 생성·공용 `trading-review:owner:create` scope는 Book 생성 권한을 부여하지 않는다.
  Go→Core 권위 검사의 전용 자격을 사용한다. Member·caller·issuer/kid/jti의 현재 상태를 검사하고, 응답의 checkId·token hash·sub/actor/iss/aud/scope/jti/exp를 원 위임과 대조한다.
  현재 권위 결과의 캐시나 요청 내부의 자동 재확인은 사용하지 않는다.
- Go 생성 선택은 독립 설정이며 기본값은 비활성이다. 공개 POST를 Go에 연결하면 해당 Book 및 멱등 매핑의 쓰기 주체는 Go 하나다.
  Core는 인증·권위를 소유하고 결과를 중계한다. 오류·timeout 후 Core 자체 쓰기 또는 POST 자동 재전송으로 이어지지 않는다.

## CB-P02 권한·멱등·상위 상태의 트랜잭션 경계

1. Go는 업무 Tx 밖에서 Core authority의 허용과 `policyRevision`을 확인한다. 생성이나 재호출을 결정하는 각각의 Tx에서 동일 primary의 Auth Member 정책 행을 잠그고 현재 상태와 revision을 검증한다. 이 잠금을 Tx 종료까지 유지한다. 차단이 먼저 commit됐으면 `403 MEMBER_ACCESS_DENIED`다. Go가 먼저 잠갔다면 차단은 Go Tx가 종료된 뒤 commit한다. 다시 허용됐더라도 revision이 바뀌었거나 권한 상태를 확인할 수 없으면 `503 AUTHORITY_UNAVAILABLE`이다. Go는 Auth 상태를 쓰지 않는다.
2. 업무 잠금 순서는 Member → 기존 멱등 행 또는 새 키 선점 → 요청한 상위 Account Guard → 기존 Book 순이다. Member 이후의 멱등 조회는 직렬화를 위한 작업이다. 충돌 여부나 기존 Book을 외부에 판단하기 전에 상위 Account의 소유권과 현재 상태를 확인한다. 실제 writer·삭제·FK·trigger를 포함한 잠금 그래프와 DB role을 사전에 검증한다.
3. 상위 Account가 없거나 다른 owner면 `404 RESOURCE_NOT_FOUND`다. 본인 상위 Account가 ARCHIVED·삭제 상태이거나 소유한 tombstone이 있으면 신규·재호출 모두 `410 RESOURCE_DELETED`다. 기존 Core의 상태 매핑을 유지한다.
4. 유효한 상위 Account에서 이미 확정된 키의 fingerprint가 다르면 `409 IDEMPOTENCY_PAYLOAD_CONFLICT`다. 이름이나 timezone 외에도 상위 Account가 바뀌면 충돌한다. fingerprint가 일치할 때 기존 Book의 owner·상위 Account·venue·timezone과 현재 상태를 검증한다. ACTIVE면 같은 ID의 `201`, 비활성 또는 소유한 삭제 증거가 확인되면 `410`이다. 요청한 상위 Account의 삭제는 fingerprint 비교보다 먼저 판단한다. 다른 입력의 요청에는 기존 Book의 존재나 상태를 공개하지 않는다.
5. 완료 매핑이 잘못됐거나 삭제 증거 없이 대상이 없으면 500이다. 기존 매핑 손상으로 새 Book을 만들지 않는다. 새 유효 요청은 ACTIVE parent의 Account·owner·venue를 계승하고 Book과 완료 매핑을 같은 Tx에 저장한다. 허용과 요건을 재확인한 뒤 commit이 성공해야 201을 반환한다. 별도 DB 트랜잭션으로 유지되는 Snowflake 할당은 업무 Tx 밖에서 수행한다. 선행 조회 miss는 새 쓰기 권한의 확정과 동일하지 않다.

멱등 namespace는 `(owner, createTradingBook, key)`다. 같은 key를 신규 parent별 namespace로 재사용하지 않는다.
fingerprint는 canonical Account ID, displayName 원문, productFamily, positionMode, settlementAsset, reviewTimezone 원문의 순서와 기존 UTF-8 바이트 길이 접두·NUL 구분·SHA-256을 유지한다. 기존 key 및 fingerprint를 변환하지 않는다.

## CB-P03 Timezone과 레거시 재호출

- 신규 Book에는 버전과 digest가 고정된 Trading Review timezone catalog를 적용한다. 최초 기준은 현재 Go의 이름 598개와 SHA-256 `f19bc5fd1c91d82ab3385221111534039d5d703397f9a71e5c20678720992738`이다. 배포할 catalog와 Compute 입력 지원을 비교하고, 호스트 JDK의 timezone 집합으로 교체하거나 업데이트에 따라 자동 확장하지 않는다. 이 digest는 허용 이름 집합을 고정하며 계산에 사용한 시간대 규칙 버전은 기존 Compute 계약에서 관리한다. catalog 밖의 이름은 새 키로 생성할 수 없다. 현재 공개 응답은 `422 REVIEW_TIMEZONE_INVALID`다. [Go catalog 기준](https://github.com/refinvest-dev/trading-review-api/blob/36ddf76b15259bed7fd1f20c2f53747000b85336/internal/modules/tradingrecord/internal/domain/timezone/timezone_test.go)
- 기존 키 경로는 현재 Member·상위 Account·fingerprint·Book 상태와 관계를 먼저 판정한다. **그 요청의 원 fingerprint가 일치하고, 현재 접근 가능한 기존 Book에 동일한 timezone 문자열이 저장돼 있으면**, 해당 값이 현 catalog 밖이어도 그 Book의 metadata를 원문으로 재호출한다. 입력 형식 검증은 기존 키에도 적용한다. catalog 밖의 이름으로 다른 payload를 보내면 기존 키의 `409`를 유지한다. 잘못된 입력에 대한 과거 Core의 timezone 선행 `422`와 다른 경우다.
- 현 catalog 검사를 필요로 하는 Aggregate 복원이 레거시 재호출을 막는다면 업무 Tx와 기존 Guard를 공유하는 제한된 metadata 조회를 사용한다. 이 조회에서도 소유권·상위 관계·상태·매핑·불변 입력을 검증한다. 레거시 재호출은 timezone을 수정하거나, 신규 Book·Import·Compute를 생성하거나, Compute의 시간대 규칙을 재승인하는 기능을 제공하지 않는다.
- 전환 전 실제 인계 DB에서 catalog 밖 timezone과 참조 중인 `createTradingBook` 매핑을 조사한다. 전환할 범위에 해당 데이터가 있으면 같은 키 재호출과 삭제·손상 거절의 검증 증거를 확보한다. 조사 증거가 없거나 해당 레코드를 그대로 재호출할 수 없으면 영향받는 쓰기 전환을 보류한다. UTC fallback·alias 치환·기존 문자열이나 fingerprint의 재작성은 금지한다.

## CB-P04 HTTP와 결과 복구

- 경로의 Account ID와 두 응답 ID는 canonical 양수 int64 십진 문자열을 사용한다. JSON body에는 기존 5개 필드만 허용한다. displayName은 유효한 문자열의 UTF-16 코드 단위 1~100이며 공백과 Unicode 원문을 유지한다. NUL·잘못된 UTF-8·단독 surrogate는 거절한다. timezone은 비어 있거나 공백만인 입력을 거절하며 catalog 확인과 fingerprint에는 원문을 사용한다.
- `Idempotency-Key`는 기존 ASCII `[A-Za-z0-9._~-]` 1~128자 및 대소문자를 보존한다. Core는 요청당 하나의 키를 받는다. 생성과 성공 재호출은 기존 Core의 동일한 공개 9필드를 `201`로 반환한다. `createdAt`은 DB에 저장된 시각을 쓰며 ID를 JSON number로 보내지 않는다. `displayName`, `latestRevisionId`, `latestAnalysisRunId`는 이 응답에 포함하지 않는다.
- 오류는 `code`, `message`, `traceId`, `retryable`로 전달한다. 브라우저 응답에 `no-store`를 적용한다. Core는 검증된 Go 응답의 status와 본문을 보존하고 검증된 trace를 연결하며, 내부 자격·위임·baggage·원문 오류를 노출하지 않는다.

| 구간 | 코드 |
|---|---|
| 400 | `REQUEST_INVALID`, `IDEMPOTENCY_KEY_INVALID` |
| 401·403 | 브라우저 `AUTHENTICATION_REQUIRED`, `CSRF_VALIDATION_FAILED`, 현재 권위 `MEMBER_ACCESS_DENIED`. 내부 인증·위임·operation 거절은 Core에서 502로 매핑 |
| 404·409·410·422 | `RESOURCE_NOT_FOUND`, `IDEMPOTENCY_PAYLOAD_CONFLICT`, `RESOURCE_DELETED`, `REVIEW_TIMEZONE_INVALID` |
| 500·502 | `INTERNAL_ERROR`, 사용할 수 없는 Go 응답 또는 내부 인증·위임·operation 오류의 `UPSTREAM_SERVICE_ERROR` |
| 503·504 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE`, `CREATE_BOOK_OUTCOME_UNKNOWN`, 요청 예산 만료의 `REQUEST_DEADLINE_EXCEEDED` |

commit 응답을 잃으면 같은 primary에서 원 키와 경합하는 저장 경로로 재판정한다. 별도 SELECT의 miss만으로 rollback을 단정하지 않는다.
commit이 확인되면 현재 권한과 Guard를 통과한 같은 ID를 반환하고, rollback이 확인되면 원 키를 선점한 뒤 진행할 수 있다.
결과를 끝내 확인하지 못하면 `503 CREATE_BOOK_OUTCOME_UNKNOWN`, `retryable: true`, 메시지 `Book 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.`를 반환한다.
응답 유실·연결 취소·502/503/504는 생성 실패나 취소의 증거로 사용하지 않는다. 클라이언트는 새 유효 인증과 같은 키·입력으로 복구한다.
Book 생성은 동기 요청이다. 이미 commit된 생성의 취소나 별도 장기 작업이 생기지 않는다.

## 실제 수용 기준

| 검증 | 필요한 증거 |
|---|---|
| CB-A01 | 브라우저 JWT·CSRF, Book 전용 scope·audience/actor 및 독립 operation 거부. 다른 권한을 사용하면 Go 업무 조회·쓰기가 시작되지 않음 |
| CB-A02 | 동일 primary에서 Member 차단·재허용과 생성/재호출, 삭제 경합 양쪽 순서. 같은 Tx의 현재 revision, 멱등 매핑 rollback, 실제 role과 lock graph |
| CB-A03 | 상위 Account 404/410, Book 비활성 410, 다른 Account·입력 409, 손상 매핑 500. 동시 동일/다른 입력과 기존 fingerprint |
| CB-A04 | 실제 COMMIT 응답 유실과 원 키 재판정. 불명 결과의 code·retryable·메시지. 신규 ID를 소비하지 않는 정상 재호출 |
| CB-A05 | UTF-16 100/101·보충 문자·path 범위·9필드 DTO·시간 정확도·trace/no-store·Go 응답 보존, 양쪽 일반 Main의 opt-in·종료 |
| CB-A06 | 고정 catalog 차이와 실제 이관 재고. catalog 밖의 새 키 422 및 보존 대상 레거시 재호출, foreign·삭제·손상 거절. 기존 DB·ID·restore, 단일 writer 전환 |

OpenAPI 검사는 형식·코드·scope의 정합성을 확인한다. 실제 PostgreSQL·Core→Go HTTP·운영 전환 증거는 각 수용 검증에서 기록한다.
