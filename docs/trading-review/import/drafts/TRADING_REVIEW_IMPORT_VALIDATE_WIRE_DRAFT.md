# Import validate Member 잠금·caller 권한·설정 key 후보

상태: **리뷰 후보**. [ADR-099](../TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md)의 채택 범위인 ImportSession 검증 접수 POST 하나에 연결한다.
이 문서는 Core Auth가 소유할 Member 잠금 함수·caller 권한의 **이름과 계약**, 그리고 Go 배포 설정 key와 Core 기존 설정의
**대응·불일치**만 후보로 정의한다. 정책, 접수·오류·버전·재호출 의미는 채택 정본이 정하며 여기서 다시 승인하거나 바꾸지 않는다.
Core 발급·Auth 구현·Go 활성화는 별도로 검증한다. [Raw-only 선례](../../deletion/drafts/TRADING_REVIEW_RAW_DELETION_WIRE_DRAFT.md)와
[Account 선례](../../deletion/drafts/TRADING_REVIEW_DELETE_ACCOUNT_WIRE_DRAFT.md)와 같은 형식이며 그 후보를 이 operation에 상속하지 않는다.

## 요청과 권한

| 항목 | 값 |
|---|---|
| 기존 공개 operation | `validateTradingImportSession` · `POST /trading-import-sessions/{importSessionId}/validation` |
| 내부 operation | `validateOwnerTradingImportSession` · `POST /internal/trading-review/v1/import-sessions/{sessionId}/validation` |
| 서비스·위임 | TLS, Core 서비스 credential과 RS256 사용자 위임 모두 필요. 쓰기 profile |
| audience·scope | `refinvest:trading-review:import:v1` · `trading-review:import:validate` |
| caller 권한(후보) | `core-api`의 별도 Validate 권한. Core Auth의 설정 컬럼은 `import_validate_allowed`, 기본값은 거부 |
| Member 잠금 함수(후보) | `lock_trading_import_validate_member(target_member_id bigint, approved_revision bigint) → boolean` |
| 대상과 멱등 키 | 경로의 Session ID, 단일 `Idempotency-Key`, body는 `{}` 또는 `targetVersionSet`(객체·`null`) |

서명·issuer·시간·actor·scope 검증과 요청·오류 의미는 [ADR-099 정책](../TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md)과
[위임 프로필](../TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md#위임과-중계)을 따른다. 이 후보는 그 목록에 항목을 더하지 않는다.
[내부 Import OpenAPI](../../../../openapi/drafts/trading-review-import.yaml)의 `validateOwnerTradingImportSession`과
[Member authority](../../../../openapi/drafts/trading-review-member-authority.yaml)의 exact scope `trading-review:import:validate`는 이미 반영되어 있으며,
함수·컬럼·설정 key 이름은 wire에 노출되지 않아 OpenAPI에 옮기지 않는다.

## caller 권한

`import_validate_allowed`는 `core-api` caller가 이 operation 하나를 호출해도 되는지만 나타낸다. 기본값은 거부이며
명시 부여 전에는 위임 발급과 Member 잠금이 모두 거절한다. 다음 권한으로 대체하거나 겸용할 수 없다.

- 같은 Import audience의 생성(`import_create_allowed`)·단건/목록 read(`import_session_get_allowed`·`import_session_list_allowed`)·
  업로드(`import_artifact_upload_allowed`)·Raw-only 삭제(`artifact_delete_allowed`) 권한.
- Account·Book 삭제 권한(`account_delete_allowed`, `book_delete_allowed`).
- [ADR-110](../TRADING_REVIEW_IMPORT_RETRY_POLICY.md)의 재시도 scope `trading-review:import:retry`와 그 권한(후보 `import_retry_allowed`).

위임 scope `trading-review:import:validate`와 caller 권한은 각각 검증한다. 하나가 맞아도 다른 하나를 대신하지 않는다.
Go ingress와 Core Member Authority는 같은 operation을 각각 등록하며, 한쪽의 허용이 다른 쪽의 허용이 아니다.
Go 쪽 배포 설정의 대응 key는 `callers[].validateImportAllowed`(`core-api`에만 부여)이며 Core 컬럼과는 별개의 설정이다.

## Member 잠금 함수

Core Auth는 Go가 쓰는 동일 PostgreSQL primary에 `lock_trading_import_validate_member`를 제공하는 안이다.

| 반환 | 의미 |
|---|---|
| `true` | 현재 Member가 허용 상태이고 `core-api`의 `import_validate_allowed`가 켜져 있으며 권위 revision이 `approved_revision`과 같다. 행을 호출 Tx 끝까지 공유 잠근다. |
| `false` | Member 차단, caller 비활성·미허용(`import_validate_allowed` 포함)으로 현재 상태가 명시 거절이다. ADR-099 오류표대로 Go는 `403 MEMBER_ACCESS_DENIED`로 거절한다. |
| `NULL` | 정책 미준비, revision 불일치, Member·caller 정보 누락처럼 권위를 확정할 수 없다. ADR-099 오류표대로 Go는 `503 AUTHORITY_UNAVAILABLE`로 거절하며 허용으로 대체하지 않는다. |

함수는 정책 행과 필요한 caller 행, Member 행을 공유 잠금으로 읽으며 수정하지 않는다. 복구 중인 standby에서는 NULL이다.
Auth가 함수와 권한을 소유하고 Go는 실행 권한만 사용한다. 이 잠금은 ADR-099 "접수 조건과 원자성"의 Member 최종 효력 확인이며
[ADR-095 업로드](../TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md)와 같은 의미다. 함수가 함수 밖 오류(연결·타임아웃)로 값을 돌려주지
못하면 Go는 NULL과 같이 `503 AUTHORITY_UNAVAILABLE`로 처리한다.

### 함수 본문 형태: 선택 필요

기존 Core 함수는 두 형태가 있다. `lock_trading_import_upload_member`와 Go의 Validate fixture는 `auth_member_access` 한 행만 읽으며
caller 권한은 위임 발급 때(authority 조회 SQL)만 확인한다. 반면 Raw-only 후보 `lock_trading_source_artifact_delete_member`는
정책 행·`core-api`·`trading-review-api` caller 행·Member 행을 모두 공유 잠그고 caller 권한 컬럼을 함수에서 다시 평가한다.

| 선택지 | 내용 | 효과 |
|---|---|---|
| **A. Raw-only 형(권장)** | 정책 준비·`core-api` enabled/ingress·`import_validate_allowed`·`trading-review-api` enabled/authority·Member를 함께 잠그고 평가 | 위임 발급 이후 caller 권한 회수가 접수 Tx에서도 `false`가 된다. ADR-099의 "caller 권한과 scope 각각 검증"을 접수 Tx에서도 만족한다. |
| B. Upload 형 | Member 행만 잠금 | 구현은 단순하나 접수 Tx에서 caller 권한 회수를 보지 못한다. |

A를 권장한다. 이 경우 Go 저장소의 격리 fixture(Member만 읽는 `lock_trading_import_validate_member`)는 caller 거절을 검증하지 못하므로,
후속에서 Raw-only fixture와 같은 caller 행을 포함하도록 맞춰야 한다. 어느 쪽을 택해도 함수 이름·인자·반환은 같다.

## 잠금 순서

Go 저장소의 접수 설계(`docs/design/import-validate-admission.md`)는 접수 Tx를 다음 순서로 둔다. Go 문서는 근거이며 이 후보가 순서를 새로 정하지 않는다.

| 순서 | 동작 |
|---|---|
| 1 | Core 전환 gate: advisory shared lock 뒤 `trading_normalization_transition.paused` 확인. Auth 소유가 아니며 Core의 기존 운영 정지 장치(V10)다. |
| 2 | **Member 잠금 함수 호출.** 위임·authority RPC에서 받은 owner와 승인 revision을 쓴다. 본문이 아니라 권위 결정에서만 채운다. |
| 3 | owner 조건으로 Session의 Book 조회(잠금 없음, 힌트) |
| 4 | Account control → Account → Book → Session `FOR UPDATE`, tombstone·`deletion_pending`·관계 확인 |
| 5 | key claim → 기존 claim이면 replay 반환 → 상태·pin·Artifact 확인 → Run·Dispatch·Session·mapping 기록 후 commit |

대상 Session은 요청 owner 조건(3·4)으로만 Member에 결합된다. Session 자체에는 Member 행 잠금이 없으며 Member 잠금(2)은
부모·Session 행 잠금보다 앞서고 신규 접수·원 키 재호출·새 키 결속에 모두 적용한다. 차단이 먼저 commit되면 접수와 재호출 모두
`403`이고, 허용 상태라도 승인 revision이 바뀌었으면 NULL이다. Upload·Book·Account·Raw-only 삭제와 공통인 전체 SQL 잠금 순서는
ADR-099가 구현 전 기존 writer와 대조하도록 둔 항목이며 이 문서가 확정하지 않는다.
[PostgreSQL 행 잠금](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS)

## 이름 결정과 규칙 대조

Go 저장소의 격리 fixture는 이미 `lock_trading_import_validate_member(bigint, bigint) → boolean`을 후보로 쓴다. Core 쪽 caller 컬럼
이름은 없었다. 이 문서는 **함수 이름은 Go 이름을 유지**하고 **컬럼 이름 `import_validate_allowed`를 새로 제안**한다.

| operation | 함수 | caller 컬럼 | Go 배포 설정 key(`callers[]`) |
|---|---|---|---|
| Account 삭제 | `lock_trading_account_delete_member` | `account_delete_allowed` | `deleteAccountAllowed` |
| Book 삭제 | `lock_trading_book_delete_member` | `book_delete_allowed` | `deleteBookAllowed` |
| Book 생성 | `lock_trading_book_create_member` | `book_create_allowed` | `createBookAllowed` |
| Import 생성 | `lock_trading_import_create_member` | `import_create_allowed` | `createImportAllowed` |
| Import 단건/목록 | — | `import_session_get_allowed`·`import_session_list_allowed` | `getImportSessionAllowed`·`listImportSessionsAllowed` |
| Import 업로드 | `lock_trading_import_upload_member` | `import_artifact_upload_allowed` | `uploadArtifactAllowed` |
| Raw-only 삭제 | `lock_trading_source_artifact_delete_member` | `artifact_delete_allowed` | `deleteArtifactAllowed` |
| **Import 검증(후보)** | `lock_trading_import_validate_member` | `import_validate_allowed` | `validateImportAllowed` |

컬럼 이름 선택지는 다음과 같다.

| 후보 | 이유와 약점 |
|---|---|
| **`import_validate_allowed`(권장)** | 함수 `lock_trading_import_validate_member`와 같은 `import_validate`를 쓰고, Core의 `import_create_allowed`와 같은 `import_<동사>_allowed` 형태다. Go 설정 key `validateImportAllowed`는 `createImportAllowed`↔`import_create_allowed`처럼 Go 쪽 `<동사>Import`의 짝이다. 약점: 대상이 Session이지만 단건/목록 컬럼의 `import_session_` 접두와는 다르다. |
| `import_session_validate_allowed` | 단건/목록과 같은 `import_session_` 접두. 함수 이름(`import_validate`)과 어긋나고 길다. |
| `validate_import_allowed` | Go 설정 key와 같은 어순이나 Core 컬럼의 `import_` 접두 규칙(`import_create_allowed`)과 반대다. |

- 함수: Go fixture·`lock_trading_import_upload_member`·`lock_trading_import_create_member`의 `import_<동사>` 규칙과 일치한다. 삭제 함수의
  `<대상 자원>_delete` 규칙과 달리 Import 하위 작업은 `import_<동사>`를 쓴다.
- 이 대조는 이름의 가독성 판단일 뿐 계약 의미를 바꾸지 않는다. 컬럼은 Core Auth 내부 설정이며 wire·OpenAPI·scope에 노출되지 않는다.
  구현 전에 다른 이름으로 바꾸면 이 문서를 먼저 바꾸고, Go fixture(`internal/modules/tradingrecord/tests/integration/importcreate/import_validate_test.go`의
  함수 DDL)와 Go 문서의 후보 이름을 같은 변경으로 맞춘다. 이름이 어긋난 채 Go의 `SELECT`가 운영 DB에서 실패하는 것을 허용하지 않는다.
- Go와 달라지는 점은 (1) 컬럼 이름이 새로 정해진 것, (2) 함수 본문을 A 형(caller·정책 포함)으로 제안한 것 둘뿐이다. 함수 이름·인자·반환은 Go와 같다.

## RetryPolicy·전달 정책 설정 key

ADR-099는 접수 때 ADR-065의 RetryPolicy, ADR-067의 결과 전달 정책을 Run에 고정하고 "값은 Go 배포 설정이 공급하며 의미는 바꾸지 않는다"고
정한다. Go의 `importValidateSettings` key는 Go 쪽 임시 결정이며 Core 기존 설정
([ConfiguredTradingNormalizationSettings](https://github.com/refinvest-dev/core-api/blob/93a3ee7/app/src/main/kotlin/com/refinvest/core/config/TradingNormalizationConfiguration.kt))과
대조한 결과는 다음과 같다. 두 쪽 모두 배포 설정 이름이며 wire에 노출되지 않는다.

| 의미 | Core 설정(`refinvest.trading-review.normalization.*`) · 기본값 | Go `importValidateSettings` | Run 저장 field | 대응 |
|---|---|---|---|---|
| 정책 버전 | `retry.policy-version` · `TRADING_NORMALIZATION_RETRY_V1` | `retryPolicyVersion` · 기본값 없음 | `retry_policy_version`, `retry_policy_json.policyVersion` | 대응. Go는 필수 |
| 최대 시도 | `retry.max-attempts` · 5 | `maxAttempts` | `maxAttempts` | 대응 |
| 최대 경과 | `retry.max-elapsed-time` · `PT30M` | `maxElapsedSeconds`(정수 초, 1800) | `maxElapsedTime` | 표기만 다름 |
| 초기 지연 | `retry.initial-delay` · `PT2S` | `initialDelaySeconds`(2) | `initialDelay` | 표기만 다름 |
| 최대 지연 | `retry.max-delay` · `PT1M` | `maxDelaySeconds`(60) | `maxDelay` | 표기만 다름 |
| jitter | `retry.jitter` · `FULL_JITTER`(`NONE` 허용) | `jitter` | `jitter` | 대응. 허용 값 같음 |
| 결과 payload 상한 | `delivery.max-accepted-payload-bytes` · 52428800 | `maxAcceptedPayloadBytes` | `result_delivery_policy_json.maxAcceptedPayloadBytes` | 대응 |
| 전달 정책 상수 | 코드 상수 `RESULT_DELIVERY_V1`·`SINGLE_RESOURCE`·`["identity"]` | 코드 상수(설정 없음) | `result_delivery_policy_json` | 같은 상수 |
| 종목 terms | `instrument-terms-json`(접수 시점 current) | **없음** | `instrument_terms_json` | 의도된 차이. ADR-099는 Create 승인 snapshot을 전달한다 |
| build 바인딩 | **없음** | `producerArtifactSha256`·`readerArtifactSha256`·`computeArtifactSha256` | — | Go만. 승인 pin catalog 실행 가능 확인용이며 ADR-084·085의 Create 설정과 같은 세 값 |

같은 값이면 저장 JSON이 같다. Go의 whole-second 표기(`PT30M`, `PT2S`, `PT1M`, `PT1H`, `PT1M30S`)는 Java `Duration.toString()`과 같은 형태이며
Core가 접수 후 `Duration.parse`로 읽는 필드 이름(`policyVersion`, `maxAttempts`, `maxElapsedTime`, `initialDelay`, `maxDelay`, `jitter`)과도 같다.
다만 이 일치는 두 저장소 소스 읽기이며 Core의 실제 Run 복원 규칙에 Go가 저장한 row를 넣어 확인한 증거는 아니다.

### 불일치

| 항목 | Core | Go | 영향 |
|---|---|---|---|
| 시간 표기 | ISO-8601 Duration 임의 값(밀리초 등) | 정수 초만, 모든 시간이 1초 이상 | Core 기본값은 모두 Go로 표현 가능. 초 미만 값은 Go로 설정할 수 없다 |
| 상한 | 검증 없음 | `maxElapsed`·`maxDelay`는 24시간 이하 | Go만 더 엄격. Core 기본값에는 영향 없음 |
| 검증 | 버전 비어 있지 않음, `maxAttempts ≥ 1`, 모든 시간 > 0, `maxDelay ≥ initialDelay`, jitter 두 값 | 같은 검증에 더해 정수 초만 허용하고 저장 문자열이 canonical이어야 함 | 의미 같음 |
| 누락 | 기본값 있음 | 기본값 없음, 하나라도 빠지면 시작 거부 | Go가 기본값으로 정책을 조용히 채우지 않는다 |
| 설정 단위 | Spring property(개별 key) | owner runtime JSON 객체 하나 | 배포 형식 차이일 뿐 의미 변경 아님 |

### 미확정과 선택지

| 항목 | 선택지 | 비고 |
|---|---|---|
| Go key를 그대로 확정할지 | **A. Go key 유지(권장)** — 이름이 Core 의미와 1:1이고 단위만 정수 초다 / B. Core식 ISO 문자열 key로 변경 | A는 변경 비용이 없고 저장 형태가 하나로 정해진다. B는 설정 형식을 Core와 맞추나 초 미만·표기 변형을 허용해 저장 JSON이 갈릴 수 있다 |
| 두 writer의 같은 `retryPolicyVersion` | **A. 같은 버전 문자열은 같은 값 집합(권장)** — 값을 바꾸면 버전 문자열을 올린다 / B. 버전만 같고 값은 배포별 | Core Worker가 Run에 고정된 JSON을 읽으므로 실행은 안전하나, 같은 버전에 다른 값이 섞이면 운영 분석에서 정책을 식별할 수 없다. 값 일치를 문서·fixture로 점검할지는 미확정 |
| 값 자체 | 기본값 5회·`PT30M`·`PT2S`·`PT1M`·`FULL_JITTER`·52428800을 Go 운영 값으로 쓸지 | 값은 이 문서가 정하지 않는다. 운영 설정이며 Context에 승인 근거가 없다 |
| grant 갱신 기한 | **A. Core와 같이 새 column 없이 `created_at + maxElapsedTime`(Run RetryPolicy)로 Run 예산을 두고 `grantRenewalCutoffAt`은 Compute Job이 생성 때 고정(권장)** / B. Run에 별도 값 고정 | ADR-099는 "Run에 고정한다"고 쓰지만 Core schema에 column이 없고 [Persistence](../../TRADING_REVIEW_PERSISTENCE.md)는 Compute Job이 생성 시 고정한다고 적는다. 해석 확인은 ADR-099 소유자의 결정이며 이 문서는 확정하지 않는다 |

## 활성화 조건

공개·내부 OpenAPI의 Core 중계는 `x-go-proxy-enabled: false`, Go route는 `x-runtime-enabled: false`다. 다음을 모두 확인한 뒤에야 Main 연결을 검토한다.

1. Core의 `trading-review:import:validate` 위임 발급(쓰기 profile)과 Auth의 함수·`import_validate_allowed` 권한 구현. 컬럼은 기본 거부로 추가한다.
2. 검증된 오류 중계. 내부 서비스 인증·위임 실패와 `403 CALLER_NOT_ALLOWED`는 공개 `502 UPSTREAM_SERVICE_ERROR`, `403 MEMBER_ACCESS_DENIED`는 보존.
3. 위 설정 key와 값 확정, Go fixture의 caller 행 포함 여부와 grant 기한 해석 결정.
4. Normalization Worker·결과 발행·Retry·Core writer 전환. ADR-099의 전환 조건을 따른다. 접수만 켜면 Session이 `VALIDATING`에 머문다.

이 후보는 Retry, ImportSession 삭제, 다른 operation의 위임, 생성·업로드·삭제 권한의 부여나 확대, Worker·발행의 Ledger 계약을 정하지 않는다.
정적 후보 문서는 구현·실제 Core 중계·Member Tx 동시성·운영 수용의 증거가 아니다.
