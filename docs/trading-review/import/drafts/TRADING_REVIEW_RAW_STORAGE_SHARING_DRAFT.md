# Go 업로드 저장소와 Core Normalization Worker의 Raw 저장소·키 관계 (DRAFT)

**상태: 일부 결정(2026-12-18), 나머지는 초안. ADR로는 미채택이다.** 사용자가 정한 것은 아래 "결정"뿐이다. 그 밖의 권장·제안·
활성화 조건은 검토 대상이다. ADR 번호 부여·채택과 다른 정본 반영은 남아 있으며 이 문서는 공개·내부 계약을 바꾸지 않는다.
적용 중인 정본은 [ADR-072](../../../DECISIONS.md#adr-072--trading-review-go-service-separation)·
[서비스 경계](../../TRADING_REVIEW_SERVICE_BOUNDARY.md), [ADR-095 업로드](../TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md),
[ADR-097 삭제 인계](../../deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md), [ADR-098 Raw-only 삭제](../../deletion/TRADING_REVIEW_RAW_DELETION_POLICY.md),
[ADR-099 검증 접수](../TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md), [데이터 수명주기](../../TRADING_DATA_LIFECYCLE.md#4-raw-artifact-정책)다.

## 결정(2026-12-18)

"Go Worker가 준비되기 전에 Go 업로드·검증을 켜야 하는가?"에 대한 사용자 답은 **"아니, Go Worker 뒤에 켜자"**다.

- C안(Go Worker가 Go 접수 Run을 처리)을 선택한다.
- A안(root·키 공유)은 채택하지 않는다.
- Go Normalization Worker가 준비되기 전에는 실제 데이터가 있는 환경에서 Go 업로드·validate 중계를 켜지 않는다.

root·키 인계 방식, Go 만료 정리의 필수 여부, Core 오류 분류 수정 순서, 운영 키 보관·교체는 이 답으로 정하지 않았다([7절](#7-남은-질문)).

## 1. 문제

Go API가 원본 artifact 업로드와 검증 접수를 맡고 Core Kotlin의 Normalization Worker가 그대로 남는 구성에서는, 두 서비스가
같은 DB 행을 보면서 원본 파일은 각자의 저장소 설정으로 찾는다. 저장소 관계를 정한 정본은 없다.

[서비스 E2E](https://github.com/refinvest-dev/integration/blob/6178ca3/docs/import-validate-main-e2e.md)
([PR 92](https://github.com/refinvest-dev/integration/pull/92), 로컬 Windows·임시 schema)는 Core의 Raw root·키가 Go 업로드와
같으면 Go가 접수한 Run이 `ACCEPTED`까지 가고, 따로면 Compute 제출 전에 `PROCESSING_FAILED / SOURCE_ARTIFACT_EXPIRED`로
끝나는 것을 관찰했다.

### 1.1 이미 채택된 경계

- ADR-072 7항은 기존 Core와 Go의 Trading Review 동시 쓰기 운영을 요구하지 않으며, 초기 Core 경유를 활성화할 때 기존
  Trading Review 업무·Worker를 비활성화한다고 정한다. Core Worker가 Go 접수 Run을 처리하는 운영 구성은 이 조항의 예외가 된다.
- ADR-097은 공유 Core 삭제 Worker를 종료한 뒤 단일 Trading Review Writer를 Go로 전환한다.
- ADR-099는 Normalization Worker와 결과 발행이 준비되기 전에는 검증 접수 route를 활성화하지 않는다. Go Worker로
  한정한다는 문구는 없다.
- [ARCHITECTURE](../../../ARCHITECTURE.md)와 [저장 소유 표](../../TRADING_REVIEW_PERSISTENCE.md#4-persistence-ownership-matrix)는 raw
  artifact의 namespace·권한·key·lifecycle 소유자를 Go로 둔다. ADR-072 2항은 Artifact와 key/grant를 Go로 인계한다고 정한다.

## 2. 코드로 확인한 사실

기준 commit은 Core `a07742a`, Go `9f64087`, integration `6178ca3`이다. 정적으로 읽었으며 따로 표시하지 않은 항목은
실행하지 않았다.

### 2.1 저장 형식은 호환된다

| 항목 | 확인 |
|---|---|
| Object 경로 | 둘 다 `objects/<SHA-256("RAW:<sessionId>:<role>")>/<UUID>`다. [Go](https://github.com/refinvest-dev/trading-review-api/blob/9f64087/internal/modules/tradingrecord/internal/adapter/outbound/storage/rawlocal/storage.go#L297-L300) · [Core](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/adapter/storage/src/main/kotlin/com/refinvest/core/tradingreview/adapter/storage/LocalEncryptedRawArtifactStorage.kt#L108-L124) |
| 암호 envelope | `RIA1` + nonce + AES-GCM, DEK wrap도 AES-GCM이며 AAD는 artifact ID 십진 문자열이다. [Go](https://github.com/refinvest-dev/trading-review-api/blob/9f64087/internal/bootstrap/import_upload_key.go#L69-L93) · [Core](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/adapter/storage/src/main/kotlin/com/refinvest/core/tradingreview/adapter/storage/LocalEncryptedRawArtifactStorage.kt#L254-L286) |
| 키 공급 | Go는 [32바이트 파일 하나와 `keyVersion` 하나](https://github.com/refinvest-dev/trading-review-api/blob/9f64087/internal/bootstrap/import_upload_key.go#L24-L62)이고 다른 version은 [거절한다](https://github.com/refinvest-dev/trading-review-api/blob/9f64087/internal/bootstrap/import_upload_key.go#L81-L87). Core는 [PKCS12 keystore의 여러 alias](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/adapter/storage/src/main/kotlin/com/refinvest/core/tradingreview/adapter/storage/LocalEncryptedRawArtifactStorage.kt#L316-L326)를 읽고 `key-alias`로 새 파일을 쓴다. |
| E2E가 맞춘 방법 | Core `raw.root`=Go root, Core `raw.key-alias`=Go `keyVersion`, Go 키 파일을 [PKCS12 항목으로 옮김](https://github.com/refinvest-dev/integration/blob/6178ca3/scripts/fixtures/RawFixtureKeystore.java). 합성 키만 썼다. |
| 공유 root 대비 | Go 삭제 실행은 Core root와 Go root를 함께 받고 [같은 디렉터리인 경우를 구분한다](https://github.com/refinvest-dev/trading-review-api/blob/9f64087/internal/modules/tradingrecord/internal/composition/book_raw_objects.go#L26-L81). |

### 2.2 분리 구성이 만료로 끝나는 이유

#92의 원인 설명은 코드와 일치한다.

1. [Grant 발급](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/adapter/security/src/main/kotlin/com/refinvest/core/tradingreview/adapter/security/SignedArtifactAccessGrantIssuer.kt#L34-L50)은
   DB에서는 `ACTIVE`·미만료로 확인한 artifact의 파일이 자기 root에 없으면 `SOURCE_ARTIFACT_EXPIRED`를 던진다. 적격 행 없음,
   locator 없음, grant 기록 실패도 같은 코드다. 존재 검사는 `Files.isRegularFile`이므로 권한·mount 문제로 판별하지 못한
   경우도 "없음"이 된다.
2. [Dispatch](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/normalization/dispatch/DispatchTradingNormalizationService.kt#L67-L74)는
   이 코드를 재시도 없는 거절로 확정하고, [실패 처리](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/normalization/NormalizationWorkerLifecycle.kt#L25-L47)는
   `retryable=false`·`REUPLOAD_REQUIRED`를 남긴다. Grant 갱신 경로의
   [poll](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/normalization/poll/PollTradingNormalizationService.kt#L178-L188)도 같다.

원본이 만료된 것이 아닌데 사용자에게 재업로드를 요구한다. ADR-065와 [API](../../TRADING_REVIEW_API.md)는 storage 운영 실패를
자동 재시도 중 `VALIDATING`, 소진 시 `PROCESSING_FAILED`로 정하므로 현재 분류는 이 계약과 맞지 않는다.

### 2.3 분리 구성에서는 Core의 다른 Worker도 Go 객체를 잘못 처리한다(코드 경로상)

검증 접수를 켜지 않고 업로드 중계만 켜도 해당한다.

- Core 보존 Worker는 [기본으로 켜지며](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/adapter/persistence/src/main/kotlin/com/refinvest/core/tradingreview/adapter/persistence/TradingRawRetentionWorker.kt#L13)
  writer 구분 없이 만료 행과 [모든 `DELETION_PENDING` 행](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/adapter/persistence/src/main/kotlin/com/refinvest/core/tradingreview/adapter/persistence/JdbcTradingArtifactRetentionAdapter.kt#L48-L62)을 선점한다.
- 자기 root에 파일이 없으면 [삭제 뒤 부재로 판정](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/TradingRawRetentionService.kt#L27-L41)하고
  `DELETED`로 바꾸며 [locator와 wrapped DEK를 지운다](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/adapter/persistence/src/main/kotlin/com/refinvest/core/tradingreview/adapter/persistence/JdbcTradingArtifactRetentionAdapter.kt#L19-L45).
  Go 저장소의 ciphertext는 남고 locator를 잃는다. `DELETED`는 객체 부재를 확인한 경우에만 쓴다는 수명주기 규칙에 어긋난다.
- Go Raw-only 삭제도 행을 [`DELETION_PENDING`](https://github.com/refinvest-dev/trading-review-api/blob/9f64087/internal/modules/tradingrecord/internal/adapter/outbound/postgres/artifactdeletion/write.go#L69-L71)으로
  바꾸므로 같은 선점 대상이다. 공유 Core 삭제 Worker의 writer 무구분 선점은 [ADR-097 정책](../../deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)에 이미 기록돼 있다.
- Go에는 `rawExpiresAt` 만료를 정리하는 Worker를 찾지 못했다. 전환 중 Go 업로드 원본의 TTL 삭제를 실행하는 주체는 Core
  Worker뿐이며, Core를 종료하면 주체가 없다.

### 2.4 공유 구성에서 달라지는 것

- Core 보존·삭제 Worker가 Go가 쓴 객체를 실제로 지운다. TTL 집행은 되지만 Go 소유 객체를 Core가 삭제한다.
- Core [orphan 청소](https://github.com/refinvest-dev/core-api/blob/a07742a/tradingreview/adapter/storage/src/main/kotlin/com/refinvest/core/tradingreview/adapter/storage/LocalEncryptedRawArtifactStorage.kt#L210-L243)는
  `objects/` 아래에서 1시간(기본) 넘게 DB 참조가 없는 파일을 지운다. 채택되지 않았거나 commit 결과가 미확정인 Go 후보도
  대상이며 Core는 Go의 publication 잠금을 잡지 않는다. Go의 staging·discard·lock 디렉터리는 건드리지 않는다.
- Core와 Go의 root를 새로 정해 옮기면, 옮기기 전에 저장한 미만료 원본에는 2.2·2.3이 그대로 일어난다.

### 2.5 확인하지 못한 것

- 분리 구성에서 Core 보존 Worker가 Go 행을 `DELETED`로 바꾸는 실행, 그 뒤 Go 삭제 Worker의 결과
- 공유 root에 Core·Go 객체가 섞인 상태의 삭제·보존·orphan 청소([E2E의 미검증 목록](https://github.com/refinvest-dev/integration/blob/6178ca3/docs/import-validate-main-e2e.md#확인하지-않은-범위))
- root는 같고 키 bytes나 alias가 다른 경우의 최종 상태. Grant는 발급되고 Compute의 원본 읽기에서 복호화가 실패할 것으로 보인다.
- 키 교체. 두 저장소의 운영 코드에서 보관 중 DEK를 re-wrap하는 경로를 찾지 못했다.
- 컨테이너·네트워크 volume에서의 파일 잠금, Linux 동작, 운영 환경의 설정·데이터·기존 원본 유무

## 3. 선택지

| 기준 | A. root·키 공유 | B. 저장소 분리, Core가 Go에서 원본 접근 | C. Go Worker가 Go 접수 Run 처리 |
|---|---|---|---|
| 구성 | 같은 물리 root와 같은 KEK·alias를 Core·Go에 설정 | 새 내부 계약으로 Core가 Go의 grant 또는 bytes를 받아 Compute에 전달 | Core Trading Review 업무·Worker를 끄고 Go가 접수부터 발행까지 실행 |
| 원본 소유 | 두 서비스가 읽고 지움. ARCHITECTURE의 소유 분리에 예외 필요 | 저장·키는 Go. 상태 처리와 발행은 Core | 저장·키·실행 모두 Go. 채택 경계와 일치 |
| 키 관리·교체 | KEK가 두 프로세스·두 형식에 존재. Go가 단일 version이라 전환 기간 교체 불가 | Go만 보유. 교체는 Go의 다중 version·re-wrap에 달림 | B와 같음. 인계 때 Core의 남은 alias를 Go가 읽어야 함 |
| 삭제·보존 | Core Worker가 Go 객체도 삭제. TTL 집행 가능, 증거 주체가 섞임. orphan 청소 위험 | Core 보존·삭제 Worker가 Go 행을 제외해야 함. writer 구분 값이 현재 없어 schema·조건 변경 필요 | Go가 Raw-only·상위 삭제와 TTL을 담당. TTL·session 만료 Worker를 새로 만들어야 함 |
| 단일 writer(ADR-097) | Core Worker와 Go 접수가 동시에 씀. ADR-072 7항 예외 필요 | A와 같음 | 충족 |
| 되돌리기 | Core 설정 복귀 시 다른 root의 미만료 원본을 못 읽음. 원본 TTL(최대 7일)까지 root 유지 | 내부 계약·schema 변경을 함께 되돌려야 함 | ADR-097의 복구 절차. 진행 중 Run·lease 인수 검증 필요 |
| 작업 규모 | 작음: 설정·키 변환·검증. 코드 변경 없이 정상 경로는 E2E 관찰 | 큼: Go grant·내부 API·OpenAPI, Core 저장 routing·Worker 제외 조건. 전환 뒤 버림 | 가장 큼: Go Worker·grant·발행, TTL·만료, Retry. 전환에 어차피 필요 |

A는 전환 기간 한정이든 영구 공유든 채택하지 않는다(2026-12-18 결정). 표의 A·B 열은 비교 기록으로 남긴다.

그 밖의 대안:

- **Go 중계를 켜지 않고 유지한 뒤 한 번에 전환.** 저장소를 공유하지 않으며 C의 적용 순서가 된다.
- **Core와 Go Worker가 writer별로 Run을 나눠 처리.** 구분 값과 schema 변경이 필요하고 동시 writer가 남아 권장하지 않는다.
- **외부 Object Storage·KMS에서 서비스별 namespace·키 정책.** 현재 두 adapter는 로컬 파일 전용이라 이 결정의 범위보다 크다.
  운영 키 관리 요구([수명주기 §4.2](../../TRADING_DATA_LIFECYCLE.md#42-암호화와-접근))는 별도 확인이 필요하다.

## 4. 저장소 구성 오류의 처리(제안, 미결정)

선택지와 무관하게 "DB에서는 `ACTIVE`·미만료인데 객체를 찾거나 열 수 없음"을 만료로 확정하지 않는 안이다. C에서도 Core 자신의
저장소 구성이 잘못되면 같은 분류가 일어난다.

| 항목 | 제안 | 계약 영향 |
|---|---|---|
| 실행 중 | 운영 실패로 분류한다. 제출 전이 확실한 재시도로 pin된 RetryPolicy 안에서 `VALIDATING`을 유지하고, 소진하면 `PROCESSING_FAILED / TEMPORARY_DEPENDENCY_FAILURE / RETRY`. 최초 제출과 grant 갱신 경로에 같이 적용 | 없음. 기존 공개 code·상태·ADR-065 분류 사용 |
| 만료 판정 | `rawExpiresAt` 경과 또는 retention 상태로만 `SOURCE_ARTIFACT_EXPIRED` | 없음 |
| 보존 Worker | 저장소 identity를 확인하지 못하면 `DELETED`를 기록하지 않고 locator를 보존 | 없음. Core 내부 규칙 |
| 기동 검사 | 비운영 검증처럼 root를 공유하는 Core 구성에서는 기대 storage ID와 root의 Go 식별 파일, 사용할 alias를 확인하고 다르면 기동 거절 | 없음. 설정 추가 |

한계: 실제로 파일이 유실된 경우에도 TTL까지는 `RETRY`로 보인다. 같은 alias에 다른 키를 넣은 오류는 alias 확인으로
잡히지 않아 배포 검증에서 기존 DEK를 풀어 봐야 한다. 새 공개 오류 code를 만드는 안은 OpenAPI와 소비자 변경이 필요해
권장하지 않는다.

## 5. 선택: C

- Core Worker가 Go 접수 Run을 처리하는 운영 구성을 만들지 않는다.
- Go Normalization Worker가 준비되기 전에는 실제 데이터가 있는 환경에서 Go 업로드·validate 중계를 켜지 않는다.

근거는 위 사용자 결정이다. 초안의 검토 의견도 같았다. A·B는 ADR-072·097의 단일 writer에 예외를 두어야 하고, B의 내부 계약은
전환 뒤 쓰이지 않으며, C의 구현은 Writer 전환에 어차피 필요하다. 대가는 Go Worker가 준비될 때까지 Go 업로드·검증 경로를
실제 데이터 환경에서 쓸 수 없다는 점이다.

**권장(미결정, 질문 2):** 전환 때 Core의 기존 root와 키를 Go가 인계해 이후 Go 업로드에도 사용한다. 새 root로 시작하면 남은
Core 원본을 읽고 지울 경로가 따로 필요하다. 인계는 소유자 교체이며 두 서비스의 동시 사용이 아니다.

합성 데이터와 임시 schema를 쓰는 integration 검증에서 저장소를 공유해 관찰하는 것은 지금처럼 가능하며 운영 승인이 아니다.

## 6. 활성화 조건

**결정(2026-12-18):** Go Normalization Worker가 준비되기 전에는 실제 데이터가 있는 환경에서 Go 업로드·validate 중계를 켜지
않는다. 업로드 중계만 켜는 경우도 포함한다(2.3).

**이미 채택된 조건:** ADR-097·[서비스 경계 gate](../../TRADING_REVIEW_SERVICE_BOUNDARY.md#이관과-완료-gate)를 따른다.
[ADR-099 전환 조건](../TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md#계약-반영과-전환-조건)은 결과 발행 준비와 Writer 전환 전 Retry
채택·구현도 요구한다. 위 결정은 이 조건들을 대신하지 않는다.

**제안(미결정):**

1. `rawExpiresAt`·Session 만료 처리를 Writer 전환 gate에 넣는다(질문 3).
2. 인계 검증: Core 프로세스 종료와, root·키를 인계하는 경우 storage ID, 남은 모든 `keyVersion`의 복호화, 남은 원본의
   조회·삭제·TTL 정리(질문 2).

## 7. 남은 질문

질문 1("Go Worker 전에 Go 업로드·검증을 켜야 하는가?")은 **결정됨**: 켜지 않는다(2026-12-18, [결정](#결정2026-12-18)).
아래는 결정되지 않았다.

2. 전환 때 Core의 root·키를 인계하는가, 업로드를 막고 남은 원본의 TTL(최대 7일)이 끝난 뒤 새 root로 시작하는가?
3. Go에 `rawExpiresAt`·Session 만료 처리를 만드는 일을 Writer 전환의 필수 gate로 두는가?
4. 4절의 오류 분류 수정을 저장소 결정과 별개로 Core에 먼저 적용하는가?
5. 운영에서 KEK 보관·교체를 어디에 두는가(수명주기 §4.2의 KMS 또는 동등 경계)? 현재 두 adapter의 키 파일·keystore 방식의
   운영 적합성은 확인하지 않았다.
