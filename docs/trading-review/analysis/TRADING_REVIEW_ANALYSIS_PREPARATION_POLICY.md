# Analysis 준비 Worker의 제품·공개 계약 결정

**ADR-105(2026-12-23, C2는 같은 날 사용자가 O1을 선택).** Go의 Analysis 준비 Worker(접수한 Run에서 입력 파일을 만들어 Compute job을 제출하는 단계) 설계가
Context에 넘긴 여섯 질문(C1~C6)에 답한다. 질문은 Go의 [D8](https://github.com/refinvest-dev/trading-review-api/blob/aab961e/docs/design/analysis-worker/input-artifact-storage.md)·
[D9](https://github.com/refinvest-dev/trading-review-api/blob/aab961e/docs/design/analysis-worker/preparation-deadline-and-leases.md)
설계 문서가 남겼다. [ADR-102](TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md)의 접수·상태 계약과 [ADR-069](../compute-protocol/TRADING_ANALYTICS_JOB_PROTOCOL.md)의
Compute job 규약, 입력·결과 hash 규격은 바꾸지 않는다. ADR-103은 다른 작업(LedgerRevision 조회 정책)이 쓰고 있어 건너뛴다.

여섯 항목 모두 이 PR을 merge하면 채택된다. C2는 사용자가 권장안 O1을 선택해 채택 범위에 넣었고, Compute 구현과 실제 수용은 후속이다.
2026-12-24에 사람이 확인하는 [두 운영 처리](#사람이-확인하는-두-경우)를 보충했다.

| ID | 질문 | 결정 | 상태 |
|---|---|---|---|
| C1 | job create의 `deletionGeneration` | Run이 소유하는 실행 fence. 접수 때 `0`, 삭제로 막히면 `1`. Session·Book generation이 아니다 | 채택 |
| C2 | Analytics 실행 자원의 실제 부재·create fence | 현재 계약에 없었다. Compute에 Run ID 기반 삭제 operation(`deleteTradingAnalyticsRuntime`)을 추가한다(O1) | 채택(wire만, 구현은 후속) |
| C3 | 입력 한도 초과의 공개 실패 code | 새 code `ANALYTICS_INPUT_TOO_LARGE`, `retryable=false` | 채택(이름은 검토 요청) |
| C4 | 분석 입력 파일의 보존 등급 | `PSEUDONYMIZED_FINANCIAL`, 보관 상한은 Revision 수명 | 채택 |
| C5 | Revision hash·count 불일치의 공개 code | 새 code를 만들지 않고 `INTERNAL_ERROR`(참조 오류는 `EVIDENCE_REFERENCE_INVALID`) | 채택 |
| C6 | 기한 뒤 UNKNOWN 재전송이 성공하면 | `RUNNING`으로 진행한다. 취소하지 않는다 | 채택 |

확인한 source: context `29f222f`(`origin/main`), Go `aab961e`, Compute `676c608`. 서비스나 test를 실행하지 않고 읽었다.

## C1 — `deletionGeneration`의 뜻

### 확인한 사실

| 사실 | 출처 |
|---|---|
| Compute는 값을 create 때 job과 첫 attempt에 저장하고 create fingerprint에 넣는다. grant 갱신은 저장한 값과 정확히 같아야 하고(`STALE_GRANT_UPDATE`), claim·heartbeat·결과 발행은 저장한 값을 CAS 조건으로 쓴다 | Compute `persistence/postgres/trading_analytics_jobs.py`의 `create`·`update_grants`·`_claim_where` |
| Compute는 이 값을 어떤 "현재 값"과도 비교하지 않는다. "Compute has no live Core deletion generation lookup; Core applies current deletion and attempt checks before publication" | Compute `docs/TRADING_ANALYTICS_RUNTIME.md` |
| 낡은 결과의 판정은 Core(Go)가 한다. 완료 payload가 남아 있으면 `DISCARDED_STALE`과 `currentDeletionGeneration`(최솟값 1)을 ACK로 보낸다 | [Result Delivery](../compute-protocol/TRADING_ANALYTICS_RESULT_DELIVERY.md), `AcknowledgeTradingAnalyticsDiscardedRequest` |
| Raw-only 삭제는 Session의 `deletion_generation`을 올리지만 분석을 막지 않는다. Session 삭제는 그 Session이 기여한 Revision의 분석을, Book 삭제는 Book 전체를 막는다. Book generation은 Book 삭제에서만, Session generation은 Raw-only와 Session 삭제에서 오른다 | [ADR-098](../deletion/TRADING_REVIEW_RAW_DELETION_POLICY.md), [ADR-100](../deletion/TRADING_REVIEW_DELETE_IMPORT_SESSION_POLICY.md), Go `artifactdeletion/write.go`·`sessiondeletion/write.go`·`bookdeletion/write.go`, [Go 접수 기록](https://github.com/refinvest-dev/trading-review-api/blob/aab961e/engineering/ANALYSIS_ADMISSION_VERIFICATION.md) |
| 한 Revision은 여러 Session의 record를 포함할 수 있어, 만든 Session의 generation만으로는 "이 Revision을 막는 삭제가 있었는가"를 알 수 없다. Account 삭제는 Account의 generation을 올린다(Go `accountdeletion/write.go`). 접수 때 pin한 Session·Book 값만으로는 이를 알 수 없다 | [ADR-100 종속 범위](../deletion/TRADING_REVIEW_DELETE_IMPORT_SESSION_POLICY.md#종속-범위와-최신-포인터), [ADR-096](../deletion/TRADING_REVIEW_DELETE_ACCOUNT_POLICY.md) |
| 정규화는 `sourceDeletionGeneration`(Session)을 입력 identity로 쓴다. 정규화의 입력은 원본 파일이라 Raw-only 삭제가 그 실행을 막는 것이 맞다 | [Runtime 삭제](../compute-protocol/TRADING_RUNTIME_DELETION.md#identity-and-fencing) |

### 선택지

| 안 | 내용 | 문제 |
|---|---|---|
| A. Session generation | 접수 때 Session의 값을 pin | Raw-only 삭제도 값을 올린다. "현재 값과 다르면 중단"이 분석을 잘못 끊는다. 다른 Session이 만든 record나 Account 삭제는 이 값으로 알 수 없다 |
| B. Book generation | 접수 때 Book의 값을 pin | Raw-only는 건드리지 않지만 Session 삭제·Account 삭제로 막힌 Run을 알 수 없다 |
| **C. Run이 소유하는 실행 fence(권장)** | Run 생성 때 `0`. Run을 막는 삭제(Session·Book·Account·Member 삭제)가 그 Run을 무효화하면 `1`. Raw-only 삭제는 올리지 않는다 | Go가 "삭제가 이 Run을 막는가"를 이미 삭제 Tx에서 판정한다. 새 counter 저장은 필요 없고 Run의 차단 여부에서 파생한다 |

### 결정(채택)

- Compute로 가는 `deletionGeneration`(create, grant 갱신, 결과·ACK의 echo)은 **Analysis Run의 실행 fence**다. 접수한 Run은 `0`이다.
  Run을 막는 삭제가 접수되면 Run의 fence는 `1`이 된다. 한 Run이 거치는 값은 `0`과 `1`뿐이다.
- Session·Book·Account의 삭제 generation 숫자를 이 값에 넣거나 비교하지 않는다. 서로 다른 scope의 generation을 비교하지 않는 기존 규칙과 같다
  ([Runtime 삭제](../compute-protocol/TRADING_RUNTIME_DELETION.md#identity-and-fencing)).
- Go는 값을 Run에 접수 때 고정하고 UNKNOWN 재전송과 grant 갱신에서 같은 값을 보낸다. 중간에 Raw-only 삭제가 일어나도 create fingerprint가 바뀌지 않는다.
- 결과를 발행할 때 Go는 Run의 현재 fence가 pin과 같고 Run이 삭제로 막히지 않았는지 확인한다. 다르면 발행하지 않고
  `DISCARDED_STALE`(`staleReason=DELETED_GENERATION`, `currentDeletionGeneration=1`)을 보낸다. 이 값은 wire의 `minimum: 1`과 맞는다.
- Raw-only 삭제는 Run을 막지 않으므로 값을 바꾸지 않는다. ADR-102의 "원본 파일만 삭제·만료된 경우는 허용한다"를 그대로 지킨다.
- ADR-102가 접수 때 저장한 Session·Book generation 두 값은 이 결정에 필요하지 않다. 진단 목적의 보관 여부는 Go가 정한다.
- 이 값은 `analysisInputHash`·`analysisLogicalKey`에 들어가지 않는다(기존 규칙 유지). create fingerprint에는 들어간다.

Compute 변경은 없다. Compute는 값을 불투명한 정수로만 쓴다. Compute OpenAPI의 설명만 이 뜻으로 보충한다.

### 미결

- 이후 Run을 막는 새 종류의 삭제(예: Member 삭제가 별도 경로가 되는 경우)가 생기면 같은 방식으로 Run을 무효화해야 한다. Go의 삭제 Tx가 판정한다.

## C2 — Analytics 실행 자원의 실제 부재와 create fence

사용자가 O1을 선택했다. 이 문서와 Compute OpenAPI는 wire까지 정하고 Compute의 구현·migration·실제 수용은 후속이다. 구현 전에는 접수를 활성화하지 않는다.

### 현재 계약

| 필요한 증명 | Analytics의 현재 계약 | 근거 |
|---|---|---|
| job ID를 모르는 create 응답 유실의 처리 | 없다. 취소는 job ID로만 보낸다 | Compute `/trading-review/analytics-jobs/{jobId}/cancellation` |
| 삭제 뒤 늦게 도착하는 create가 job을 만들지 못하게 하는 fence | 없다. create는 `core_analysis_run_id`가 이미 있을 때만 충돌한다 | `create`의 `core_analysis_run_id` 검사, `migrations/0016` |
| 실행 중인 worker의 종료 확인 | 없다. 취소는 `CANCELLED`로 바꾸고 lease를 지울 뿐 worker thread의 종료를 기다리지 않는다 | `cancel`, 부모 process의 계산과 lease 갱신 thread([Compute runtime](https://github.com/refinvest-dev/compute-api/blob/676c608/docs/TRADING_ANALYTICS_RUNTIME.md)) |
| job·idempotency·grant·attempt·terminal payload·runtime 사본의 부재 | 없다. terminal+`PT24H`에 cleanup하지만 삭제 증거는 아니다 | cleanup service, [Data Lifecycle](../TRADING_DATA_LIFECYCLE.md)의 Compute Runtime 행 |

정규화에는 이 계약이 있다. `PUT /trading-review/normalization-runs/{coreNormalizationRunId}/deletion`이 tombstone을 create와 같은 Run 잠금 아래 먼저
저장하고 `PENDING`/`ABSENT`를 돌려준다. [Runtime 삭제](../compute-protocol/TRADING_RUNTIME_DELETION.md#actual-absence)는 "취소 접수·CANCELLED·lease 만료·TTL 경과·404는
이 확인을 대신하지 않는다"고 정했다. 이 문서는 정규화 전용(`Trading Normalization runtime deletion`)이므로 Analytics의 증거로 재사용하지 않는다.

### 결과

Compute로 create를 보낸 적이 있는 Run을 가진 Book·Account·Session 삭제는 완료할 수 없다.
이는 [ADR-102의 활성화 조건](TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md#계약-반영과-활성화-조건)("삭제의 분석 집계·중단·정리")을 막는다.
Go의 D9가 후보로 둔 `CREATE_HELD`(재전송 예산 소진) Run도 job이 있을 수 있어 같은 이유로 지워지지 않는다.

### 선택지

| 안 | 내용 | 평가 |
|---|---|---|
| **O1. Analytics 전용 Run 삭제 operation(선택)** | Compute에 `PUT /trading-review/analytics-runs/{coreAnalysisRunId}/deletion`을 정규화와 같은 형태로 추가 | create fence와 job ID 분실을 함께 해결한다. 정규화의 계약·test 구조를 재사용한다. Compute에 tombstone·부재 검사·worker 종료 확인 구현이 필요하다 |
| O2. 정규화 operation에 `kind`를 더해 일반화 | 한 경로가 두 종류를 받는다 | 기존 wire와 receipt를 바꾼다. 채택하지 않는다 |
| O3. 취소 후 cleanup TTL을 기다림 | job ID를 아는 Run은 취소하고 24시간 뒤 부재로 본다 | 위 인용대로 TTL은 증거가 아니며 job ID를 잃은 Run을 처리하지 못한다. 채택하지 않는다 |

### 결정(O1): operation과 증명

Compute `PUT /trading-review/analytics-runs/{coreAnalysisRunId}/deletion`(`deleteTradingAnalyticsRuntime`)을 추가한다. 정규화 operation과 같은 모양이다.
요청은 `ledgerRevisionId`, `deletionRequestId`, `deletionGeneration`(≥1)이고 응답은 요청 echo에 `coreAnalysisRunId`, `state`(`PENDING`/`ABSENT`),
`verifiedAbsentAt`, `retryAfterSeconds`를 더한다. 오류는 `400`·`401`·`409`·`422`·`503`이다([Compute OpenAPI](../../../openapi/compute-api.yaml)).
호출자는 Go이며 삭제 Worker와 [`CREATE_HELD` 운영 복구](#create_held--제출-결과를-끝내-알-수-없는-run)가 쓴다.
`ABSENT`를 확인한 뒤에만 해당 Run의 실행 증거로 쓴다. 이 operation이 만족해야 할 성질은 다음과 같다.

1. **create fence**: 응답 이후 같은 `coreAnalysisRunId`의 create·재전송(어떤 `Idempotency-Key`든)은 job·grant·attempt를 만들지 않는다. 같은 Run 잠금 아래 tombstone을 먼저 저장한다.
2. **identity**: 요청은 삭제할 Run의 불변 입력 identity(`ledgerRevisionId`)와 삭제 요청의 `deletionRequestId`·`deletionGeneration`을 담는다. C1에서 Run의 fence는 `0`이므로 입력 generation 필드는 필요 없다. 같은 Run에 다른 Revision이거나 같은 request에 다른 generation이면 `409`이고 상태를 바꾸지 않는다.
3. **`PENDING`/`ABSENT`**: `ABSENT`는 job과 idempotency record, grant·attempt, terminal payload, runtime 사본이 모두 없고 실행 중이던 worker의 종료가 확인된 경우에만 돌려준다. 단순 lease 만료로 없다고 보지 않는다. 확인할 수 없으면 `PENDING`과 재시도 간격을 돌려준다.
4. **tombstone 수명**: 완료·복구 뒤 `P180D`. 원본 payload·grant URI·거래값은 남기지 않는다.
5. **결과 발행 차단**: tombstone 이후의 claim·grant 갱신·결과 발행·ACK는 데이터를 다시 만들지 않는다.

### 보낸 적 없는 Run

Go의 D8-7은 "Compute로 create를 보낼 의도를 commit한 적 없는 Run"의 삭제를 Compute 계약 없이 끝내도록 범위를 넓힌다. 의도를 먼저 commit한 뒤에만 보낸다면
의도가 없다는 사실이 Compute에 아무것도 없다는 증명이다. 이 증명은 O1과 무관하게 인정한다.
단, 그 의도(send fence)는 첫 요청을 보내기 **전에** durable하게 기록해야 하고, 기록 없이 보낸 요청이 있으면 이 증명은 성립하지 않는다.

### 내부 오류 code

Compute의 두 409 code(`DELETION_IDENTITY_CONFLICT`, `RUN_DELETED`)의 뜻과 발생 조건은 [Runtime 삭제](../compute-protocol/TRADING_RUNTIME_DELETION.md#analytics-runtime-deletion)의 표가 정한다.
둘 다 Core↔Compute 내부 code이고 `retryable=false`이며 공개 `TradingReviewFailureCode`에 넣지 않는다. 두 code는 `ErrorResponse.code`(자유 문자열)로만 전달된다.
`TradingReviewComputeFailureCode` enum은 job의 `failure` 객체용이라 HTTP 오류 code를 넣지 않는다. 같은 관례로 `JOB_STATE_CONFLICT`·`STALE_GRANT_UPDATE` 같은 기존 409 code도 enum에 없다.
Compute 구현(compute-api#139)이 만드는 조건과 계약을 대조한 결과 `DELETION_IDENTITY_CONFLICT`와 create의 `RUN_DELETED`는 일치한다.

**구현과 계약이 어긋나는 한 곳(결정: 구현을 고친다).** compute-api#139의 grant 갱신은 job의 `cancellation_requested`가 켜져 있으면 `RUN_DELETED`를 낸다.
이 플래그는 삭제 PUT뿐 아니라 기존 취소 operation(`cancelTradingAnalyticsJob`)도 켠다. 따라서 삭제와 무관하게 취소만 된 job의 grant 갱신도 `RUN_DELETED`가 된다
(그 전에는 상태 충돌 `STALE_GRANT_UPDATE`). 사용자가 **구현을 고치는 안**을 선택했다(2026-12-23).

- 계약은 바뀌지 않는다. `RUN_DELETED`는 삭제가 접수된 Run(tombstone을 저장했거나 삭제 PUT이 취소를 요청한 job)에만 쓴다.
- Compute는 삭제 PUT이 켠 취소와 일반 취소를 구분해야 한다. 구분 수단(tombstone 조회, 삭제 전용 표식 등)은 Compute 구현이 정한다.
  일반 취소만 된 job의 grant 갱신은 이전 응답을 유지한다.
- 이 구현 수정과 test는 Compute의 후속 작업이다. 수정 전에는 Go가 `RUN_DELETED`만으로 삭제를 증명하지 않는다(증명은 삭제 PUT의 `ABSENT`다).
- 넓히는 안(`RUN_DELETED`를 "삭제 접수 또는 취소 요청"으로 정의)은 Go가 삭제와 취소를 구분할 수 없어 택하지 않았다.

### 활성화 조건과 후속

- ADR-102의 활성화 조건 중 삭제 항목에 "Compute의 Analytics Run 삭제 operation 구현과, create를 보낸 Run의 `ABSENT` 확인"을 더한다.
- Compute 구현(tombstone 저장, create와의 Run 잠금 직렬화, worker 종료 확인, 부재 검사)과 Go 삭제 Worker의 호출은 별도 저장소의 후속 작업이다.
- `CREATE_HELD` Run의 운영 복구는 [아래](#create_held--제출-결과를-끝내-알-수-없는-run)에서 정했다(2026-12-24). Compute worker 종료를 어떤 증거로
  확인할지(같은 host의 실제 process identity 등)는 구현 설계에서 정한다.

## C3 — 입력 한도 초과의 공개 실패 code

### 확인한 사실

- Go는 입력 파일을 만들 때 평문 byte가 설정한 한도를 넘는지 검사해야 한다. Compute의 한도(`REFINVEST_TRADING_ANALYTICS_MAX_INPUT_BYTES`, 기본 512 MiB)를 넘는 create는
  `503 TEMPORARY_DEPENDENCY_FAILURE`로 거절되는데(Compute `submit_analytics_job`), 이 응답은 재시도로 풀리지 않는 거절을 일시 장애와 구분하지 못한다.
  Go는 이 응답에 기대지 않고 create 전에 막는다.
- 공개 `TradingReviewFailureCode`에 입력 크기 code가 없다. Core의 미사용 분석 artifact 저장소는 `ANALYTICS_INPUT_TOO_LARGE`를 던졌으나 공개 enum에 없다(Go D8 인용).

### 기존 code 재사용 검토

| code | 뜻 | 쓰지 않는 이유 |
|---|---|---|
| `RESULT_PAYLOAD_TOO_LARGE` | 결과 직렬화가 협상한 한도 초과([Job Protocol](../compute-protocol/TRADING_ANALYTICS_JOB_PROTOCOL.md#safe-failures)) | 결과 전용이다. 입력에 쓰면 사용자와 운영이 결과 문제로 읽는다 |
| `RESULT_PAYLOAD_LIMIT_EXCEEDED` | 정규화 결과 수신 한도 | 정규화 결과 전용 |
| `INPUT_CONTENT_LENGTH_MISMATCH` | 파일 byte 수가 선언과 다름 | 크기가 한도를 넘었다는 뜻이 아니다 |
| `TEMPORARY_DEPENDENCY_FAILURE` | 일시 장애, `retryable=true` | 결정적 실패를 재시도 가능으로 알린다 |
| `INTERNAL_ERROR` | 서버 결함 | 사용자가 원인을 알 수 있는 한계 초과를 숨긴다 |

### 결정(채택)

- 새 public code `ANALYTICS_INPUT_TOO_LARGE`를 `TradingReviewFailureCode`에 추가한다. `ANALYTICS_INPUT_UNAVAILABLE`과 같은 계열이고 Go의 사전 검사가 보고하는 값이다.
  Compute는 이 code를 보지 않는다. 이름 후보는 `INPUT_PAYLOAD_TOO_LARGE`(INPUT_* 계열은 Compute가 보고한 입력 code라 구분이 흐려져 택하지 않음)도 있었다.
- 보고 방식은 Run `FAILED`의 `failure.code`, `retryable=false`다. HTTP 오류 응답이 아니므로 status는 없다. 접수는 입력 크기를 알 수 없는 시점(Revision 내용을 읽기 전)에 끝나므로 접수 거절(`422`)로 쓰지 않는다.
- 한도는 두 입력 파일 각각의 평문 byte 수다. 넘으면 잘라서 성공시키거나 한쪽만 보내지 않는다(No Silent Correction). 재시도하지 않는다.
- 한도 수치는 Go 설정이다. Context는 수치를 정하지 않고(ADR-104와 같다) Go의 값이 Compute의 한도 이하여야 한다는 제약만 둔다.
- 새 key로 다시 요청해도 같은 Revision은 같은 이유로 실패한다. ADR-102의 "고쳐지지 않은 결정적 실패는 다시 실패할 수 있다"를 그대로 적용한다.

### 미결

- code 이름. 위 이름이 부적절하면 이 PR 검토에서 바꾼다(enum 한 줄).
- 큰 Revision을 사용자가 어떻게 줄일 수 있는지(Book 분할 등)는 제품 정책으로 별도 검토한다.
- Compute가 입력 한도 초과를 일시 장애와 같은 `503`으로 응답하는 점은 Compute 쪽 후속이다. 이 문서는 바꾸지 않는다.

## C4 — 분석 입력 파일의 보존 등급

### 확인한 사실

- 두 파일의 byte는 Revision만으로 정해지고(Go F1-A07) Revision에서 다시 만들 수 있다. 내용은 Revision의 record·manifest의 사본이라 거래값을 평문으로 포함한다.
- [Data Lifecycle](../TRADING_DATA_LIFECYCLE.md)의 표에는 `LedgerRevision`·`ReconciliationManifest`(Book 또는 Revision 수명, pseudonymized)와 Compute Runtime 행이 있고 Go가 소유하는 분석 입력 파일 행이 없다.
  [Runtime 삭제](../compute-protocol/TRADING_RUNTIME_DELETION.md#core-component-execution)는 "분석 입력 파일은 opaque Session/Run/Revision identity에 귀속"한다고만 적었다.

### 선택지

| 안 | 보관 | 평가 |
|---|---|---|
| A. Revision 수명 상한 | Revision이 있는 동안 둘 수 있음. 삭제는 Revision과 함께 | 원본 Revision보다 오래 남지 않는다. 같은 Revision의 재분석(실패 뒤 새 key)이 파일을 재사용한다. 복제본이 Revision 수명 동안 남는다 |
| B. Run 종료까지만 | Run terminal 뒤 삭제 | 복제를 줄이지만 같은 Revision을 쓰는 새 Run이 파일을 채택하는 중의 경합을 따로 직렬화해야 한다 |
| C. 짧은 TTL | terminal 뒤 `PT24H` | Compute 사본과 같은 수명이나 grant 갱신·재시도가 24시간 안에 끝난다는 보장이 필요하다 |

### 결정(채택)

- 분류는 `PSEUDONYMIZED_FINANCIAL`이다(Revision의 사본이므로 같은 등급). 소유는 Go, 저장은 파일별 DEK로 암호화한다.
- **보관은 상한만 정한다.** 상한은 Revision의 수명(A)이다. Go는 더 일찍 지울 수 있다(B·C로의 후속 최적화는 Context 변경 없이 가능). 상한을 넘겨 두지 않는다.
- 삭제는 Revision·Session·Book·Account·Member 삭제의 정리와 함께 한다. Raw-only 삭제는 지우지 않는다(ADR-098).
- 만들다 만 임시 파일의 crash orphan은 Core 결과 spool의 규칙을 따라 최대 `PT24H`다.
- backup은 포함하지 않는 것을 기본으로 한다. 파일은 재생성할 수 있고 Go의 자기 치유(고정한 size·SHA와 같은 byte를 다시 만듦)가 복원 뒤 부재를 메운다.
  백업에 포함하기로 하면 `Backup Copy` 행의 분류 상속과 삭제 ledger replay가 적용된다. 자기 치유가 구현·검증되기 전에는 이 기본값을 쓰지 않는다.
- 일반 조회·AI 전달은 금지한다. Compute가 받은 사본은 기존 Compute Runtime 행(terminal 뒤 최대 `PT24H`)을 따른다.

[Data Lifecycle](../TRADING_DATA_LIFECYCLE.md)의 데이터 분류 표에 이 행을 더했다.

## C5 — Revision hash·count 불일치의 공개 code

### 확인한 사실

- Go의 입력 builder(F1)는 Revision의 저장 hash·count를 재계산해 비교한다. 어긋나면 `ErrIntegrity`다.
- ADR-102는 "입력 내용·참조가 저장된 근거와 어긋남 → 재시도 없이 `FAILED`, 해당 무결성 코드"라고만 적었다. 공개 enum에서 가장 가까운 후보는 아래와 같다.

| 후보 | 정의 | 맞는가 |
|---|---|---|
| `INPUT_CONTENT_HASH_MISMATCH`·`INPUT_CONTENT_LENGTH_MISMATCH` | Compute가 받은 **파일**의 SHA·길이가 선언과 다름 | 파일이 아니라 Revision 행의 hash·count가 틀린 경우에는 정의가 다르다 |
| `INPUT_HASH_MISMATCH` | Compute가 재계산한 semantic input hash가 다름 | Compute의 검사다 |
| `RECONCILIATION_MANIFEST_HASH_MISMATCH`·`RESULT_COUNT_MISMATCH`·`RESULT_HASH_MISMATCH` | 정규화·분석 **결과** 수신 검증 | 결과 전용 |
| `EVIDENCE_REFERENCE_INVALID` | manifest·evidence 참조가 유효하지 않음 | **참조** 오류에는 맞다 |
| `INTERNAL_ERROR` | 서버 결함, 운영 조사 | Revision 저장 자료의 손상은 사용자가 고칠 수 없는 서버 결함이다 |

### 결정(채택)

| 조건 | Run `FAILED` code | `retryable` |
|---|---|---|
| Revision의 저장 hash 또는 count가 재계산과 다름 | `INTERNAL_ERROR` | `false` |
| manifest·evidence 참조가 유효하지 않음 | `EVIDENCE_REFERENCE_INVALID` | `false` |
| 저장한 입력 **파일**이 binding의 size·SHA와 다르고 다시 만든 byte도 다름 | `INPUT_CONTENT_LENGTH_MISMATCH` 또는 `INPUT_CONTENT_HASH_MISMATCH` | `false` |
| Revision에 분석 필드가 없음(접수 뒤 저장 상태 악화) | `INPUT_SCHEMA_UNSUPPORTED` | `false` |

- 새 code를 만들지 않는다. 이 실패는 Revision 저장 자료의 무결성 결함이라 사용자 조치가 없고, 같은 설명으로 새 key의 재실행이 같은 실패를 한다.
- 운영 구분은 공개 code가 아니라 Go의 안전한 로그·metric stage 이름으로 한다(값·hash 전체를 남기지 않음).
- "`INPUT_CONTENT_*`는 파일, Revision 행의 불일치는 `INTERNAL_ERROR`"로 의미를 나눈다. Compute가 받은 파일의 불일치를 같은 code로 보고하는 Job Protocol의 표와 모순되지 않는다.

### 미결

- 대시보드에서 공개 code로 Revision 손상을 따로 세고 싶다면 `LEDGER_REVISION_INTEGRITY_FAILURE` 같은 새 code가 필요하다. 지금은 필요가 확인되지 않아 만들지 않는다.

## C6 — 기한 뒤 UNKNOWN 재전송이 성공할 때

### 확인한 사실

- ADR-102: job 생성 응답을 확인하지 못했으면 같은 key로 먼저 확인하고 "생성 여부가 확인되기 전에는 기한이 지났다는 이유만으로 `FAILED`로 바꾸지 않는다". 기한은 새 작업을 시작할 수 있는 마지막 시각이다.
- Compute create는 새 job에 `202`, 같은 key·fingerprint의 재전송에는 기존 job의 현재 상태와 함께 `200`을 돌려준다. 둘 다 job이 있다는 확인이다.
- 공개 Run은 기한을 노출하지 않는다([Run schema](../../../openapi/core-api.yaml) `TradingAnalysisRun`). 사용자가 보는 것은 `PENDING`에서 `RUNNING`으로의 전이뿐이다.

### 선택지

| 안 | 내용 | 평가 |
|---|---|---|
| **A. `RUNNING`으로 진행(권장)** | 늦은 `202`·`200`을 job 생성의 확인으로 받는다 | ADR-102 문장의 직접 결과다. 이미 있는 job을 쓰고 새 job을 만들지 않는다. 같은 논리 실행의 새 key 요청은 진행 중인 Run에 결속하므로 중복이 없다 |
| B. job을 취소하고 `FAILED` | 늦게 확인된 job을 즉시 취소 | 취소는 best-effort라 worker가 계속 실행할 수 있고 실제 부재를 증명할 수 없다(C2). 계산 비용을 버린다. ADR-102의 문장과 어긋난다 |

### 결정(채택)

- Compute가 job 생성을 확인한 순간(`202` 또는 `200`)부터 준비 기한은 더 쓰지 않는다. 기한이 지났어도 Run은 `RUNNING`으로 진행하고 job을 취소하지 않는다.
  24시간·최대 3회 규칙은 Compute가 돌려준 `retryCutoffAt`(job 생성+`PT24H`)을 따른다. 접수 시각에서 다시 세지 않는다.
- `200`이 이미 terminal(`COMPLETED`·`FAILED`·`CANCELLED`)을 알려 주면 그 상태를 ADR-102 표대로 반영한다(삭제와 무관한 `CANCELLED`는 `FAILED`·`INTERNAL_ERROR`).
- 기한으로 `FAILED`(`TEMPORARY_DEPENDENCY_FAILURE`)를 쓰는 경우는 보낸 적이 없거나 확실한 no-job 응답(capacity 거절, 계약 `422` 등)을 받은 Run뿐이다.
- 사용자가 `PENDING`으로 보는 시간은 기한을 넘을 수 있으나 UNKNOWN 재전송 예산 안으로 제한된다. 예산이 소진돼도 ADR-102는 생성 확인 전에 `FAILED`로 바꾸지 않는다고 정했으므로 Run은 `PENDING`으로 남고 [운영이 해소한다](#create_held--제출-결과를-끝내-알-수-없는-run).

### 미결

- 예산 소진 뒤 사람이 확인하기까지의 시간 목표와 경보 방식은 Go의 운영 결정이다. 이 Run의 삭제는 C2에 걸린다.

## 사람이 확인하는 두 경우

2026-12-24에 정했다. 두 경우 모두 자동으로 상태를 바꾸지 않는다. 새 공개 code, wire, operation은 없다.

### `CREATE_HELD` — 제출 결과를 끝내 알 수 없는 Run

재전송 예산을 다 써서 job이 만들어졌는지 확인하지 못한 Run(Go의 `CREATE_HELD`)이다. job이 있을 수 있으므로 기한이나 시간 경과만으로
`FAILED`로 바꾸지 않고 사람이 확인한다.

1. create를 더 보내지 않는 상태에서 [C2의 Run 삭제 operation](#c2--analytics-실행-자원의-실제-부재와-create-fence)을 호출한다. 이 복구에 고유한
   `deletionRequestId`와 `deletionGeneration=1`을 쓰고, `PENDING`이면 같은 요청을 다시 보낸다.
2. `ABSENT`를 확인한 뒤에만 Run을 `FAILED`, `TEMPORARY_DEPENDENCY_FAILURE`, `retryable: true`로 바꾼다. 확인하지 못하면 바꾸지 않는다.
   이 code는 입력 준비가 일시 장애로 끝난 Run에 이미 쓰는 값이며 사용자는 새 key로 다시 요청할 수 있다.
3. 이 삭제는 사용자의 삭제가 아니다. Run은 `404`·`410`이 아니라 `FAILED`로 보인다. 늦게 도착한 create가 받는 `409 RUN_DELETED`를 이 Run의
   사용자 삭제로 읽지 않는다. Compute에서 이미 끝난 결과가 있었더라도 발행하지 않는다.
4. 사용자가 나중에 상위 대상을 삭제하면 기존 삭제 절차가 자기 `deletionRequestId`로 다시 호출한다.

절차를 실행하는 도구와 권한은 Go 구현이 정한다.

### 삭제 중 `409 DELETION_IDENTITY_CONFLICT`

Go와 Compute가 같은 Run에 다른 identity를 가졌다는 신호라 재전송으로 풀리지 않는다. Go는 그 Run의 삭제를 **완료로 처리하지 않고 보류**하며
운영 경보를 내고 사람이 원인을 확인한다. `ABSENT`를 받지 않은 채 완료로 판정하지 않는다. 그 Run을 포함한 삭제 요청의 기한과 `FAILED`
규칙은 바뀌지 않는다(`FAILED`는 완료가 아니다).

## 계약 반영

| 대상 | 반영 |
|---|---|
| [공개 OpenAPI](../../../openapi/core-api.yaml) | `TradingReviewFailureCode`에 `ANALYTICS_INPUT_TOO_LARGE` 추가(C3) |
| [Compute OpenAPI](../../../openapi/compute-api.yaml) | `CreateTradingAnalyticsJobRequest.deletionGeneration` 설명 보충(C1). `PUT /trading-review/analytics-runs/{coreAnalysisRunId}/deletion`과 두 schema 추가(C2) |
| [ADR-102 정책](TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md) | 실패 mapping(C5)·실패 code(C3)·`deletionGeneration`(C1)·기한 뒤 확인(C6)을 이 문서에 연결 |
| [Data Lifecycle](../TRADING_DATA_LIFECYCLE.md) | 분석 입력 파일 행(C4), 삭제 generation 설명(C1) |
| [Job Protocol](../compute-protocol/TRADING_ANALYTICS_JOB_PROTOCOL.md) | Analytics의 `deletionGeneration`이 Run fence라는 한 문장(C1) |

[Runtime 삭제](../compute-protocol/TRADING_RUNTIME_DELETION.md#analytics-runtime-deletion)에 Analytics 절을 더했다. Go·Compute 구현은 이 PR 범위 밖이며 후속이다. 위 변경은 정적으로 검사했을 뿐 runtime 수용이 아니다.
