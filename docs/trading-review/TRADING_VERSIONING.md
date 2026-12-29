# TRADING_VERSIONING.md — Trading Review Versioning & Reprocessing Contract

> **서비스 역할 적용 (ADR-072)**: Trading Review 업무 소유자로 쓰인 `Core`는 목표 설계에서
> Go를 뜻한다. 브라우저 인증/CSRF·중계와 Member/Backtest의 Core, 기존 wire 필드·hash 입력·
> enum·vector는 이 대응 대상이 아니다. 상세 우선순위와 이관 gate는
> [서비스 경계](TRADING_REVIEW_SERVICE_BOUNDARY.md)를 따른다. 기존 증적을 Go 검증 완료로 해석하지 않는다.

Analytics semantic input은 `TRADING_ANALYTICS_INPUT_HASH_V1`, 결과는 `TRADING_ANALYTICS_RESULT_SCHEMA_V2`/`TRADING_ANALYTICS_RESULT_HASH_V2`로 고정한다([ADR-107](analysis/TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md#1-분석-결과-v2)). V1 결과는 발행된 적이 없어 V2만 지원하며 V1 규칙과 vector는 기록으로 남긴다. [Input Identity](compute-protocol/TRADING_ANALYTICS_INPUT_IDENTITY.md)와 [Result Integrity](compute-protocol/TRADING_ANALYTICS_RESULT_INTEGRITY.md)의 hash projection을 따른다. `TRADING_FINDING_RULES_DISABLED_V1`에서 실제 Finding rule로 변경하면 새 VersionSet과 새 AnalysisRun을 만든다.

Normalization 결과 wire 계약은 `TRADING_NORMALIZATION_RESULT_V1`/`TRADING_NORMALIZATION_RESULT_HASH_V1`과 ADR-070의 `TRADING_NORMALIZATION_RESULT_V2`/`TRADING_NORMALIZATION_RESULT_HASH_V2`가 exact pair로 공존한다. V2의 `analyticsInputSupplement`는 V1 ReviewUnit/manifest의 의미와 hash를 유지하면서 Analytics Engine 입력을 새 Revision에 보존한다. result wire version은 계산 VersionSet의 묵시적 alias가 아니다. producer/reader 지원을 registry에 명시하고, V2 terminal은 새 result hash를 갖는 새 Revision으로만 발행한다. 기존 V1 hash·fixed vector·Revision/Result는 재해석하거나 덮어쓰지 않는다. V1 신규 생산 종료는 별도 retirement/migration 결정으로 진행하며 보존 중인 V1 조회는 유지한다. 보충값 없는 V1 Revision의 Analytics admission은 `ANALYTICS_INPUT_UNAVAILABLE`이고, compatible `RERUN_RECONSTRUCTION`/`REBUILD_LEDGER`이 새 V2 Revision을 완성해야 분석할 수 있다. Raw가 없어도 canonical source와 pinned terms가 남고 registry가 해당 변환을 지원하면 가능하며, 그렇지 않으면 `REPROCESSING_SOURCE_UNAVAILABLE` 또는 `REPROCESSING_NOT_SUPPORTED`를 반환한다. 단순 `RERUN_ANALYTICS`나 조회가 누락 근거를 만들어내지 않는다.

### Normalization 결과 버전 선택과 배포 전환

Core는 신규 Normalization Run admission에서 등록된 exact producer/reader pair 중 하나를
명시적으로 선택해 `resultSchemaVersion`과 `resultHashSpecificationVersion`을 Run과
durable dispatch에 고정한다. 선택 근거는 해당 logical request에 저장된 명시적 정책/요청이며
Compute 배포 버전이나 실행 시점 기본값이 아니다. 신규 접수 쌍은 접수 서비스의 명시 설정으로
V1/V1 또는 V2/V2 중 하나를 고르며 기본값이 없다.
[V2 켜기 조건](import/TRADING_REVIEW_NORMALIZATION_V2_ADMISSION_POLICY.md#켜기-조건)을 확인하기 전 값은 V1/V1이고,
확인한 뒤 V2/V2로 바꾼다. 접수 때 Run에 고정한 쌍이 선택 기록이다. 설정 변경은 기존 Run과 replay의 쌍을
바꾸지 않는다. V1/V1로 되돌려도 발행한 V2 Revision은 그대로 둔다(ADR-104).
Run 재전송, worker 재시작, attempt 재시도, grant 갱신, terminal `FAILED` 뒤의 새
Compute Job/Run lineage도 기존 logical request의 쌍을 계승한다. V2를 원하면
별도 명시적 재처리 요청과 새 Run/Revision을 사용한다.

Compute create는 두 필드를 필수로 받는다. 누락은 `422 REQUEST_INVALID`, 알려진
값의 V1/V2 교차 조합은 `422 RESULT_VERSION_PAIR_INVALID`, 등록되지 않은 값/쌍은
`422 RESULT_SCHEMA_UNSUPPORTED`로 Job을 만들지 않는다. 같은 key의 다른 지원 쌍은
create fingerprint가 달라 `409 IDEMPOTENCY_PAYLOAD_CONFLICT`다. 지원되지 않는
pin을 가까운 버전으로 대체하거나 무시하지 않는다. Core가 지원하지 않는 terminal 쌍은
기존 `RESULT_SCHEMA_UNSUPPORTED`이며, 지원 쌍이더라도 Run/Job pin과 다르면
`RESULT_VERSION_PIN_MISMATCH`로 `PROCESSING_FAILED` 처리하고 발행하지 않는다.

기존 저장된 V1 Run/Job은 기존 result metadata 또는 당시 V1-only producer 계약으로
확인한 뒤 V1/V1 pin을 명시적으로 backfill한다. Core는 기존 Run의 새 logical key와
성공 유일성 mapping을 V1/V1로 재키잉하되 Run/Revision ID, published result/hash와
이미 발급한 dispatch key는 유지한다. Compute는 기존 Job의 request snapshot과
idempotency fingerprint/record를 V1/V1로 함께 backfill한다. 이미 접수한 Job의
replay가 새 필수 필드를 포함해도 같은 Job에 수렴해야 한다. migration 중인 legacy
dispatch는 기존 Job ID와 pin을 조회해 재개하며, ID를 모르는 미결 접수는 두 쪽의
idempotency migration을 마치거나 drain한 뒤 재전송한다. 검증할 근거가 없거나
불일치하면 재개/발행을 보류하고 복구한다. 신규 요청의 필드 누락에는 이 legacy
해석을 적용하지 않는다.

후속 작업은 (1) Context snapshot 동기화, (2) Core V1/V1 pin·전송 및 legacy Run
backfill, (3) Compute의 필수 pin 수용·legacy Job backfill 검증, (4) Core V2 publication
검증·Revision 유일성 제약 반영, (5) 명시적 V2 선택 활성화로 나눈다. 신규 Compute
create의 두 결과 버전 필드는 모든 단계에서 필수이며, 누락은 `422 REQUEST_INVALID`다.
이전 Core의 신규 무필드 create를 Compute가 V1/V1로 해석하는 임시 경로는 두지 않는다.

Core·Compute의 실제 배포는 공동 전환으로 수행한다. 전환 시작 전에 Core의 신규
Normalization validation·retry admission과 durable dispatch의 새 create 전송을 중지한다.
공개 validation·retry 신규 접수는 대기시키지 않고 기존
`503 TEMPORARY_DEPENDENCY_FAILURE`로 거절한다. 이 거절은 Session 상태를 바꾸거나
Run·dispatch·public idempotency record를 만들지 않으며, 같은 key로 전환 후 재시도할
수 있다. 이미 접수한 요청의 조회, status/terminal 처리, 삭제·취소와 필요한 복구는
계속한다. 이 동작은 [`TRADING_REVIEW_API.md`](TRADING_REVIEW_API.md)의 일시적
의존성 실패 응답과 [`TRADING_REVIEW_ACCEPTANCE.md`](TRADING_REVIEW_ACCEPTANCE.md)의
validation/retry 상태·멱등성 규칙을 따른다.

중지 상태에서 이미 접수된 V1 Run·Job을 drain하거나 위 provenance 검증을 거쳐
V1/V1로 backfill한다. 응답이 불명확한 create는 기존 Job ID·idempotency record를
대조해 같은 Job으로 수렴시킨다. 확인되지 않은 요청은 재전송하지 않고 drain 또는
복구한다. 이전 Core 인스턴스와 미전송 dispatch가 더 이상 신규 무필드 create를
보낼 수 없음을 확인한 뒤 검증된 Core·Compute 조합을 배포한다. 분리된 DB와 실제
HTTP에서 명시적 V1/V1 create, accepted/status, terminal 및 replay를 확인하고,
성공한 뒤에만 admission·dispatch를 재개한다. 검증이 실패하면 접수 중지를 유지하고
혼합 버전 인스턴스로 새 create를 보내지 않는다. 저장된 V1 작업의 Run/Job pin과
기존 Revision/hash 및 발급된 dispatch key는 배포 전후에 유지한다. 계약 snapshot
검증은 이 runtime gate를 대신하지 않는다. Core V2 검증·불변 저장·발행이 준비된
뒤 별도 검증과 전환으로 V2 신규 선택을 활성화한다.

`inputIdentity`/`inputSetHash`는 결과 표현 버전과 무관하다. 같은 계산 입력의 V1/V2
`inputSetHash`는 같을 수 있지만 Core logical normalization key, Compute create
fingerprint 및 Revision 성공 유일성에는 결과 쌍이 들어간다. V1/V2는 같은
Book·inputSetHash·VersionSet에서도 각각 하나의 불변 LedgerRevision을 만들 수 있고,
기존 Revision/resultHash는 수정하지 않는다. V1 신규 생산 종료는 별도 결정이다.

이 문서는 Trading Review의 version compatibility, 재처리, 결과 lineage와 publication의 상세 정본이다.
제품·Aggregate 경계는 [`TRADING_REVIEW.md`](TRADING_REVIEW.md), 복원 계산은
[`TRADING_RECONSTRUCTION.md`](TRADING_RECONSTRUCTION.md), Metric 계산은
[`TRADING_ANALYTICS.md`](TRADING_ANALYTICS.md), 보관·삭제는
[`TRADING_DATA_LIFECYCLE.md`](TRADING_DATA_LIFECYCLE.md)를 따른다. 요약 불변식은
[`DOMAIN.md`](../DOMAIN.md), 결정과 이유는 [`DECISIONS.md`](../DECISIONS.md)의 ADR-062가 정본이다.

이 계약은 persistence schema, OpenAPI, queue topology, worker 구현, 과거 binary 보관 인프라와 과금 정책을
정하지 않는다. `VersionSet`, hash payload와 상태는 논리 계약이며 구현 transport나 테이블 모양을 뜻하지
않는다.

---

## 1. 원칙과 책임

1. accepted canonical record, `LedgerRevision`, 완료된 `TradingAnalysisResult`는 수정하지 않는다.
2. source/normalization/reconstruction/reconciliation/terms 변경은 새 `LedgerRevision`, Metric/Finding/config
   변경은 기존 Revision을 입력으로 새 `TradingAnalysisRun`을 만든다. 한 요청이 둘 다 요구하면 둘 다 새로
   만든다.
3. 재처리는 기존 `TradingImportSession`이나 `TradingAnalysisRun`을 다시 열지 않고 Core 소유
   `TradingReprocessingRun`으로 추적한다.
4. Core는 admission, ownership, 삭제 세대, idempotency, lineage, immutable 장기 결과와 latest pointer를
   소유한다. Compute는 요청에 고정된 버전의 compatibility를 검증하고 계산하며 장기 제품 상태를 소유하지
   않는다.
5. Raw CSV 삭제 후 `SourceEvidenceSnapshot`은 사용자 근거 조회용 allowlist snapshot이지 Adapter 입력의
   byte-equivalent 대체물이 아니다.
6. 배포만으로 기존 결과를 자동 교체하지 않는다. 새 결과가 완전히 검증되어 `COMPLETED`되기 전에는 기존
   Review와 latest pointer를 유지한다.
7. 과거 결과 재현과 최신 정의 재계산은 별도 기능이다. implementation이 없어 replay할 수 없어도 보관 중인
   결과와 version metadata는 조회 가능하다.

## 2. Version Taxonomy

`version`은 의미 정의와 구현 artifact를 구분한다. 하나의 `analyticsVersion`으로 아래 경계를 숨기지 않는다.

| Version | 의미 | 소유 서비스 | 변경 조건 | 입력 compatibility | 결과 영향 | 재처리 | 새 LedgerRevision | 새 AnalysisRun | 과거 조회 | 폐기 |
|---|---|---|---|---|---|---|---:|---:|---|---|
| `sourceDialectVersion` | source bytes/header/value의 해석 계약 | Compute 정의, Core pin | provider export 문법·의미 변경 | Adapter registry가 exact 지원 선언 | parse 가능성과 canonical input | raw reparse | 예 | 필요 시 예 | 영향 없음 | 신규 실행 중단 가능, metadata 유지 |
| `adapterVersion` | dialect detection/parsing/mapping 정의 | Compute | parser mapping 또는 validation 의미 변경 | 지원 dialect 목록과 exact match | canonical record/provenance | raw reparse | 예 | 필요 시 예 | 영향 없음 | 동일 |
| `normalizerVersion` | parsed field를 canonical record로 만드는 의미 | Compute | field normalization/identity/분해 규칙 변경 | dialect와 target canonical schema 명시 | canonical record/content hash | 보통 raw 필요 | 예 | 필요 시 예 | 영향 없음 | 동일 |
| `canonicalSchemaVersion` | canonical `TradingRecord` logical schema | Core 계약, Compute producer | field 의미·필수성·serialization 변경 | reconstruction별 지원 범위 | ledger content/capability | migration 또는 raw reparse | 예 | 필요 시 예 | 영향 없음 | 읽기 decoder 유지 또는 opaque payload 조회 |
| `instrumentTermsVersion` | step/tick/multiplier/settlement precision 의미 | Core pin, Compute 사용 | terms 값·출처·해석 변경 | product/policy가 exact 지원 | allocation/tolerance/notional | canonical에서 rebuild | 예 | 필요 시 예 | 영향 없음 | 참조가 남으면 삭제 금지, unavailable 표시 |
| `reconstructionPolicyVersion` | record→episode/allocation 규칙 | Compute | state transition, eligibility, allocation 변경 | canonical schema/terms 명시 | ReviewUnit·capability·manifest | rebuild | 예 | 필요 시 예 | 영향 없음 | 신규 실행 중단 가능 |
| `reconciliationVersion` | candidate/tolerance/match/status 규칙 | Compute | matching 또는 tolerance 의미 변경 | reconstruction output/schema 명시 | manifest/eligible population | rebuild | 예 | 필요 시 예 | 영향 없음 | 신규 실행 중단 가능 |
| `reviewUnitSchemaVersion` | analytics 입력인 ReviewUnit logical schema | Core 계약, Compute producer/consumer | field 또는 의미 변경 | reconstruction producer와 Metric consumer 명시 | Metric input/evidence | rebuild 또는 호환 시 analytics | 조건부 | 예 | 영향 없음 | reader/metadata 유지 |
| `metricDefinitionVersion` | population, capability, relation, formula 의미 | Compute | 계산 의미 변경 | ReviewUnit schema/capability exact range | Metric 값·status·evidence | analytics rerun | 아니오 | 예 | 영향 없음 | 신규 실행 중단 가능 |
| `findingRuleSetVersion` | Metric에서 Finding을 선택·서술하는 규칙 | Compute | gate/rank/template 의미 변경 | Metric ID/version 명시 | Finding 집합·설명 | finding reevaluation | 아니오 | 예 | 영향 없음 | 신규 실행 중단 가능 |
| `analysisConfigVersion` | config schema/default 의미 | Core 계약, Compute consumer | config field/schema/default 변경 | Metric/Finding 지원 schema 명시 | period/threshold/outcome 비교 | analytics rerun | 아니오 | 예 | 영향 없음 | config payload와 hash 유지 |
| `evidenceSchemaVersion` | result→ReviewUnit→record evidence 구조 | Core 계약, Compute producer | membership/provenance schema 변경 | producer/reader 지원 범위 | evidence artifact/hash | 영향 단계 재실행 | 조건부 | 예 | 기존 evidence 조회는 pinned reader 범위 | reader 없으면 opaque metadata 조회 |
| `dataPolicyVersion` | retention/masking/deletion 정책 묶음 | Core | lifecycle 의미 변경 | 모든 import에 exact pin | lifecycle/access, 계산값 아님 | 계산 재실행 안 함 | 아니오 | 아니오 | 강화 정책 제외 기존 pin 표시 | ADR-061에 따름 |

`필요 시 예`는 새 Revision이 만들어졌거나 사용자가 새 ledger 결과까지 요청할 때 그 Revision을 대상으로 새
AnalysisRun을 생성한다는 뜻이다. 새 Revision만 만드는 `REBUILD_LEDGER`는 분석 없이 완료할 수 있다.

Binance Position timestamp를 기존 분 구간 의미에서 second-precision exact instant로 교정하고 physical dialect,
artifact coverage와 lossless symbol identity를 확정한 변경은 단순 문구 수정이 아니다. 구현 registry에서는
source dialect/adapter/normalizer/canonical schema/reconstruction/reconciliation의 새 compatible set을 명시하고
기존 accepted Revision을 in-place 수정하지 않는다. OpenAPI `0.3.0`에서 도입한 이 payload 의미는 `0.4.0`에서도 유지한다.

### 2.1 Version identifier

- 사용자와 reviewer가 의미를 구분해야 하는 definition/schema/policy는 immutable 명시 버전 ID를 사용한다.
  예: `BINANCE_USDS_TRADE_HISTORY_V1`, `CANONICAL_TRADING_RECORD_V1`, metric definition `1`.
- Semantic Version는 사람에게 공개하는 bundle의 호환성 약속이 실제로 정의된 경우에만 보조 표기로 사용할 수
  있다. `major/minor/patch`만 보고 단계 간 compatibility를 추론하지 않고 registry 선언을 정본으로 삼는다.
- 실행 구현은 content-addressed `implementationDigest`를 기록한다. 배포 환경에서는 container image digest
  같은 immutable build digest를 사용하며 mutable tag나 source commit만 사용하지 않는다.
- CI의 immutable build ID는 진단·artifact lookup metadata로 함께 기록할 수 있지만 digest를 대신하지 않는다.
- source commit은 진단 metadata로 추가할 수 있지만 runtime version의 유일한 식별자가 아니다.
- `AnalysisConfig`와 합성 `VersionSet`은 아래 canonical serialization의 SHA-256 hash로 식별한다.
- rule/schema ID와 version은 content hash로 대체하지 않는다. ID/version은 의미, hash는 payload 동일성을
  설명한다.

```text
NormalizerVersion
├── sourceDialectVersionByArtifactRole
├── adapterVersion
├── normalizerVersion
├── canonicalSchemaVersion
└── implementationDigest

ReconstructionVersion
├── instrumentTermsVersionByInstrument
├── reconstructionPolicyVersion
├── reconciliationVersion
├── reviewUnitSchemaVersion
├── evidenceSchemaVersion
└── implementationDigest

AnalyticsVersion
├── metricDefinitionVersionsByMetricId
├── findingRuleSetVersion
├── analysisConfigVersion
├── analysisConfigHash
├── evidenceSchemaVersion
└── implementationDigest
```

`TargetVersionSet`은 요청 시 위 applicable field를 전부 명시한다. `latest`, 빈 값, mutable image tag는 저장된
target이 될 수 없다. admission에서 registry alias를 exact immutable ID로 resolve한 뒤 그 값을 run에 고정한다.

### 2.2 신규 Import Normalization pin hash 규칙

상태: **ADR-085 채택(2026-11-20)**. [Create 정책](import/TRADING_REVIEW_IMPORT_CREATE_POLICY.md#신규-승인-profile의-확정-범위)의 신규 승인 profile에 적용한다.
규칙 식별자는 `TRADING_IMPORT_NORMALIZATION_PIN_HASH_V1`이다. 승인 profile/원 접수 출처에서 식별하며 기존 public/Compute wire에 새 필드나 enum을 추가하지 않는다.
§2.1의 일반 설명·§16의 기존 result codec과 구분하는 scoped 규칙이다. 기존 input/result/flat engine hash·기존 Session/Revision/fixture의 값은 바꾸지 않는다.

#### 적용 shape와 projection

최초 신규 승인 profile은 **Normalizer + Reconstruction**만 포함한다. root는 정확히 `normalizer`, `reconstruction`, `versionSetHash`다.
`analytics`는 생략하며 null/빈 object를 동등한 입력으로 치환하지 않는다. component 필드명/기존 VersionIdentifier·digest 의미는 현재 OpenAPI를 유지한다.

| component | 자기 hash를 제외한 정확한 필드 |
|---|---|
| normalizer | sourceDialectVersionsByArtifactRole, adapterVersion, normalizerVersion, canonicalSchemaVersion, implementationDigest |
| reconstruction | instrumentTermsVersionByInstrument, reconstructionPolicyVersion, reconciliationVersion, reviewUnitSchemaVersion, evidenceSchemaVersion, implementationDigest |

role map은 정확히 TRADE_HISTORY/POSITION_HISTORY다. terms map은 승인한 지원 catalog 전체의 instrument→불변 terms version이다.
필수 누락·unknown field·중복 key·null·지원하지 않는 값/형식을 거절한다. 이 profile의 hash 입력은 object와 유효한 Unicode scalar string만 사용하며 array/number/bool을 새로 허용하지 않는다.
초기 신규 승인의 terms map은 nonempty여야 한다. 기존 empty map 저장값의 구조 허용을 변경하거나 그것만으로 손상이라 판정하지 않는다.

```text
HN = lowerhex(SHA-256(JCS(normalizer에서 자기 versionSetHash 하나만 제외)))
HR = lowerhex(SHA-256(JCS(reconstruction에서 자기 versionSetHash 하나만 제외)))

HC = lowerhex(SHA-256(JCS({
  normalizer: HN을 포함한 검증된 전체 normalizer,
  reconstruction: HR을 포함한 검증된 전체 reconstruction
})))
```

component의 선언 hash가 HN/HR과 일치하는지 먼저 확인하고 top-level 선언 hash를 HC와 비교한다.
composite 계산에서 child hash까지 재귀적으로 제거하거나 hash 두 개만 묶는 다른 projection을 사용하지 않는다.
계산된 값으로 선언 hash를 먼저 덮어써 불일치를 숨기지 않는다. hash 일치와 실제 producer/consumer 지원은 별도 승인이다.

#### canonical bytes와 변경 영향

[RFC 8785 JCS](https://www.rfc-editor.org/rfc/rfc8785.html#section-3.2)의 UTF-16 code unit 정렬·string escape·UTF-8 출력을 사용한다.
원 JSON bytes를 그대로 SHA-256하는 규칙이 아니다. 중복 key/잘못된 UTF-8·단독 surrogate는 손실 없이 parse하며 대체 문자로 고쳐 수용하기 전에 거절한다.
정상 U+FFFD는 허용하며 NFC/NFD·trim·case folding·slash/문자열 값 변환을 하지 않는다. Unicode normalization을 해서는 안 된다.
BOM·외부 whitespace 없는 canonical UTF-8 bytes에 SHA-256을 적용하고 64자리 lowercase hex를 기록한다.

JSON field 순서/무의미 공백/동등 escape만 다르면 같은 hash다. version/digest/terms가 바뀌면 해당 component와 composite가 달라진다.
다른 component의 의미가 같으면 그 component hash는 유지한다. manifest/profile ID·원문 파일 checksum·정책 ID·owner/key·DB ID·시각/current label·worker/storage 경로는 이 projection에 넣지 않는다.
정책은 별도로 exact 승인하고 request A의 기존 dataPolicyVersion 부분은 그대로 둔다. hash 규칙 식별자 자체도 이 projection에 추가하지 않으며 출처 binding으로 구분한다.

#### 초기 profile과 terms snapshot

Go는 초기 신규 Import를 Normalizer/Reconstruction profile로 승인한다. Analytics 버전·실제 AnalysisConfig/hash는 후속 Analysis admission에서 대상 Revision과 함께 별도로 고정한다.
기존 optional Analytics 모델/과거 포함·null pin을 제거하지 않는다. Normalization V2 analyticsInputSupplement와 결과 schema/hash pair도 유지한다.
Analysis 접수의 분석 VersionSet `versionSetHash`는 [ADR-102](analysis/TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md#분석-versionset-hash)가 정한다.
Analytics를 제외한다는 이유로 기존 composite를 임의 projection/재계산해 원 Session에 덮어쓰지 않는다. 장래 multi-stage bundle은 별도 규칙과 수용을 갖춘다.

지원할 instrument catalog·terms version map·그 version에 대응하는 실제 terms snapshot을 Create 이전 승인에서 일관되게 고정한다.
실행에는 원 승인 snapshot의 실제 descriptor 값을 전달하고 Compute의 exact 비교를 유지한다. 실행 시점 current 설정으로 같은 version의 값을 바꾸지 않는다.
전체 지원 catalog를 고정하므로 거래에 사용하지 않은 instrument의 terms 변경도 새 profile의 Reconstruction/composite hash를 바꿀 수 있다.
이미 생성된 Session은 원 pin을 유지한다. 업로드 뒤 실제 사용 subset으로 실행 pin을 다시 만드는 흐름은 이번 초기 profile에 도입하지 않는다.

참조 중인 terms snapshot의 보존은 기존 보관/삭제·공유 자원 정책을 따른다. 실제 참조가 필요한 값을 임의 정리하지 않고 과거 binary 영구 보관도 가정하지 않는다.
원 snapshot/실행 구현을 제공할 수 없으면 해당 실행을 지원 불가로 처리하며 가까운/current로 대체하지 않는다.
원 receipt 복구는 신규 실행이 아니므로 과거 Compute binary/실제 terms 값의 현재 가용성을 필수 조건으로 삼지 않는다.

#### 원 승인 출처와 legacy

신규 적용 규칙은 원 Session과 함께 영속적으로 식별 가능해야 한다. 최소 의미 정보는 다음과 같다.

| 정보 | 의미 |
|---|---|
| 원 Session 연결 | 원 owner/parent·pin/mapping과 같은 접수에 속한 immutable 연결 |
| 적용 hash 규칙 ID | TRADING_IMPORT_NORMALIZATION_PIN_HASH_V1의 명시 적용 근거 |
| manifest byte SHA-256 + profile ID | 원문 공급물과 그 안에서 선택한 불변 profile 식별. manifest ID만으로 대체하지 않음 |
| 승인 evidence SHA-256 | 신뢰된 배포 경로에서 확인한 승인 근거의 content-addressed 참조 |
| terms snapshot 식별/무결성 근거 | 원 version map과 실제 descriptor 값의 불변 연결을 확인할 근거 |

신뢰된 manifest/승인/terms 준비·외부 I/O는 business Tx 밖이다. 원 Session·mapping·출처 연결은 같은 실제 Tx에서 모두 확정하거나 rollback한다.
출처는 오늘 current 목록·프로세스 메모리·휘발 로그·변경 가능한 경로만으로 남기지 않는다. 필요한 과거 metadata를 읽을 근거를 보존한다.
공유 승인 artifact를 Session마다 전체 복제하거나 별도 업무 Aggregate를 강제하지 않는다. 물리 column/관계·DTO/carrier는 Go 저장 설계에서 확정한다.
원 mapping은 승자 pin/출처를 가리켜야 하며 후발 후보가 이를 덮어쓰지 않는다. UNKNOWN 복구도 같은 원 key·원 출처를 사용한다.

신규 hash 규칙이 legacy에 소급 적용되는 것은 아니다. 과거 producer/형식과 원 binding이 입증된 읽기 profile로 원 receipt를 복구하고, 새 규칙으로 검증했다고 표시하지 않는다.
새 규칙 출처가 없다는 이유만으로 기존의 입증된 legacy 복구를 일괄 차단하거나 새 출처를 자동 부여하지 않는다.
실제 형식/원 관계가 불명확하면 안전하게 중단한다. 계산해 맞는 hash 규칙을 추측하거나 raw JSON/기존 hash/ID/mapping을 재작성하지 않는다.
현재 Guard를 통과한 정상 receipt 복구는 오늘 manifest/evidence/terms provider에 새 실행 승인을 다시 요청하는 경로가 아니다.

#### 승인과 실패·수용

manifest 자기 선언/파일 checksum만으로 승인하지 않는다. 신뢰된 배포 경로에서 승인된 정책·exact 버전/digest·실제 producer/reader 지원과 terms를 연결한다.
구조·hash identity·지원 조합을 각각 검증한다. 구성/참조/예산 오류·hash 불일치·승인 근거 미확인은 유효한 provider 조립 실패다.
정상 provider에서 신규 policy 미지원은 기존 operation의 VERSION_UNAVAILABLE 의미를 유지한다. 저장 형식 미지원과 검증된 손상을 내부에서 구분하며 새 공개 오류 code/status를 임의 생성하지 않는다.
현재 authority/ACTIVE parent/삭제 Guard·명시 차단/cutover를 우회하지 않고 지원 종료를 자동 upgrade/repin으로 처리하지 않는다.

신규 고정 vector는 원 projection·canonical JSON·UTF-8 hex·예상 hash, component 독립 변경/composite 전파·escape/Unicode 순서·중복/오류 사례를 포함한다.
별도 구현/도구에서 저장된 기대값을 검증한다. 기존 synthetic component hash vector는 input identity oracle로 보존하며 승인 vector로 재명명하지 않는다.
신규 [고정 vector/독립 검증](../../fixtures/trading-import-pins/README.md)은 component/composite projection·canonical bytes·예상 hash를 검증한다. 기존 synthetic input identity vector는 유지한다.
정책/vector 성공은 실제 Compute·legacy DB/출처 저장·HTTP·운영 수용이 아니다. 실제 provider 활성화 전에 그 증거를 갖춘다.

## 3. Version Registry와 Availability

Core가 사용자·lineage 상태를 소유하고 Compute가 실행 가능 구현과 compatibility manifest를 제공한다. Core의
registry snapshot은 실행 admission 때 고정되며 registry 변화가 이미 시작한 run의 target을 바꾸지 않는다.

| 상태 | 신규 실행 | 기존 결과 조회 | 동일 version replay | 최신 version 재처리 | 사용자 안내 | 운영 조치 |
|---|---|---|---|---|---|---|
| `ACTIVE` | 가능 | 가능 | 입력이 있으면 가능 | 가능 | 현재 지원 | 없음 |
| `DEPRECATED` | 명시적 pin/승인 시 가능, default 선택 금지 | 가능 | 구현·입력이 있으면 가능 | ACTIVE target 권고 | 지원 종료 예정과 대안 표시 | retirement plan 필요 |
| `READ_ONLY` | 불가 | 가능 | 불가 | 호환되는 ACTIVE target으로만 가능 | 과거 결과 조회 전용 | migration은 별도 plan |
| `UNAVAILABLE` | 불가 | 가능 | 불가, `VERSION_UNAVAILABLE` | 입력·target compatibility가 있으면 가능 | 구현 부재, 결과 자체는 유효할 수 있음 | artifact 복구를 가정하지 않음 |

과거 binary를 영구 보관한다고 가정하지 않는다. availability는 version component별이며 합성 VersionSet은 한
필수 component라도 실행 불가하면 그 실행에 대해 불가다. `TARGET_VERSION_RETIRED`는 registry가 target을
`READ_ONLY`로 바꾼 뒤의 신규 요청, `VERSION_UNAVAILABLE`은 구현이나 terms 자체가 없어 실행할 수 없는 경우다.

## 4. Compatibility Contract

| From → To | producer/consumer 선언 | 허용 | unknown field | forward compatibility | 불일치 failure |
|---|---|---|---|---|---|
| source dialect → Adapter | Adapter가 artifact role별 dialect exact ID 목록 선언 | 선언된 ID만 | dialect가 허용한 extra column만 warning+fingerprint | 기본 금지 | `VERSION_INCOMPATIBLE` 또는 import schema code |
| Adapter → normalizer | Adapter output schema와 normalizer input schema exact/range | registry에 명시된 조합 | schema가 ignorable로 선언한 field만 | 기본 금지 | `VERSION_INCOMPATIBLE` |
| normalizer → canonical schema | normalizer가 생성 schema exact ID 선언 | exact producer contract | 보존/무시 정책이 schema에 명시된 field만 | 암묵 허용 금지 | `CANONICAL_SCHEMA_INCOMPATIBLE` |
| canonical schema → reconstruction | policy가 지원 schema ID 목록 선언 | exact listed schema | 계산 의미에 영향 없는 field만 ignore 가능 | 기본 금지 | `CANONICAL_SCHEMA_INCOMPATIBLE` |
| reconstruction → reconciliation | episode/allocation schema와 reconciliation version 조합 선언 | registry 조합만 | 금지, extension point 명시 시만 허용 | 기본 금지 | `VERSION_INCOMPATIBLE` |
| reconciliation → ReviewUnit schema | producer schema exact ID 선언 | exact listed schema | evidence-preserving extension만 선언적으로 허용 | 기본 금지 | `VERSION_INCOMPATIBLE` |
| ReviewUnit schema/capability → Metric | Metric별 required schema IDs와 capability set 선언 | 둘 다 충족 | Metric 의미와 무관하다고 선언된 field만 | 기본 금지 | schema는 `VERSION_INCOMPATIBLE`, capability는 기존 `MISSING_CAPABILITY` |
| Metric → Finding rule | rule이 metric ID와 definition version set 선언 | 모두 exact match | 알 수 없는 Metric을 자동 포함하지 않음 | 금지 | `VERSION_INCOMPATIBLE` |
| result → evidence schema | result producer와 reader가 schema ID 선언 | exact 또는 registry의 lossless reader | 알 수 없는 evidence member를 버리고 성공 금지 | 기본 금지 | `VERSION_INCOMPATIBLE` |

호환되지 않는 입력을 자동 변환하거나 가장 가까운 version으로 실행하지 않는다. 변환이 필요하면 registry에
source/target과 lossless 여부가 등록된 명시적 migration을 실행하며 새 Revision/Run과 lineage를 만든다.

## 5. Change Impact Matrix

| 변경 | Raw 필요 | 새 LedgerRevision | 새 AnalysisRun | 기존 결과 |
|---|---:|---:|---:|---|
| source dialect/Adapter | 원칙적으로 필요 | 예 | 새 ledger를 분석할 때 예 | 보존 |
| normalizer | 원칙적으로 필요 | 예 | 새 ledger를 분석할 때 예 | 보존 |
| canonical schema | migration 가능 시 canonical, 아니면 Raw | 예 | 새 ledger를 분석할 때 예 | 보존 |
| instrument terms | canonical record + 새 pinned terms | 예 | 새 ledger를 분석할 때 예 | 보존 |
| reconstruction policy | canonical record | 예 | 새 ledger를 분석할 때 예 | 보존 |
| reconciliation rule | canonical record | 예 | 새 ledger를 분석할 때 예 | 보존 |
| Metric definition | 불필요 | 아니오 | 예 | 보존 |
| Finding rule | 불필요 | 아니오 | 예 | 보존 |
| AnalysisConfig | 불필요 | 아니오 | 예 | 보존 |
| data policy | 불필요 | 아니오 | 아니오 | lifecycle 정책 적용 |

예외는 다음과 같이 닫는다.

- Adapter/normalizer 결과가 byte-for-byte 같을 것이라는 선언만으로 기존 Revision을 재사용하지 않는다. 변경을
  검증하려면 raw reparse와 새 Revision을 만든다. raw가 없으면 그 검증은 불가능하다.
- canonical migration은 registry에 등록된 결정론적·lossless migration이고 source provenance/evidence를
  보존할 때만 raw를 대신한다. in-place migration은 금지한다.
- reconstruction/reconciliation은 canonical record만으로 충분해야 하지만 target policy가 더 새 canonical
  field나 instrument terms를 요구하면 `CANONICAL_SCHEMA_INCOMPATIBLE` 또는
  `INSTRUMENT_TERMS_UNAVAILABLE`로 실패한다.
- Finding-only 재평가도 immutable result boundary와 evidence hash를 보존하기 위해 새 AnalysisRun을 만든다.
- 보안·삭제 강화는 version pin보다 우선할 수 있지만 계산 result를 rewrite하지 않고 접근/보관에 적용한다.

## 6. TradingReprocessingRun Aggregate

```text
TradingReprocessingRun
├── id
├── ownerId
├── tradingBookId
├── sourceLedgerRevisionId
├── sourceAnalysisRunId?
├── type
├── trigger
├── sourceVersionSet
├── targetVersionSet
├── reasonCode                         # 자유형 금융 payload 금지
├── initiatedBy
├── inputAvailability
├── deletionGeneration
├── idempotencyKey
├── status
├── attempt
├── createdLedgerRevisionId?
├── createdAnalysisRunId?
├── differenceSummary?
├── failure?
├── createdAt
└── completedAt?
```

Core가 소유한다. `sourceAnalysisRunId`는 analytics/finding rerun이나 diff 대상이 있을 때만 필요하다. 한 run은
exact source/target/type을 고정하며 target 변경은 새 run이다.

```text
PENDING → VALIDATING_INPUT → RUNNING → COMPLETED
        └───────────────────────→ FAILED
        └───────────────────────→ CANCELLED
```

- `COMPLETED`, `FAILED`, `CANCELLED`는 terminal이며 다시 열지 않는다.
- retry는 같은 logical idempotency key와 증가한 attempt로 수행한다. 성공 결과가 있으면 그 결과를 반환하고,
  terminal failure 뒤 다시 실행하면 새 run ID를 만들되 `retryOfReprocessingRunId` lineage로 연결한다.
- cancellation은 best effort다. terminal publication transaction 전이면 output을 저장하지 않고
  `CANCELLED`; 이미 `COMPLETED`면 취소가 결과를 되돌리지 않는다.
- 삭제 요청 commit은 generation을 올리고 admission/callback 저장을 막는다. running run은 cancel/discard하며
  삭제가 reprocessing보다 우선한다.
- 부분 성공을 publish하지 않는다. 새 Revision과 그 Revision을 대상으로 한 AnalysisRun을 함께 요청했다면
  Revision은 내부적으로 생성될 수 있어도 Analysis까지 성공하고 hash/generation 검증을 통과할 때만
  reprocessing 전체를 `COMPLETED`로 publish한다. 실패 시 새 artifact는 latest가 되지 않으며 cleanup 대상이다.
- Revision 생성과 Analysis 계산 자체를 하나의 장기 DB transaction으로 묶지 않는다. Core의 최종 publication
  transaction이 ownership, generation, hashes, lineage, terminal status를 함께 검증해 원자적으로 visible
  pointer를 바꾼다.
- callback은 run ID, target VersionSet hash, deletion generation, attempt token을 모두 일치시킨다. 과거 attempt
  또는 삭제 전 callback은 `STALE_RESULT_AFTER_DELETION` 또는 `REPROCESSING_CONFLICT`로 discard한다.

## 7. Reprocessing Types

| Type | 필요한 source | 필요한 version | 생성 Aggregate | lineage | 주요 실패 | 사용자 설명 |
|---|---|---|---|---|---|---|
| `REPARSE_SOURCE` | active raw bytes + artifact metadata | dialect/adapter/normalizer/canonical + downstream target | 새 LedgerRevision, 요청 시 새 AnalysisRun | source import/revision → reprocessing → target | source unavailable, dialect incompatible | 원본 파일을 새 parser 정의로 다시 해석 |
| `REBUILD_LEDGER` | canonical source set 또는 registered migration input | schema/terms/reconstruction/reconciliation | 새 LedgerRevision, 요청 시 새 AnalysisRun | parent revision(s) → target revision | schema/terms unavailable | 보존된 canonical 기록으로 장부를 다시 구성 |
| `RERUN_RECONSTRUCTION` | canonical records + terms | reconstruction/reconciliation/ReviewUnit/evidence | 새 LedgerRevision, 요청 시 새 AnalysisRun | source revision → target revision | incompatible canonical | 복원·조정 규칙으로 새 장부 결과 생성 |
| `RERUN_ANALYTICS` | retained LedgerRevision/manifest | Metric/Finding/config/evidence | 새 TradingAnalysisRun | source revision 및 optional parent run → target run | version/capability incompatible | 같은 장부를 선택한 분석 정의로 재계산 |
| `REEVALUATE_FINDINGS` | retained Metric result와 evidence, 또는 같은 Revision | exact Metric definitions + target Finding rules/config | 새 TradingAnalysisRun | parent run → target run | source Metric incompatible | 지표는 유지 가능한 범위에서 Finding 규칙만 재평가 |

`REEVALUATE_FINDINGS`가 기존 Metric payload를 재사용하려면 rule이 요구하는 exact Metric definition/evidence
schema와 source config가 같아야 한다. 그렇지 않으면 `RERUN_ANALYTICS`로 승격하지 않고 실패한다.

## 8. Raw Source Availability

```text
ReprocessingInputAvailability
├── RAW_AND_CANONICAL
├── CANONICAL_ONLY
├── RESULT_ONLY
└── DELETED
```

| Input Availability | Adapter Reparse | Reconstruction | Metric Recalculation | Existing Result View |
|---|---:|---:|---:|---:|
| `RAW_AND_CANONICAL` | 가능, TTL/generation 확인 | 가능 | 가능 | 가능 |
| `CANONICAL_ONLY` | 불가 | target schema/terms 호환 시 가능 | retained Revision 호환 시 가능 | 가능 |
| `RESULT_ONLY` | 불가 | 불가 | 불가 | 가능, retained payload/metadata만 |
| `DELETED` | 불가 | 불가 | 불가 | lifecycle scope에 따라 불가 |

- raw TTL 만료 뒤 Adapter reparse는 성공으로 처리하지 않고 `REPROCESSING_SOURCE_UNAVAILABLE`이다.
- `SourceEvidenceSnapshot`은 raw를 대체하지 않는다. canonical migration/reconstruction의 provenance 확인에는
  쓸 수 있어도 Adapter에 입력하지 않는다.
- 오래된 canonical schema가 target reconstruction과 호환되지 않고 registered migration도 없으면
  `CANONICAL_SCHEMA_INCOMPATIBLE`이다.
- 재업로드는 새 `TradingImportSession`이다. owner와 Book ownership을 다시 검증하고 artifact content hash,
  canonical source identity와 overlap/conflict 검사를 통과한 경우에만 `reuploadOfImportSessionId`와 parent
  Revision edge를 기록한다. 이 검사는 선택적인 reupload lineage 연결만 위한 것이며 독립된 새 Import의
  한-Session Revision을 기존 Revision에 합치거나 cross-session 충돌 때문에 거부하는 단계가 아니다.
  hash 유사성만으로 자동 연결하지 않는다.
- 삭제된 artifact나 key를 backup에서 재처리 목적으로 복원하지 않는다.

## 9. Trigger와 Automatic Policy

| Trigger | 사용자 동의 | 자동 실행 | quota/비용 | 우선순위 | 알림 | 취소 | audit |
|---|---|---|---|---|---|---|---|
| `USER_REQUESTED` | 요청 자체가 동의 | 가능 | 제품 설정, 이번 계약에서 과금 미확정 | 일반 | 시작/완료/실패 | terminal 전 가능 | 필수 |
| `SYSTEM_MIGRATION` | 승인된 migration plan에 명시 | batch만 가능 | 운영 budget | plan에 따름 | 영향 사용자에게 결과/실패 | batch 정책 | plan/actor/범위 필수 |
| `BUG_FIX` | 기본은 요청 필요 | incident migration 승인 시만 | 운영 결정 | correctness에 따라 | 필수 | 안전하면 가능 | defect/version/범위 필수 |
| `SECURITY_FIX` | incident plan이 정함 | 승인된 plan만 | quota 미차감 기본 | deletion/security hold 다음 | 필수, 공개 범위는 incident plan | plan이 정함 | 최고 수준, payload 금지 |
| `DEFINITION_UPGRADE` | 기본 요청 필요 | 불가 | 제품 설정 | 일반 | 완료/비교 가능성 안내 | 가능 | 필수 |
| `SUPPORT_RECOVERY` | owner 요청/승인 ticket | 자동 불가 | 운영 결정 | 일반 | 필수 | 가능 | ticket/actor/scope 필수 |

확정 정책은 다음과 같다.

- 새 Adapter 배포는 기존 import를 자동 reparse하지 않는다.
- reconstruction bug fix는 기존 ledger를 자동 rebuild하지 않는다. correctness/security incident라면 승인된
  migration plan으로 별도 실행한다.
- Metric/Finding version 배포는 자동 rerun하지 않는다.
- 결과 화면 접근을 trigger로 하는 lazy reprocessing은 금지한다. 읽기 요청이 계산이나 latest 변경을
  일으키지 않는다.
- 대규모 migration은 대상 query, 고정 target VersionSet, dry-run/용량/rate limit, cancellation, notification,
  audit와 rollback이 아니라 publication 중단 계획을 먼저 승인한다.
- 실패 retry는 bounded backoff와 capacity admission을 사용한다. 수치값은 운영 configuration이며 의미를
  바꾸지 않는다.
- 결과는 모든 산출물·hash·lineage·deletion generation 검증 뒤 한 번에 publish한다.

우선순위는 `Deletion > Security hold > Reprocessing > New analysis`다. 법률상 hold는 현재 확정하지 않으며
별도 법률/ADR 없이는 만들지 않는다.

여기서 `Security hold`는 incident 대응 중 새 계산/publication을 일시 중단하는 운영 gate이며 데이터의 법적
장기 보존을 뜻하지 않는다. retention을 늘리는 legal hold는 확정된 계약이 아니다.

## 10. Idempotency

```text
idempotencyKey = SHA-256(canonical JSON {
  ownerId,
  tradingBookId,
  sourceRevisionContentHash,
  sourceAnalysisResultHash?,
  targetVersionSetHash,
  analysisConfigHash?,
  reprocessingType
})
```

- `reason`, trigger, 생성 시각, random ID, worker, attempt는 logical identity에 넣지 않는다.
- map key는 Unicode code point 순, set은 정해진 semantic key 순으로 정렬한다. config 입력 순서나 JSON
  whitespace는 hash에 영향 주지 않는다.
- 같은 key가 진행 중이면 기존 run을 반환한다. 성공한 결과가 있으면 새 결과를 만들지 않고 기존
  `COMPLETED` run/result를 반환한다.
- terminal failure 뒤 retry는 같은 key를 유지하고 새 run/attempt를 failure lineage에 연결한다. 동시에 하나의
  active attempt만 허용한다.
- target version 또는 config의 의미 있는 값이 달라지면 hash와 key가 달라진다.
- 같은 key로 서로 다른 source pointer나 target payload가 제시되면 `REPROCESSING_CONFLICT`다.

이 logical idempotency key와 Compute normalization **생성** key는 서로 다른 경계다.
Normalization 생성 key/fingerprint에는 최초 `attemptToken`이 포함되지만,
같은 active Compute job에서 grant를 교체하거나 실패한 worker attempt를 재개할 때는
ADR-064의 독립 grant-update key와 CAS를 사용한다. 새 token은 기존 생성 key나
deterministic engine `resultHash`를 바꾸지 않는다. terminal `FAILED` 뒤의 새
Compute job은 새 생성 key/Core logical dispatch ID를 쓰고 같은 ImportSession의
Core `retryOf` lineage에 연결한다. reprocessing logical key는 worker attempt와
무관하게 그대로 유지한다.

## 11. Lineage

lineage는 기존 결과를 수정하는 연결이 아니라 새 immutable 결과의 생성 관계다.

```text
TradingSourceArtifact → TradingImportSession → LedgerRevision v1
                                            └→ LedgerRevision v2
                                                ├→ TradingAnalysisRun metric-v1
                                                └→ TradingAnalysisRun metric-v2
```

Revision/Run lineage edge는 최소 다음을 가진다.

```text
parentLedgerRevisionIds[]
parentAnalysisRunId?
sourceImportSessionIds[]
reprocessingRunId
reprocessingType
reasonCode
sourceVersionSet
targetVersionSet
initiatedBy
inputAvailability
resultHash
createdAt
```

여러 ImportSession을 포함하거나 registered migration이 여러 source Revision을 합성할 수 있으므로 lineage는
단일 parent tree가 아닌 DAG다. cycle은 금지하며 모든 parent는 같은 owner/Book이어야 한다. 일반 단일
Revision 재처리도 배열 크기 1인 edge로 표현한다. lineage payload와 result 내부 provenance가 다르면
`LINEAGE_INCONSISTENT`다.

## 12. Publication, Historical Review와 Difference

### 12.1 Publication

- 새 Revision/Run이 `FAILED` 또는 `CANCELLED`여도 기존 Review와 latest pointer는 변하지 않는다.
- 성공 산출물은 검증 전 staging 상태이며 사용자 Review에 부분 노출하지 않는다.
- `COMPLETED` publication transaction만 immutable target을 visible로 만들고 latest pointer를 선택적으로
  갱신한다. pointer 변경 정책은 요청에 고정하며 시스템이 deprecated/unavailable 이유만으로 자동 전환하지
  않는다.
- Review latest pointer가 AnalysisRun을 가리키면 그 Run이 참조하는 LedgerRevision과 한 쌍으로 바뀌어야 한다.
  Revision만 먼저 current로 보이게 하거나 Run을 다른 Revision과 조합하지 않는다.
- 사용자는 특정 completed Revision/Run을 pin해 조회할 수 있다. 화면 계약에는 `CURRENT`, `HISTORICAL`,
  `REPROCESSING` label과 source/definition/config/created time을 제공할 데이터가 있어야 한다.
- canonical result hash가 callback 선언값, Core 재계산값 또는 같은 idempotency key의 기존 성공 hash와
  다르면 publish하지 않고 `RESULT_HASH_MISMATCH`로 실패시킨다.

### 12.2 Historical Review

보관·접근 가능한 각 결과는 당시 계산된 source Revision, 모든 definition VersionSet, canonical
`AnalysisConfig`와 hash, reprocessing reason/trigger, 생성 시점, parent result와 `outcomeChanged`를 표시할 수
있어야 한다. old implementation이 `UNAVAILABLE`이어도 payload와 metadata 조회 상태를 구분한다. 과거 결과를
최신 정의로 계산된 것처럼 표시하지 않는다.

### 12.3 Difference summary

```text
ReprocessingDifferenceSummary
├── sourceRevisionId
├── targetRevisionId
├── sourceAnalysisRunId?
├── targetAnalysisRunId?
├── canonicalRecordCountDelta
├── episodeCountDelta
├── eligibleCountDelta
├── excludedCountDelta
├── exclusionReasonChanges
├── metricChanges
├── evidenceChanges
├── sourceVersionSet
├── targetVersionSet
└── outcomeChanged
```

이 summary는 재처리 전후 결과 차이를 기술할 뿐 원인을 자동 단정하지 않는다. 서로 다른 Metric definition의
값은 `metricChanges`에 old/new version과 각각의 값을 병렬로 둘 수 있지만 기간 trend point로 연결하지 않는다.
장기 저장의 필수 계약은 summary와 양쪽 immutable result reference다. 전체 generic payload diff 저장은
필수가 아니며 운영/제품 후속 결정이다.

## 13. Trend Comparability

두 point는 다음 `TrendComparisonKey`가 모두 같을 때만 같은 기간 trend에 포함한다.

```text
metricDefinitionVersion
trendConfigHash                      # canonical AnalysisConfig에서 analysisPeriod만 제외
outcomeBasis
comparisonDefinition
reviewTimezone
timezoneDatabaseVersion
requiredCapabilitySet
reviewUnitSchemaVersion
```

`analysisConfigHash` 비교에서는 series가 의도적으로 바꾸는 `analysisPeriod`만 제외한
`trendConfigHash`를 별도로 canonicalize한다. 다른 값이 하나라도 다르면 `NOT_COMPARABLE_VERSION`이며 가장
가까운 version이나 config로 연결하지 않는다. 최신 VersionSet으로 모든 과거 기간을 각각 다시 계산해 모두
완료한 경우에만 새 comparable series를 publish한다. 일부 기간만 성공한 series는 complete trend로 노출하지
않는다.

## 14. Failure Taxonomy

Normalization 결과의 `resultSchemaVersion`과 `resultHashSpecificationVersion`은 Compute algorithm/
implementation version 및 입력 `hashSpecificationVersion`과 별개다. Core는 정확히 지원하는
schema/spec 조합만 발행하고 LedgerRevision provenance에 두 version, counts, section digests,
manifestHash와 resultHash를 보존한다. 기존 terminal/revision을 새 규칙으로 재해석하거나
published hash를 덮어쓰지 않는다. 규칙 변경은 새 spec/V2 vector와 새 LedgerRevision을 요구한다.
정본은 [`TRADING_NORMALIZATION_RESULT_INTEGRITY.md`](compute-protocol/TRADING_NORMALIZATION_RESULT_INTEGRITY.md)다.

V1 공개 reconciliation manifest의 required `counts`는 수신 `ReconciliationManifestPayload`에서
`manifestHash`만 제외한 hash 입력에 포함된다. 필수 필드 목록의 누락을 정정한 것이며 V1 의미,
hash 알고리즘과 `TRADING_NORMALIZATION_RESULT_HASH_V1`은 변경되지 않는다. 기존 fixed vector,
terminal result 및 LedgerRevision을 새 규칙으로 재계산하거나 재처리하지 않는다. `counts`를
hash 입력에서 제외하려는 방식은 V1이 아니며, 도입하려면 새 hash specification version과
별도 vector가 필요하다. Manifest hash 일치와 staging 실제 count 일치는 각각 검증한다.

Import normalization의 logical input은 한 Book, MVP 한 source ImportSession, role별 artifact ID/SHA-256,
source/review timezone, product/mode 및 exact target VersionSet의 `inputSetHash`다(ADR-065). 기존 Revision은
새 Import에 누적되지 않는다. retry attempt, grant locator/expiry와 Compute dispatch ID는 inputSetHash에서
제외한다. 서로 다른 source import set의 Revision을 합치는 Dataset composition은 이 정책의 범위 밖이다.
`NormalizationInputIdentity`의 정확한 구조와 RFC 8785 V1 bytes는
`TRADING_NORMALIZATION_IDENTITY.md`를 따른다. `retryPolicyVersion`과 deletion generation은
실행/삭제 gate에 pin하지만 `inputSetHash`에서 제외한다. Compute의 사후 dialect/terms/
output manifest hash도 입력 identity에 합치지 않는다.

`REJECTED`의 required nullable `qualitySummary`는 공개 상태 표현만 명확히 한다. 미완료 report의
`null`을 0으로 대체하지 않으며, 기존 LedgerRevision·resultHash·inputSetHash·section digest·
manifestHash·고정 vector·hash specification version·성공 payload schema는 변경하지 않는다.
기존 LedgerRevision 재처리는 필요하지 않다.

| Import failure | 발생 조건 | 공개 Session / userAction | retry |
|---|---|---|---|
| `ARTIFACT_REFERENCE_EXPIRED` | signed grant가 staging 전에 만료 | 자동 retry 중 `VALIDATING` / `WAIT_FOR_RECOVERY` | 새 grant, 같은 logical input |
| `SOURCE_ARTIFACT_EXPIRED` | Core raw TTL 만료 | `PROCESSING_FAILED` / `REUPLOAD_REQUIRED` | 같은 Session 재시도 불가 |
| `SOURCE_CONTENT_LENGTH_MISMATCH` | 받은 bytes 길이 불일치 | publication 금지 / `WAIT_FOR_RECOVERY` | 원인 조사 후 새 attempt |
| `SOURCE_CONTENT_HASH_MISMATCH` | 받은 bytes SHA-256 불일치 | publication 금지 / `WAIT_FOR_RECOVERY` | 원인 조사 후 새 attempt |
| `INPUT_SET_HASH_MISMATCH` | Compute 재계산 `inputSetHash`와 Core `expectedInputSetHash` 불일치 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 동일 요청 자동 retry 금지; 계약 정합성 복구 후 새 Run |
| `INPUT_HASH_SPECIFICATION_UNSUPPORTED` | Compute가 요청 hash 규격을 지원하지 않음 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 배포 호환성 복구 후 새 Run |
| `RESULT_TRANSPORT_HASH_MISMATCH` | exact response bytes SHA-256과 descriptor 불일치; 동일 payloadId 한 번 재조회 후 확정 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 원인 조사 후 새 Run |
| `RESULT_COUNT_MISMATCH` | declared/수신 unique/staging/section itemCount 불일치 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 원인 조사 후 새 Run |
| `RESULT_SECTION_HASH_MISMATCH` | staging의 공개 section hash 불일치 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 원인 조사 후 새 Run |
| `RECONCILIATION_MANIFEST_HASH_MISMATCH` | 공개 manifest 재계산 hash 불일치 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 원인 조사 후 새 Run |
| `RESULT_HASH_MISMATCH` | 공개 digest manifest 재계산 hash 불일치 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 원인 조사 후 새 Run |
| `RESULT_SCHEMA_UNSUPPORTED` | Core 미지원 결과 schema/hash specification | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 호환 배포 후 새 Run |
| `RESULT_VERSION_PIN_MISMATCH` | terminal descriptor/payload/digest 쌍이 Run 또는 Job pin과 다름 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 원인 조사 후 새 Run; 발행·PERSISTED ACK 금지 |
| `EVIDENCE_REFERENCE_INVALID` | Evidence→record/unit/artifact/source row 참조 부재 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 원인 조사 후 새 Run |
| `RESULT_ITEM_CONFLICT` | 동일 result item identity에 다른 공개 payload | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 원인 조사 후 새 Run |
| `RESULT_PAYLOAD_LIMIT_EXCEEDED` | Compute의 실제 serialized V1 bytes가 effective maximum 초과 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 같은 policy 자동 재시도 금지; limit 호환 배포 또는 V2 후 새 Run |
| `RESULT_PAYLOAD_LENGTH_MISMATCH` | descriptor 및 존재하는 Content-Length와 actual bytes 불일치 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 동일 resource 최대 1회 전체 재조회 후 실패 |
| `RESULT_CONTENT_ENCODING_UNSUPPORTED` | V1에서 identity 외 Content-Encoding | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 동일 응답 재시도 금지; 계약/배포 수정 후 새 Run |
| `RESULT_PAYLOAD_STREAM_ABORTED` | EOF 전 network/source stream 중단 | budget 내 `VALIDATING`, 소진 후 `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 동일 resource 전체 재조회; 부분 재개 없음 |
| `RESULT_PAYLOAD_PARSE_FAILED` | length/hash 확인 후 공개 V1 JSON을 제한된 streaming parser로 해석 불가 | `PROCESSING_FAILED` / `WAIT_FOR_RECOVERY` | 동일 bytes 재시도 금지; 계약/producer 수정 후 새 Run |
| `ARTIFACT_IDENTITY_CONFLICT` | 같은 artifact ID에 다른 SHA-256 | `409`, 기존 Session 불변 / `WAIT_FOR_RECOVERY` | 동일 identity로 재시도 금지 |
| `TEMPORARY_DEPENDENCY_FAILURE` | Compute/network/storage 일시 장애 | budget 내 `VALIDATING`, 소진 후 `PROCESSING_FAILED` / `RETRY` | active raw에서 명시적 retry |

위 입력·source·결과 무결성 실패는 CSV/지원 정책 거부가 아니므로
Session을 `REJECTED`로 만들지 않는다. 최종 공개 failure는 `retryable=false`와
`userAction=WAIT_FOR_RECOVERY`를 사용한다. Stream 중단의 내부 자동 재조회 중에는
Session `VALIDATING`을 유지한다. 표의 "새 Run"·"새 attempt"는 공개 재시도 요청이
아니라 운영 복구를 가리키며 그 절차는 별도 결정이다([ADR-110](import/TRADING_REVIEW_IMPORT_RETRY_POLICY.md)). 개별 처리 경계는 다음과 같다.

| Failure | Compute terminal outcome | Core 저장·ACK/cleanup | 운영 audit와 공개 경계 |
|---|---|---|---|
| `INPUT_SET_HASH_MISMATCH` | job `FAILED`, 성공 payload 없음 | safe code·Run/Session 실패만 저장; Revision 없음, ACK 없음; Compute runtime TTL cleanup | 규격/양쪽 계산 구현 조사. opaque Run ID·hash prefix 최대 12자만; identity JSON/원본 값 금지 |
| `INPUT_HASH_SPECIFICATION_UNSUPPORTED` | job `FAILED`, 성공 payload 없음 | safe code·Run/Session 실패만 저장; Revision 없음, ACK 없음; runtime TTL cleanup | 지원 규격 버전 ID만; 요청 본문/URL 금지 |
| `SOURCE_CONTENT_HASH_MISMATCH` | 다운로드 검증 뒤 job `FAILED`, normalization 시작 금지 | safe code·Run/Session 실패만 저장; Revision 없음, ACK 없음; staging 즉시 cleanup | 원본 보관/전송 조사. role과 hash prefix 최대 12자만; bytes·locator·filename 금지 |
| 결과 무결성 code (위 8개) | Compute 자체 검증에서 발견하면 `FAILED`; Core가 완료 payload 검증에서 발견하면 Compute는 `COMPLETED`, Core Run은 `TERMINAL_FAILURE` | staging 폐기, Revision/latest 불변, `PERSISTED` ACK 금지; Compute payload는 TTL cleanup. 삭제 generation만 stale이면 `DISCARDED_STALE` 별도 규칙 | section/code, hash prefix 최대 12자와 opaque Run ID만; records/거래값/URL 금지. `RESULT_TRANSPORT_HASH_MISMATCH`만 동일 resource 한 번 재조회 가능 |

ADR-067 전송 failure는 다음과 같다. 공개 `retryable`은 동일 HTTP resource의 내부 재조회 가능 여부가 아니라 현재 Session에 대한 사용자 retry command 가능 여부다. 자동 재조회 중에는 Session `VALIDATING`; terminal 실패 뒤 공개 `retryable=false`, `userAction=WAIT_FOR_RECOVERY`, Run `TERMINAL_FAILURE`이며 `REJECTED`는 아니다. 자동 재조회 최대 횟수는 최초 다운로드를 포함한 pinned RetryPolicy `maxAttempts`와 `maxElapsedTime`, payload expiry 중 먼저 도달하는 한도이며 hash/length mismatch는 그 안에서도 같은 `payloadId` **최대 1회**만 추가 재조회한다. 단일 download 내부 byte count 초과는 재조회하지 않는다. 삭제 generation이 먼저 바뀌면 failure가 아니라 `DISCARDED_STALE`/삭제 정책이 우선한다.

| code | 발생 측 / Compute terminal | 자동 재조회 | Core 저장·ACK/cleanup | 공개 message | 운영 audit |
|---|---|---|---|---|---|
| `RESULT_PAYLOAD_LIMIT_EXCEEDED` | Compute finalization / `FAILED`, payload 없음 | 없음 | Revision 없음, ACK 없음, Compute runtime TTL | 결과 크기 제한으로 처리를 완료할 수 없습니다. | policy version, 적용 상한, code, opaque Run ID |
| `RESULT_PAYLOAD_LENGTH_MISMATCH` | Core receive / Compute `COMPLETED` | 같은 resource 최대 1회 | spool/staging 삭제, PERSISTED 금지, Compute TTL | 결과 전송 길이를 확인할 수 없습니다. | 선언/실제 byte 수, code, opaque Run ID |
| `RESULT_TRANSPORT_HASH_MISMATCH` | Core receive / Compute `COMPLETED` | 같은 resource 최대 1회 | spool/staging 삭제, PERSISTED 금지, Compute TTL | 결과 전송을 확인할 수 없습니다. | hash prefix 최대 12자, code, opaque Run ID |
| `RESULT_CONTENT_ENCODING_UNSUPPORTED` | Core receive / Compute `COMPLETED` | 없음 | spool/staging 삭제, PERSISTED 금지, Compute TTL | 결과 전송 형식을 처리할 수 없습니다. | encoding 이름, code, opaque Run ID |
| `RESULT_PAYLOAD_STREAM_ABORTED` | Core receive / Compute `COMPLETED` | RetryPolicy budget 내 전체 resource 재조회 | spool 삭제, 부분 staging 없음; 소진 시 PERSISTED 금지, Compute TTL | 결과 전송이 중단되었습니다. | code, attempt 수, opaque Run ID |
| `RESULT_PAYLOAD_PARSE_FAILED` | Core parse / Compute `COMPLETED` | 없음 | spool/staging 삭제, PERSISTED 금지, Compute TTL | 결과 형식을 확인할 수 없습니다. | parser stage/code, opaque Run ID |

Core가 descriptor/actual bytes의 advertised maximum 초과를 발견하면 `RESULT_PAYLOAD_LIMIT_EXCEEDED`로 차단하되 Compute가 이미 `COMPLETED`라면 운영상 producer 계약 위반으로 별도 기록한다. Local spool quota/timeout 장애는 이 code로 오분류하지 않고 `TEMPORARY_DEPENDENCY_FAILURE`의 budget을 적용한다. 모든 log/metric/error에서 거래값, raw row, UID, symbol, filename, spool path, signed locator와 credential을 제외한다. 파싱 실패의 원본 token이나 exception 문자열을 그대로 출력하지 않는다.

위 failure 모두 공개에는 safe `code`, `retryable=false`, `userAction=WAIT_FOR_RECOVERY`,
`occurredAt`만 기록하고 원본 행·UID·symbol·거래값·signed URL·credential은 로그에도 쓰지
않는다. normalization `RESULT_HASH_MISMATCH`는 **전체 공개 digest manifest** 불일치에만 사용한다. terminal의 input identity나
VersionSet 불일치는 `INPUT_SET_HASH_MISMATCH` 또는 `VERSION_INCOMPATIBLE`로 분류하고
stale attempt/generation은 `OBSOLETE`/`STALE_RESULT_AFTER_DELETION` 경계를 따른다.

`RetryPolicy`는 `policyVersion`, `maxAttempts`, `maxElapsedTime`, `initialDelay`, `maxDelay`, `jitter`를
admission에 pin한 설정이다. 값은 배포별 설정이며 fingerprint에 정책 version을 기록하되 계산 결과 hash에는
attempt timing을 넣지 않는다. 공개 `retryable=true`는 현재 raw/generation으로 retry command가 가능한
경우에만 준다. grant 만료는 raw 만료와 구분한다.

`maxAttempts`는 최초 execution을 포함한 양의 정수다. `maxElapsedTime`, `initialDelay`, `maxDelay`는
양의 ISO 8601 duration이며 elapsed budget은 최초 validation admission부터 계산한다. 다음 대기 상한은
`min(maxDelay, initialDelay × 2^(이미 실패한 attempt 수 − 1))`이고 `jitter`는 versioned policy의
`NONE | FULL_JITTER` 선택이다. `FULL_JITTER`는 0부터 해당 상한까지 균등 분포의 대기를 선택한다.
attempt 수 또는 elapsed budget 중 먼저 소진된 쪽에서 자동 재시도를 멈춘다. 무작위 대기는 실행 일정에만
영향을 주며 normalization inputSetHash/결과 hash에는 포함하지 않는다. 정책의 실제 수치와 jitter 선택은
운영 설정으로 배포 전에 version과 함께 pin한다.

| Failure | 발생 조건 | 사용자 의미 | retry | 기존 결과 영향 | 새 Revision/Run | alert | audit / masking |
|---|---|---|---|---|---|---|---|
| `VERSION_UNAVAILABLE` | 필요한 implementation/terms/reader 없음 | 선택 버전으로 재실행 불가 | version 복구/target 변경 시 | 없음 | 없음 | 반복/ACTIVE 오표시 시 | version ID만, payload 금지 |
| `VERSION_INCOMPATIBLE` | registry에 조합 없음 | 입력과 선택 버전이 호환되지 않음 | target/input 변경 시 | 없음 | 없음 | migration batch면 | source/target IDs |
| `REPROCESSING_SOURCE_UNAVAILABLE` | 필요한 raw/canonical/result 없음 | 필요한 원본 또는 계산 입력이 없음 | 재업로드 가능 시 | 없음 | 없음 | 아니오 | availability만 |
| `REPROCESSING_NOT_SUPPORTED` | type/product 조합 미정의 | 해당 재처리 방식 미지원 | 지원 추가 전 불가 | 없음 | 없음 | 아니오 | bounded type/version |
| `CANONICAL_SCHEMA_INCOMPATIBLE` | target reconstruction이 schema 미지원 | 보존 기록 형식이 새 복원과 맞지 않음 | migration/raw가 있으면 | 없음 | 없음 | batch면 | schema IDs |
| `INSTRUMENT_TERMS_UNAVAILABLE` | target terms를 고정할 수 없음 | 상품 계약 근거 부족 | terms 등록 시 | 없음 | 없음 | 예 | instrument는 safe synthetic/opaque ID |
| `TARGET_VERSION_RETIRED` | target이 READ_ONLY/retired | 신규 실행할 수 없는 버전 | ACTIVE target 선택 | 없음 | 없음 | stale client 반복 시 | version ID |
| `REPROCESSING_CONFLICT` | active duplicate 불일치, stale attempt, publication 경쟁 | 다른 재처리와 충돌 | 상태 확인 후 가능 | 없음 | publish 없음 | 반복 시 | opaque run/attempt |
| `REPROCESSING_CANCELLED` | 사용자/삭제/migration plan 취소 | 결과가 게시되지 않음 | 삭제가 아니면 새 요청 | 없음 | publish 없음 | 아니오 | actor/reason code |
| 결과 무결성 code (위 8개) | transport/count/section/manifest/overall/schema/evidence/item conflict | 결과 검증 실패, 게시 안 됨 | 원인 조사 뒤 | 없음 | publish 없음 | 즉시 | section/code/hash prefix 최대 12자, 값 금지 |
| `STALE_RESULT_AFTER_DELETION` | 낮은 deletion generation callback | 삭제 뒤 결과를 저장하지 않음 | 금지 | 삭제 정책 따름 | 없음 | rate threshold | run/generation만 |
| `LINEAGE_INCONSISTENT` | parent/owner/Book/version/provenance 불일치 또는 cycle | 결과 연결을 검증하지 못함 | 입력 수정 뒤 | 없음 | publish 없음 | 즉시 | opaque IDs/version만 |
| `NOT_COMPARABLE_VERSION` | `TrendComparisonKey` 불일치 | 같은 추세로 비교할 수 없음 | 동일 VersionSet/config로 전 기간 재계산 시 | 없음 | 없음 | 아니오 | version/config hash만 |

모든 failure message/log는 `TRADING_DATA_LIFECYCLE.md`의 allowlist를 따른다. raw row, UID, filename, Symbol,
거래 시각·수량·가격·fee·PnL을 넣지 않는다.

## 15. Lifecycle Interaction

- `now < rawExpiresAt`이고 artifact가 `ACTIVE`이며 deletion generation이 일치할 때만 reparse를 admit한다.
- raw 삭제/TTL과 reparse가 경쟁하면 TTL을 연장하지 않고 cancel/discard한다.
- deletion pending인 Revision/Book/Account에는 신규 reprocessing을 admit하지 않는다.
- reprocessing 중 삭제 요청은 tombstone/generation을 먼저 commit하고 run을 취소한다. 늦은 결과는 저장하지
  않는다.
- 삭제 완료 뒤 callback과 backup에서 돌아온 오래된 job은 `STALE_RESULT_AFTER_DELETION`으로 discard한다.
- restore는 deletion ledger replay와 삭제 scope 0건 검증 뒤에만 job admission을 연다.
- retention policy 변경은 기존 raw TTL을 소급 연장하지 않는다. masking/access/deletion 강화는 ADR-061대로
  즉시 적용할 수 있다.
- `SourceEvidenceSnapshot`만 남은 상태는 Adapter reparse 불가이고 canonical이 남은 경우에만 reconstruction/
  analytics가 가능하다.
- deleted Member/Account/Book은 migration target에서 제외하며 삭제 artifact를 재처리 때문에 복원하지 않는다.

## 16. Deterministic Hash Contract

```text
CanonicalSourceSet
+ InstrumentTerms
+ TargetVersionSet
+ AnalysisConfig
= CanonicalResultHash
```

단계별로 `LedgerContentHash`, `ReconciliationManifestHash`, `AnalysisResultHash`를 만들고 최종 result가 해당
execution input hash를 참조한다. 이 hash는 ADR-065 `inputSetHash`와 별개다. 아래 result
canonical serialization은 ADR-059/060을 재사용하며 `inputSetHash`는 RFC 8785 V1을 따른다.

- UTF-8 canonical JSON, object key Unicode code point 순, semantic array ordering, whitespace 없음.
- Decimal은 `{"unscaled":"...","scale":n}`, rational은 기약분수/양수 denominator, timestamp는 UTC RFC
  3339 microsecond 6자리다.
- timezone 변환에는 pinned timezone database version을 사용한다.
- runtime/random DB ID, request/reprocessing ID, `createdAt`/`generatedAt`, worker, storage path, retry attempt,
  UI rounding은 hash에서 제외한다. 결정론적 episode/evidence identity는 포함한다.
- `implementationDigest`와 모든 의미 version/config hash는 입력에 포함한다.
- Compute completion 시 자체 검증하고, Core publication 시 선언된 input/result hash와 기존 성공 hash를 다시
  검증한다. 같은 결정 입력에서 다르면 `RESULT_HASH_MISMATCH`; 결과를 publish하거나 latest로 지정하지 않는다.

## 17. Invariants

`DOMAIN.md`의 `TR-I25`~`TR-I38`이 요약 정본이다. 구현과 fixture는 최소 다음을 강제한다.

1. 기존 Revision/Result를 수정하지 않는다.
2. 재처리는 새 Revision 또는 Run을 만든다.
3. 같은 idempotency key의 성공 결과를 중복 생성하지 않는다.
4. 실패한 재처리는 기존 정상 결과와 latest를 변경하지 않는다.
5. raw가 없으면 Adapter reparse를 성공시키지 않는다.
6. incompatible version을 대체하거나 자동 변환하지 않는다.
7. 삭제 요청 이후 새 재처리를 시작하지 않는다.
8. 삭제 뒤 늦은 결과를 저장하지 않는다.
9. 결과에서 source/target VersionSet과 lineage를 확인할 수 있다.
10. 서로 다른 Metric definition/config 결과를 자동 trend로 연결하지 않는다.
11. 같은 input/version/config는 같은 canonical result hash를 만든다.
12. implementation unavailable과 existing result readable을 별도 상태로 표현한다.
13. 재업로드 lineage 연결 전에 owner/Book/source identity를 검증한다.
14. latest pointer는 fully validated `COMPLETED` result에만 바꾼다.

## 18. Scenario Expected Results

아래 `생성`은 publication 전 staging 산출물을 포함하지 않고 최종적으로 보존되는 Aggregate를 뜻한다.

| # / 상황 | source state / availability | source → target | command / trigger | 생성 | idempotency | lineage | 기존 결과 | terminal / 조회 | failure |
|---|---|---|---|---|---|---|---|---|---|
| 1 Adapter bug fix | accepted / RAW_AND_CANONICAL | adapter v1→v2 | REPARSE_SOURCE / BUG_FIX | Revision v2, 요청 시 Run | 새 key, 반복은 reuse | import+v1→v2 | 보존 | COMPLETED, old/new 표시 | — |
| 2 Raw TTL 후 reparse | accepted / CANONICAL_ONLY | adapter v1→v2 | REPARSE_SOURCE / USER_REQUESTED | 없음 | failed run 재사용/새 retry edge | source v1 기록 | 무변경 | FAILED, 재업로드 안내 | REPROCESSING_SOURCE_UNAVAILABLE |
| 3 canonical reconstruction upgrade | accepted / CANONICAL_ONLY | recon v1→v2 | RERUN_RECONSTRUCTION | Revision v2, optional Run | 새 key | v1→v2 | 보존 | COMPLETED | — |
| 4 incompatible canonical | accepted / CANONICAL_ONLY | schema v1→recon v3 | RERUN_RECONSTRUCTION | 없음 | failed | v1 source 기록 | 무변경 | FAILED | CANONICAL_SCHEMA_INCOMPATIBLE |
| 5 instrument terms 변경 | accepted / CANONICAL_ONLY | terms v1→v2 | REBUILD_LEDGER | Revision v2, optional Run | 새 key | v1→v2 | 보존 | COMPLETED | — |
| 6 Metric v1→v2 | completed / CANONICAL_ONLY | metric v1→v2 | RERUN_ANALYTICS | AnalysisRun v2 | 반복 reuse | same Revision, run v1→v2 | 보존 | COMPLETED, diff 가능 | — |
| 7 Finding만 변경 | completed / RESULT_ONLY 또는 CANONICAL_ONLY | finding v1→v2 | REEVALUATE_FINDINGS | compatible면 Run v2 | 반복 reuse | run v1→v2 | 보존 | COMPLETED | — |
| 8 AnalysisConfig 변경 | completed / CANONICAL_ONLY | config h1→h2 | RERUN_ANALYTICS | Run h2 | 새 key | same Revision, old run parent | 보존 | COMPLETED, trend 분리 | — |
| 9 동일 요청 중복 | running/completed | 동일 | 같은 command | 기존 run/result | 같은 key 반환 | 동일 | 무변경 | 기존 status | — |
| 10 실패 후 retry | failed, source retained | 동일 | retry | 새 retry run, 성공 시 target | 같은 key/attempt 증가 | retryOf 연결 | 무변경 | FAILED 후 COMPLETED 가능 | 원 failure 보존 |
| 11 target unavailable | retained | active source→unavailable target | any | 없음 | failed | source 기록 | 무변경 | FAILED | VERSION_UNAVAILABLE |
| 12 old version read-only | result retained | READ_ONLY target | replay request | 없음 | failed | old result 유지 | 보존 | 기존 조회 가능 | TARGET_VERSION_RETIRED |
| 13 old implementation unavailable | result retained / RESULT_ONLY | old→old replay | replay | 없음 | failed | metadata 유지 | 보존 | 기존 조회 가능, replay 불가 | VERSION_UNAVAILABLE |
| 14 재처리 중 삭제 | RUNNING / any | fixed target | deletion | target publish 없음 | active attempt cancel | deletion audit | lifecycle purge | CANCELLED/삭제 조회만 | REPROCESSING_CANCELLED |
| 15 삭제 후 늦은 callback | tombstoned / DELETED | fixed target | callback | 없음 | callback 종료 | generation audit | 없음/삭제됨 | discard | STALE_RESULT_AFTER_DELETION |
| 16 hash mismatch | running / canonical | same inputs | completion | publish 없음 | key 실패 | attempted edge audit | 무변경 | FAILED | RESULT_HASH_MISMATCH |
| 17 system batch migration | selected active scopes | pinned batch target | SYSTEM_MIGRATION | 대상별 새 Revision/Run | scope별 key | plan+parents | 보존 | 대상별 terminal, 부분 batch를 한 결과로 위장 금지 | 대상별 code |
| 18 최신 version 사용자 요청 | completed / canonical | old→ACTIVE latest-resolved ID | USER_REQUESTED | 영향별 Revision/Run | resolved target key | old→new | 보존 | COMPLETED 후 선택적 current | — |
| 19 과거와 최신 비교 | two completed results | old↔new | difference query | DifferenceSummary | 계산 입력 hash | 양쪽 참조 | 무변경 | old/new 병렬 표시 | — |
| 20 다른 version 월별 trend | completed points | metric v1/v2 | trend query | series 없음 | 해당 없음 | 각 result 유지 | 무변경 | NOT_COMPARABLE 표시 | NOT_COMPARABLE_VERSION |
| 21 raw 재업로드 연결 | old raw absent, new session raw active | source identity 검증 | REPARSE_SOURCE | 새 Import/Revision | 새 content key | ownership+reupload+parent edge | 보존 | 검증 성공 시 COMPLETED | 불일치면 LINEAGE_INCONSISTENT |
| 22 완료 전 latest 변경 | RUNNING | any | pointer update 시도 | 없음 | active run 유지 | 없음 | current 유지 | 거절 | REPROCESSING_CONFLICT |
| 23 기존 정상, 새 결과 실패 | completed old / source retained | old→new | any | 실패 run만 | failed key | attempt 기록 | old/current 유지 | FAILED, old 조회 정상 | 원 failure |
| 24 같은 입력 반복 실행 | completed | identical versions/config | repeated command | 새 result 없음 | 성공 reuse | 기존 lineage 반환 | 무변경 | 같은 hash/result | hash 다르면 RESULT_HASH_MISMATCH |

## 19. 결정 분류와 Review Answers

### 확정된 도메인 계약

Version taxonomy/identifier, compatibility fail-fast, 영향별 새 Revision/Run, Aggregate와 상태, input availability,
idempotency, DAG lineage, publication, historical view, trend comparability, failure/lifecycle 우선순위와 hash 계약은
확정값이다.

### 운영 configuration

retry 횟수/backoff, 동시 실행·rate limit·capacity, notification channel, batch 크기와 alert threshold는 운영
설정이다. 상태 의미, 삭제 우선순위, immutable 결과, compatibility와 hash 판정을 바꿀 수 없다.

### Migration plan 필요

system-wide bug/security/correctness fix, canonical schema migration, deprecated version retirement와 대규모
재계산은 대상·동의/고지·용량·실패 처리·publication을 적은 승인 plan이 필요하다.

### 후속 구현 결정

persistence/OpenAPI shape, queue, worker lease, registry 배포 방식, generic full diff 보관, UI와 과금은 후속이다.

Review 질문의 답은 다음과 같다. Adapter 변경은 자동 reparse하지 않고 raw가 있을 때 명시적으로 새 Revision을
만든다. raw가 없으면 compatible canonical로 reconstruction/analytics만 가능하다. reconstruction은 manifest,
episode와 capability를 바꾸므로 새 Revision이고 Metric 변경은 기존 compatible Revision으로 새 Run이다. 기존
결과는 lifecycle 삭제 전까지 조회할 수 있지만 old implementation 부재 시 replay는 불가하다. 중복 요청은
idempotency key로 기존 run/result를 반환한다. 새 결과 실패 시 기존 Review/latest는 유지되고 latest는 완전한
`COMPLETED` publication 뒤에만 바뀐다. 결과 차이는 VersionSet, lineage와 DifferenceSummary로 추적한다. 다른
Metric/config는 trend 비교 불가다. 삭제가 항상 우선하며 재업로드 연결은 ownership/source identity 검증이
필수다. 같은 결정 입력의 hash 불일치는 `RESULT_HASH_MISMATCH`로 publish를 차단한다.
