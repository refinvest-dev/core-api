# Raw-only 삭제의 위임·접수·완료 정책

[ADR-098](../../DECISIONS.md#adr-098--raw-only-deletion-delegation-and-completion)은 Go가 소유하는
`DeleteTradingSourceArtifact`에 적용한다. 공개 `DELETE /trading-source-artifacts/{artifactId}`와
`GET /trading-deletion-requests/{deletionRequestId}`는 [기존 API](../TRADING_REVIEW_API.md)를 따른다.
[ADR-097 이관 정책](TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)의 단일 Writer 조건에서 Raw-only를 먼저 준비한다.

## 내부 HTTP와 Member 권위

| 항목 | 계약 |
|---|---|
| Go 경로와 operation | `DELETE /internal/trading-review/v1/source-artifacts/{artifactId}`, `deleteOwnerTradingSourceArtifact` |
| 위임 프로필 | `typ=refinvest-user-delegation+jwt`, `aud=refinvest:trading-review:import:v1`, `scope=trading-review:import:artifact:delete`를 정확히 확인한다. 기존 Import의 RS256·키·TTL 규칙을 따른다. |
| 호출자 허용 | Go ingress와 Core Member Authority에 같은 operation을 각각 등록한다. 기본값은 거부다. 초기 호출자는 `core-api`이며 서비스 인증의 주체와 `act.sub`가 일치해야 한다. Upload·read·Book/Account delete scope로 호출할 수 없다. |
| 입력 | canonical 양수 int64 십진 ID와 ASCII `[A-Za-z0-9._~-]` 1~128자의 단일 `Idempotency-Key`를 받는다. Go 내부 경로에는 query와 body가 없으며, owner·scope·generation은 서버가 결정한다. |

Core는 브라우저 인증과 CSRF를 처리하고 검증된 Member를 위임한다. 기존 공개 경로에서 허용하던 유효한
숫자 ID 표기는 같은 canonical ID로 중계한다. 공개 입력 호환과 내부의 엄격한 입력 검사를 각각 검증한다.
Core는 계약에 맞는 Go status·본문을 보존하며 trace를 연결하고 `Cache-Control: no-store`를 적용한다.
내부 서비스 인증·위임 검사의 실패와 계약을 벗어난 응답은 `502 UPSTREAM_SERVICE_ERROR`로 중계한다.
현재 Member의 업무 거절은 `403 MEMBER_ACCESS_DENIED`로 보존한다. Core의 DELETE 자동 재전송과 Kotlin 쓰기
fallback은 금지한다. [위임 공통 정책](../access/TRADING_REVIEW_OWNER_QUERY_AUTH_POLICY.md) ·
[Import 권위와 Tx 검증](../import/TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md)

Go는 원 위임에 결속된 현재 Member 권위 응답을 확인한다. 동일 PostgreSQL primary의 업무 Tx에서
Member 정책 행을 공유 잠금으로 읽고 Active 여부·쓰기 허용·권위 revision을 검증한다. 현재 권위 검증은
최초 접수, 원 키 재호출, 새 키 결속에 모두 적용한다. Member 차단이 먼저 커밋하면 거절하고,
허용 상태라도 승인 revision이 달라졌거나 권위를 확정할 수 없으면 `503 AUTHORITY_UNAVAILABLE`이다.
Go는 Member 정책 행을 수정하지 않는다.

## 접수, 원 키와 요청 영수증

원 namespace `(owner, deleteTradingSourceArtifact, key)`와 fingerprint를 유지한다. Fingerprint는
canonical 대상 ID 한 필드의 `decimal(byte length) + NUL + UTF-8 bytes`에 대한 SHA-256 소문자 hex다.
현재 권위와 namespace를 확인한 후, 대상 조회에 앞서 키의 기존 결속을 판단한다.

| 입력과 영속 상태 | 결과 |
|---|---|
| 같은 키·같은 대상에 온전한 매핑이 있음 | 보존된 owner·target type·ID·scope를 확인하고 원 요청의 현재 상태를 `202`로 반환한다. Artifact나 부모 행이 제거된 뒤에도 적용한다. |
| 같은 키·다른 유효 ID | 대상 존재 여부를 조회하기 전에 `409 IDEMPOTENCY_PAYLOAD_CONFLICT`를 반환한다. |
| 새 키·같은 대상의 원 요청이 있음 | 원 요청의 현재 권위를 확인하고 새 키를 같은 요청에 영속 결속한다. 원 요청과 새 키 결속의 경합을 직렬화해 원 요청을 하나로 유지한다. |
| 예약된 키가 가리키는 요청이 없거나 매핑·원 요청 연결이 손상됨 | `500 INTERNAL_ERROR`. 키를 재할당하거나 원 요청을 재생성하지 않는다. 정상 보관 만료는 대상 및 소유 근거가 남아 있는지에 따라 판정한다. |
| 새 키·새 대상 | 현재 저장 관계와 Guard를 검증한 뒤 한 Tx에서 접수한다. |

지난 요청의 ID·generation·요청 시각·원 affected counts와 provenance는 보존한다. `COMPLETED`와
`FAILED` 역시 같은 요청 ID의 `202`다. 새 키 결속은 새 삭제나 재실행을 시작하지 않는다.
terminal 실패의 복구는 원 실패를 보존하는 별도 remediation으로 처리한다.
현재 Core의 손상 매핑 응답은 `404`다. Go에서 `500`으로 구분하므로 전환 전에 남은 매핑과 원 요청을
대조한다. [Core의 기존 접수](https://github.com/refinvest-dev/core-api/blob/f31ac20d05bf97acbb03c0a987327d9ae63b407f/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/importsession/deleteartifact/DeleteTradingSourceArtifactService.kt)

최초 접수는 `Artifact → Session → Book → Account`를 서버의 저장 관계로 따라가며 잠금 아래 다시 확인한다.
대상이 없거나 다른 owner면 같은 `404 RESOURCE_NOT_FOUND`를 반환한다. 확인된 소유 대상의 신규 접수는
기존 Core와 같이 ACTIVE Account·Book, 삭제로 차단되지 않은 Session, ACTIVE 또는 RETENTION_SCHEDULED
artifact로 제한한다. 이 조건이 충족되지 않으면 `410 RESOURCE_DELETED`다. ARCHIVED 부모 아래 신규
Raw-only 접수 확대는 별도 제품 정책으로 검토한다. 보존된 원 요청의 재호출은 위 표의 현재 권위와 원 요청 범위로 판정한다.

하나의 실제 Tx에서 대상 원본 접근·재파싱·grant 차단, 해당 입력을 사용하는 실행의 무효화, Raw-only generation,
`TRADING_SOURCE_ARTIFACT / RAW_ONLY` DeletionRequest, 원 매핑·요청 시점 count·정리 범위·필수 checklist를
저장한다. 새 count는 artifact 1과 나머지 0, `snapshotStatus=REQUEST_TIME_SNAPSHOT`이다. 기존
`LEGACY_PARTIAL` 또는 snapshotStatus 누락은 보존한다. 영향을 받는 VALIDATING Session은
`PROCESSING_FAILED / SOURCE_ARTIFACT_DELETED`로 전이하며 늦은 결과 발행을 막는다.
원본 삭제는 다른 artifact와 이미 공개된 Ledger Revision·Analysis, 기존 계약에서 허용한 canonical 입력 사용을
보존한다. Book 삭제 generation이나 Run의 불변 `sourceDeletionGeneration`을 원본 삭제 generation으로 덮어쓰지 않는다.
같은 Scope Guard에 참여할 쓰기 경로와 실제 SQL 잠금 순서는 저장 설계에서 검증한다.

## 공개 응답과 접수 deadline

| 상태 | 코드 또는 의미 |
|---|---|
| 202 | 커밋한 접수 또는 현재 권한으로 확인한 원 요청의 기존 `DeletionRequest` DTO |
| 400 | `REQUEST_INVALID`, `IDEMPOTENCY_KEY_INVALID` |
| 401 | `AUTHENTICATION_REQUIRED` |
| 403 | `CSRF_VALIDATION_FAILED`, `MEMBER_ACCESS_DENIED` |
| 404 | `RESOURCE_NOT_FOUND` |
| 409 | `IDEMPOTENCY_PAYLOAD_CONFLICT` 또는 롤백이 확인된 재시도 가능 경합의 `CONCURRENT_MODIFICATION` |
| 410 | `RESOURCE_DELETED` |
| 500 | `INTERNAL_ERROR` |
| 502 | `UPSTREAM_SERVICE_ERROR` |
| 503 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE`, `DELETE_SOURCE_ARTIFACT_OUTCOME_UNKNOWN` |
| 504 | `REQUEST_DEADLINE_EXCEEDED` |

공개 오류는 기존 `code/message/traceId/retryable` 네 필드를 사용한다. 정상적인 동일 대상 경합은 원 요청의
`202`로 해결한다. 커밋 응답 유실은 같은 primary의 원 namespace 직렬화와 영수증으로 확인하며, 잠금 없이
조회한 결과가 비어 있다는 사실만으로 롤백을 확정하지 않는다. 접수 결과를 끝내 확인할 수 없으면
`503 DELETE_SOURCE_ARTIFACT_OUTCOME_UNKNOWN`과 `retryable: true`를 반환한다. 메시지는
`원본 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 원본으로 다시 시도해 주세요.`를 사용한다.

중계 오류 `502/503/504`나 브라우저 연결 종료 뒤 결과를 확인할 때는 유효한 인증과 같은 대상·키를 쓴다.
짧은 HTTP 접수 deadline이 끝나도 커밋한 삭제는 Worker가 이어간다. HTTP 요청 예산과 Worker의 단계별
timeout·lease는 별도이며, live purge의 24시간 SLA는 원 접수 시각을 기준으로 한다. 원 요청 재호출과 Worker
재시작은 이 기한을 갱신하지 않는다.
기존 상태 GET은 현재 권위와 소유권을 확인하는 읽기 경로다. 초기 Core의 read-only GET이 동일 primary의 Go 요청을
진행·완료·실패 상태에서 읽을 수 있어야 하고, 호환 상태 경로를 확보한 뒤에만 위임을 활성화한다.

## Worker 완료와 겹치는 삭제

Worker는 영속 정리 범위와 유효한 lease를 사용한다. Compute·Object Storage 호출은 DB Tx 밖에서 수행하고
현재 요청·generation·lease/version을 검증한 뒤 짧은 Tx에서 증거를 저장한다. `COMPLETED`에는 대상의
원본 객체, 키·접근 수단, 임시 사본, 영향받는 Normalization 실행의 실제 부재가 모두 필요하다.
취소 응답, lease 만료, TTL 또는 원격 `404`만으로 완료할 수 없다.
[Runtime 부재 계약](../compute-protocol/TRADING_RUNTIME_DELETION.md) · [수명주기 SLA](../TRADING_DATA_LIFECYCLE.md#8-삭제-sla와-backuprestore)

- Compute job ID를 잃어도 원 Run ID로 실행 삭제를 요청한다. 각 요청에서 응답의 Run·Session·불변 source generation과
  삭제 요청 ID·삭제 generation을 대조한다. `PENDING`이면 차단을 유지하고 `ABSENT`를 검증한 뒤 해당 실행의 checkpoint를 기록한다.
- 서로 다른 원본의 요청이 같은 Run에 영향을 주면, 각 요청은 그 Run의 불변 입력 identity와 자기 요청·generation으로
  부재 응답을 확인할 수 있다. Compute의 Run 단위 tombstone과 요청별 receipt를 사용한다.
  한 요청의 lease·checkpoint를 다른 요청에 복사하지 않는다.
- 먼저 접수된 Raw-only와 상위 Session·Book·Account 삭제가 겹치면 원 요청·소유 관계와 정리 의무를 보존한다.
  상위 요청이 하위 증거를 사용하려면 현재 범위에서 같은 자원 identity, 원 요청과 generation, 실제 부재와 재생성 차단을
  확인한다. 범위나 증거가 미확인이면 완료를 보류한다. 정리 작업의 claim, 의존 관계 저장과 재시작 순서는 저장 설계에서 검증한다.

## 수용 조건과 적용 순서

[기존 삭제 시나리오](../TRADING_REVIEW_ACCEPTANCE.md#tr-acc-delete-003--immediate-raw-only-deletion)
`TR-ACC-DELETE-003/004/005/009/011/012/013`에 다음 증거를 연결한다.

- 전용 권한의 교차 사용 거절, Member 차단과 접수의 양쪽 커밋 순서, 재호출에서 현재 권위 확인, 실제 Core 중계와 기존 상태 GET.
- 원 키·새 키의 동일 대상 경합, 타 대상 키 충돌, 소유 관계 차단, legacy 매핑과 count 보존, 접수 Tx 롤백과 커밋 응답 유실 복구.
- 업로드·검증·grant·늦은 발행과의 경합, Compute 생성 응답 유실, 같은 Run을 공유하는 원본 및 상위 삭제와의 경합,
  Worker 중단·재시작·부분 실패, 부재 확인 뒤에만 완료되는 흐름.
- 다른 원본 및 이미 공개된 Ledger·Analysis와 허용된 canonical 입력의 유지, 대상 원본 조회·Adapter reparse 차단.

## OpenAPI 반영과 소비자 검증

[공개 DELETE](../../../openapi/core-api.yaml), [내부 Import DELETE](../../../openapi/drafts/trading-review-import.yaml)와
[Member Authority](../../../openapi/drafts/trading-review-member-authority.yaml)에 반영했다. 기존 공개 스펙에 빠진
`410`은 실제 Core의 차단 응답을 명시한다. 공개·내부 `202`는 같은 Raw-only 타입의 기존 DeletionRequest를 반환한다.
신규 집계와 legacy의 부분·누락 상태를 함께 검증하며, 원본 scope에 해당하지 않는 primary·backup purge는 기존 응답의
`NOT_APPLICABLE`로 표현한다. 공유 상태 GET의 경로나 DTO는 그대로다.

Core 중계 구현에서 다음을 확인한다.

- 기존 브라우저 숫자 ID를 손실 없이 canonical ID로 전달한다. `Idempotency-Key`는 대소문자를 포함해 원문을 유지하고
  인증과 CSRF를 처리한 뒤 내부 호출을 구성한다. 전용 operation은 기본 비활성으로 시작한다.
- Go의 계약에 맞는 `202`·업무 오류는 status·본문과 trace를 보존한다. 내부 서비스 인증·위임의 `401`,
  `403 CALLER_NOT_ALLOWED` 및 잘못된 Go 응답은 공개 `502`로 변환한다. 업무 권한의
  `403 MEMBER_ACCESS_DENIED`는 그대로 전달한다.
- `409 IDEMPOTENCY_PAYLOAD_CONFLICT`는 재시도 불가, 롤백을 확인한 `409 CONCURRENT_MODIFICATION`은
  재시도 가능으로 구분한다. `503 DELETE_SOURCE_ARTIFACT_OUTCOME_UNKNOWN`과 `504` 또는 연결 종료 뒤에는
  같은 대상·키로 결과를 확인한다. 전송 계층이나 Core가 자동으로 다시 쓰지 않는다.
- 같은 ID로 기존 상태 GET을 호출해 접수·완료·실패 및 legacy 상태가 올바르게 반환되는지 확인한다.

정적 검사는 schema·예제·exact scope와 교차 프로필·오류 상태를 확인했다. snapshot 전파, 실제 Core 중계·Go/Worker
구현, Member Tx 동시성·부재 수용은 후속이다.
운영 인계는 Raw-only와 ImportSession 모두의 처리·상태 경로와 [ADR-097](TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)의
단일 Writer 조건을 검증한 뒤에 진행한다.
Core Auth의 Member 잠금 함수와 caller 권한 이름은 [리뷰 후보](drafts/TRADING_REVIEW_RAW_DELETION_WIRE_DRAFT.md)에서 별도로 검토한다.
