# Trading Normalization runtime deletion

> **서비스 역할 적용 (ADR-072)**: Trading Review 업무 소유자로 쓰인 `Core`는 목표 설계에서
> Go를 뜻한다. 브라우저 인증/CSRF·중계와 Member/Backtest의 Core, 기존 wire 필드·hash 입력·
> enum·vector는 이 대응 대상이 아니다. 상세 우선순위와 이관 gate는
> [서비스 경계](../TRADING_REVIEW_SERVICE_BOUNDARY.md)를 따른다. 기존 증적을 Go 검증 완료로 해석하지 않는다.

ADR-061/063의 실제 삭제 완료를 위한 내부 실행 계약이다. 계산 입력·hash·result version은 변경하지 않는다.

## Identity and fencing

- Core는 `PUT /trading-review/normalization-runs/{coreNormalizationRunId}/deletion`을 호출한다.
  job ID를 모르는 생성 응답 유실도 같은 Core Run ID로 처리한다.
- `coreImportSessionId`와 `sourceDeletionGeneration`은 삭제할 Run의 불변 입력 identity다.
  `deletionRequestId`와 `deletionGeneration`은 Core 삭제 요청의 identity다. 서로 다른 scope의
  generation counter를 비교하거나 원래 입력 generation을 바꿔 쓰지 않는다.
- Compute는 create와 같은 Run 잠금 아래 tombstone을 먼저 저장한다. 이후 해당 Run의 create/replay,
  재시도·claim·grant 변경·publication은 데이터를 재생성하지 않는다. 이미 생성된 다른 Run이나
  다른 Session은 변경하지 않는다. 같은 Run의 다른 source identity 또는 같은 request의 다른
  generation은 409이며 상태와 capacity를 변경하지 않는다.
- Run tombstone과 삭제 receipt에는 opaque identity·시각·상태만 남긴다. 원본 payload, grant URI,
  거래값과 암호화 키는 남기지 않는다. 완료/복구 후 P180D 보관하고 backup restore 전에 replay한다.
  확인되지 않은 실행 자원이 남은 요청은 복구 전 만료하지 않는다.

## Actual absence

- `PENDING`은 정상적인 비동기 처리 대기다. Core는 지정된 간격 뒤 같은 요청을 다시 보내며 이 결과만으로
  오류 횟수를 증가시키지 않는다. 실제 dependency 오류에는 versioned bounded backoff와 기존 live purge
  24시간 SLA를 적용한다. terminal 실패는 원 요청을 되돌리지 않고 새 remediation 요청으로 복구한다.
- `ABSENT`는 해당 Run의 모든 실행 자원이 종료되고 job/request, grant/attempt, terminal payload와
  runtime 사본의 부재를 확인한 경우에만 반환한다. 취소 접수·CANCELLED·lease 만료·TTL 경과·404는
  이 확인을 대신하지 않는다. 실행 중인 소유자의 자원 종료 또는 같은 host의 실제 process identity
  부재를 확인한다. 원격 host 또는 legacy 자원의 부재를 확인할 수 없으면 PENDING을 유지한다.
- Compute Normalization은 원본을 child process 메모리에서만 처리한다. child가 원본을 읽기 전에
  실행 자원을 등록한다. child 종료·join과 부모가 전달받은 결과 payload 해제를 모두 확인한 뒤
  자원을 해제한다. 살아 있는 부모가 아직 자원을 해제하지 않았다면 child 종료만으로 부재를
  확정하지 않는다. 예외 경로도 child를 종료한다.
  단순 DB lease 만료로 살아 있는 child를 없다고 판단하지 않는다.
- Core는 response의 Run/Session/source generation/request ID/scope generation을 모두 검증한 뒤,
  현재 lease·version과 같은 삭제 generation일 때만 component 체크포인트를 저장한다.
  stale 응답은 요청·체크포인트·capacity·latest pointer를 변경하지 않는다.

## Analytics runtime deletion

ADR-105가 정규화와 같은 형태의 Analytics 전용 operation을 정한다. 정규화 절의 규칙은 바뀌지 않으며 아래만 다르다.

- Core(Go)는 `PUT /trading-review/analytics-runs/{coreAnalysisRunId}/deletion`을 호출한다. job ID를 모르는 create 응답 유실도 같은 Run ID로 처리한다.
  사용자 삭제 밖에서는 제출 결과를 알 수 없는 Run의 [운영 복구](../analysis/TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md#create_held--제출-결과를-끝내-알-수-없는-run)만 이 operation을 쓴다.
- 불변 입력 identity는 `ledgerRevisionId`이고 삭제 요청의 identity는 `deletionRequestId`·`deletionGeneration`이다.
  Analytics job의 `deletionGeneration`은 Run 실행 fence라 요청에 입력 generation이 없다. 다른 Revision이거나 같은 요청의 다른 generation은 409이며 변경하지 않는다.
- create fence, `PENDING`/`ABSENT`의 의미, tombstone `P180D` 보관은 정규화와 같다. `ABSENT`는 job·idempotency record·grant·attempt·terminal payload·runtime 사본의
  제거와 실행 중이던 worker의 종료가 확인된 경우에만 돌려주며 취소·`CANCELLED`·lease 만료·TTL·404는 대신하지 않는다.
- 오류 code는 Core↔Compute 내부 code이며 공개 `TradingReviewFailureCode`가 아니다. Go는 이 code를 공개 응답으로 중계하지 않는다.

  | HTTP·code | 뜻과 발생 조건 | `retryable` | 쓰는 것 |
  |---|---|---|---|
  | `409 DELETION_IDENTITY_CONFLICT` | 같은 Run의 저장된 tombstone 또는 job의 `ledgerRevisionId`가 요청과 다르다. 이미 저장한 `deletionRequestId`의 `deletionGeneration`이 요청과 다르다. 아무것도 쓰지 않는다 | `false` | 삭제 PUT |
  | `409 RUN_DELETED` | 삭제 PUT으로 tombstone을 저장한 Run의 create·replay(어떤 `Idempotency-Key`든, idempotency 조회보다 먼저)와, 삭제가 접수된 Run의 job에 대한 grant 갱신. job·grant·attempt를 만들지 않는다 | `false` | create, grant 갱신 |
  | `503 TEMPORARY_DEPENDENCY_FAILURE` | 위 두 경우가 아닌 삭제 PUT의 실패. 내부 상세를 담지 않는다 | `true` | 삭제 PUT |

  `RUN_DELETED`를 받은 Go는 삭제로 중단한 Run으로 읽고 공개 상태로 표현하지 않는다([ADR-102](../analysis/TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md#실행-상태와-실패)의 `410`).
  `DELETION_IDENTITY_CONFLICT`는 Go가 같은 Run에 다른 identity를 보냈다는 신호이며 재시도로 풀리지 않는다. 정규화 operation도 같은 두 문자열을 쓴다(Compute 구현 확인, 이 문서의 정규화 절은 바꾸지 않았다).
  Analytics 삭제에서 이 code를 받으면 완료로 처리하지 않고 [보류하고 경보를 내 사람이 확인한다](../analysis/TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md#삭제-중-409-deletion_identity_conflict).
- Compute로 create를 보낼 의도를 durable하게 기록하지 않은 Run은 보낸 적이 없다는 Go의 기록이 부재 증거다. 의도는 첫 요청 전에 commit해야 한다.

[ADR-105](../analysis/TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md#c2--analytics-실행-자원의-실제-부재와-create-fence)가 근거이며 Compute 구현과 실제 수용은 후속이다.

## Core component execution

- 원본 staging·수신 spool·분석 입력 파일은 opaque Session/Run/Revision identity에 귀속시킨다.
  scope 삭제는 진행 중인 쓰기를 차단하고 사본을 정리한 뒤 실제 부재를 확인한다. 삭제 표식 이후의
  늦은 쓰기·publication은 실패하고 자신이 만든 사본을 제거한다. 재시작 뒤 orphan도 식별할 수 있어야 한다.
- DB transaction에서 실행 작업을 확보하고, 외부 HTTP/object/filesystem I/O는 transaction 밖에서
  수행한 뒤 짧은 CAS transaction으로 결과를 반영한다. primary row 삭제 전 opaque locator와 관계를
  보존하며 완료한 item은 다시 만들지 않는다. raw-only는 ledger·evidence·분석 입력을 지우지 않는다.
- 완료 판정은 고정된 필수 component 체크포인트의 집합으로 한다. 상위 요청은 원래 FAILED인 하위
  요청의 remediation 완료 증거도 같은 scope/generation에서 해석한다. 과거 전체 상태나 row 개수만으로
  부재를 추정하지 않는다.

## Rollout and acceptance

- 새 계약은 additive다. context → Compute migration/구현 → Core 소비 순서로 배포한다.
  구 worker의 실행 자원을 drain하고 transaction·child 종료를 확인한 뒤 새 자원 추적을 활성화한다.
  혼합 writer는 보장 범위에 포함하지 않는다. 확인할 수 없는 legacy 실행을 완료로 backfill하지 않는다.
- `TR-ACC-DELETE-003/006/007/009/011/012/013`에 대해 정상 완료, 활성 작업 취소, 생성 응답 유실,
  늦은 create·결과·파일 쓰기, 부분 실패·재시작·remediation, owner/scope 격리를 검증한다.
