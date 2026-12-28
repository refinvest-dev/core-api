# 거래의 근거 조회 정책

**ADR-108 채택(2026-12-27).** 거래(ReviewUnit) 하나가 원본 CSV의 어느 행에서 나왔는지 읽는 `getReviewUnitEvidence`를 정한다.
[ADR-106](TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md#다음-차수)이 다음 차수로 미룬 조회다. 이전에 [공개 OpenAPI](../../../openapi/core-api.yaml)에 있던
응답 schema는 채택한 적이 없고 구현도 소비자도 없어, 새 version을 만들지 않고 같은 경로에서 교체한다.
계산 정의와 결과의 wire·hash·vector는 바꾸지 않는다. 구현과 활성화는 후속이다.

## 결정

거래 하나의 근거를 Metric과 상관없이 **할당(allocation) 단위로 나눠 읽는다.** Metric별 역할과 할당 밖 근거는 응답 상단에 싣는다.

한 거래의 근거는 어느 Metric의 어느 역할로 보든 같으므로 요청에 `metricId`를 받지 않는다. 이 전제는 [아래](#결과-무결성에-더하는-규칙)에서 계약으로 정한다.

| 공개 operation | 공개 경로 | 내부 operation과 경로 | 위임 scope |
|---|---|---|---|
| `getReviewUnitEvidence` | `GET /trading-analysis-runs/{analysisRunId}/review-units/{reviewUnitId}/evidence` | `getOwnerReviewUnitEvidence`<br>`GET /internal/trading-review/v1/analysis-runs/{analysisRunId}/review-units/{reviewUnitId}/evidence` | `trading-review:analysis:review-unit-evidence:read` |

위임, 현재 권위, 소유·삭제·상태 판정, 오류, `no-store`는 [ADR-106](TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md#조회-대상과-상태)의 단건 ReviewUnit 조회와 같다.
Run 결과가 가리키지 않는 ReviewUnit은 `404`다. ReviewUnit 조회의 scope로 근거를 읽을 수 없다.

## 요청과 page

- `page`·`size`만 받는다. 규칙은 [ADR-093](../import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)과 같다(기본 `0`/`20`, 최대 `100`). 범위 밖 page는 빈 `items`와 정확한 `total`이다.
- `size`와 `total`은 **할당 수**를 센다. 할당 하나의 근거를 page 경계에서 나누지 않는다.
- 할당이 없는 거래는 `total` 0과 빈 `items`다. 근거는 `directEvidence`에 있다.
- 상위 확인, 상단 값, `items`, `total`은 한 DB snapshot에서 읽는다.

**순서.** `items`는 `allocationId`의 UTF-16 code unit 오름차순이다. 체결 순서가 아니다. 같은 초의 체결을 계산할 때 쓴 순서는 거래소의 거래 번호로 정해지는데,
그 원문은 발행된 결과에 없어 되살릴 수 없다. 화면은 각 item의 `occurredAt`과 `action`을 보이고, 이 목록을 체결 순서라고 표현하지 않는다.

## 응답

| 위치 | 내용 |
|---|---|
| 상단 | `analysisRunId`, `reviewUnitId`, `ledgerRevisionId`, `evidenceSchemaVersion`, `page`, `size`, `total` |
| `memberships[]` | 이 거래의 `metricId`, `role`, `exclusionReason` 전부. `membershipId` 오름차순 |
| `directEvidence[]` | 할당에 속하지 않는 record와 그 원본 행. 없으면 빈 배열, 있으면 하나 |
| `items[]` | `allocationId`, `allocation`, `records[]`, `sourceEvidence[]` |

- 상단 값, `memberships`, `directEvidence`는 모든 page에서 같다.
- `records`는 정확히 3개이고 `EXECUTION`, `FEE`, `VENUE_REPORTED_PNL` 순서다.
- `sourceEvidence`는 그 record들이 가리키는 원본 행을 중복 없이 담고 `id`의 UTF-16 code unit 오름차순이다. record는 `sourceEvidenceSnapshotId`로 가리킨다.
- `allocation`은 발행된 할당의 값 그대로다. 비어 있는 값을 다른 값으로 채우지 않는다.
- `evidenceSchemaVersion`은 분석한 Revision의 재구성 VersionSet에 고정한 값이다.
- `evidenceHash`는 없앤다. 분석 결과 전체의 `EVIDENCE_MEMBERSHIPS` section hash라 이 응답을 검증할 수 없고, Review 응답에 이미 있다.
- item마다 있던 `membershipRole`과 `exclusionReason`은 `memberships`로 옮긴다. 한 거래의 역할은 여럿일 수 있어 하나만 적으면 나머지를 잃는다.

**저장과 어긋날 때.** 있어야 할 record나 원본 행이 저장에 없거나, 할당의 record가 위 세 종류와 다르면 건너뛰지 않고 `500 INTERNAL_ERROR`다.

**응답 크기.** 중계 한도는 다른 결과 조회와 같은 2 MiB다. 넘으면 자르지 않고 실패한다. 합성 입력으로 계산한 크기는 할당 2개인 거래가 약 8 KB,
할당 100개를 담은 page가 약 241 KB다.

## 원본 파일의 상태

| 상황 | `rawAvailability` | `rawReparseAvailable` |
|---|---|---|
| 보관 중이고 기한 전 | `AVAILABLE` | `true` |
| 기한이 지났거나 삭제가 진행 중 | `AVAILABLE` | `false` |
| 원본 삭제를 마침 | `DELETED` | `false` |

`rawReparseAvailable`은 ImportSession 조회의 artifact와 같은 규칙이다. 원본만 지운 뒤에도 근거는 계속 읽으며
`evidenceKind`는 `RETAINED_SNAPSHOT`이다. 원본 행 전체, 파일 이름, 다운로드 주소, UID와 원문 번호는 보내지 않는다.

## 가린 거래·주문 번호의 형식

공개 계약은 `tid_…`/`oid_…`였지만 실제로 저장되는 별칭은 `tra_…`/`ord_…`다. 이 값을 공개하는 조회가 없어 드러나지 않았다.
**계약을 실제 값에 맞춘다.** 앞부분만 달라지고 별칭을 만드는 방법(owner와 artifact로 범위를 나눈 HMAC)은 같다.

Compute를 계약에 맞추면 정규화 결과의 hash와 구현 digest가 바뀌고 이미 발행된 snapshot은 여전히 계약을 어긴다. 응답에서만 앞부분을 바꾸면 저장한 근거와
보여 준 근거가 달라진다. 그래서 둘 다 택하지 않았다.

## 결과 무결성에 더하는 규칙

이 조회의 전제이며, Go가 발행 전에 검사한다. 어기면 `EVIDENCE_REFERENCE_INVALID`이고 발행하지 않는다.

- **분석 결과 V2:** 각 membership의 할당·record·원본 행 목록은 그 ReviewUnit의 근거 전체와 같다([결과 무결성](../compute-protocol/TRADING_ANALYTICS_RESULT_INTEGRITY.md#whole-unit-evidence-adr-108)).
- **정규화 결과 V2:** ReviewUnit의 근거 가운데 할당에 속하지 않는 것은 Position Summary record 하나뿐이거나 없다([결과 무결성](../compute-protocol/TRADING_NORMALIZATION_RESULT_INTEGRITY.md#할당에-속하지-않는-근거-adr-108)).

지금의 Compute는 이미 이렇게 만든다. 결과의 형식, hash, 고정 vector는 바뀌지 않는다. 앞으로 Metric마다 다른 근거를 가리켜야 하면 이 규칙과 조회를 함께 다시 정한다.

## 함께 정한 것

- **membership의 첫 20개 뒤.** 전용 목록 조회를 만들지 않는다. 어떤 역할의 거래가 무엇인지는 `listReviewUnits`의 filter로 읽고, 사유는 이 조회의 `memberships`로 읽는다.
- **`scalarInputs`·`observations`·`relations`.** 근거를 따라가는 데 필요하지 않아 계속 공개하지 않는다.
- **접수를 여는 조건.** 이 조회를 더하지 않는다. 다만 [ROADMAP](../../ROADMAP.md) TR-1의 종료 조건인 원본 행까지의 drill-down에는 필요하다.

## 활성화 조건

route는 기본 비활성이다. 여는 데 필요한 것은 다음과 같다.

- 위 두 무결성 규칙을 발행 전에 검사하는 Go 구현
- Core→Go 경로의 실제 수용: 권위와 삭제의 경합, CSV 행과 응답의 일치, 원본 삭제 뒤의 조회
- 할당이 많은 거래에서 잰 응답 크기와 조회 시간. 아직 DB에서 재지 않았다

## 알려 둘 한계

같은 CSV에 똑같은 체결 행이 두 번 있으면 하나로 합치고 앞선 행 하나만 근거로 남는다. 다른 행의 snapshot은 저장돼 있지만 이 조회에는 나오지 않는다.

## 검토하고 택하지 않은 안

| 안 | 택하지 않은 이유 |
|---|---|
| 이전 공개 schema(record마다 item 하나) | 할당에 속하지 않는 근거를 담을 자리가 없고, 역할을 하나만 적으며, 할당이 page 경계에서 나뉜다 |
| 이전 schema를 할당 단위 page로만 바꾸기 | 나뉘는 문제만 풀린다. 나머지 둘은 그대로다 |
| [ADR-078 초안](drafts/TRADING_REVIEW_ANALYSIS_HTTP_DRAFT.md)의 `metricId` 필수와 두 경로 | Metric마다 같은 근거를 다시 읽는다. 많아야 하나인 할당 밖 근거를 위해 조회와 scope가 하나 더 는다 |
| 거래 전체를 한 번에 보내기 | 할당 약 870개에서 2 MiB를 넘는다. 할당 수에는 상한이 없다 |
| 시각과 행 번호로 정렬 | 같은 초 안에서는 계산에 쓴 순서와 달라 체결 순서로 오해하기 쉽다. 시간순 page가 꼭 필요한 화면이 생기면 표시용 순서로 다시 정한다 |

## 계약 반영

| 대상 | 반영 |
|---|---|
| [공개 OpenAPI](../../../openapi/core-api.yaml) | `getReviewUnitEvidence`의 오류와 `no-store`, 응답 schema 교체, 별칭 pattern |
| [내부 OpenAPI](../../../openapi/drafts/trading-review-analysis-run.yaml) | `getOwnerReviewUnitEvidence` |
| [Member Authority](../../../openapi/drafts/trading-review-member-authority.yaml) | scope 한 개 |
| [API §7](../TRADING_REVIEW_API.md#7-evidence-query), [Data Lifecycle §5.1](../TRADING_DATA_LIFECYCLE.md#51-allowlist와-masking) | 조회 의미, 별칭 |
| 분석·정규화 결과 무결성 문서 | 위 두 규칙 |

## 확인한 범위

비교와 측정은 Go 저장소의 [결정 자료](https://github.com/refinvest-dev/trading-review-api/blob/14ee4ab60b633c20d2704e836035d379c05e385d/docs/design/analysis-worker/review-unit-evidence.md)에 있다.
Context `1a61f8d`, Go `6884e24`, Compute `eb34100`, Core `c6c12f0`을 읽었다. 두 무결성 규칙은 무작위 합성 분석 25개(거래 773건, membership 3,483개)와 고정 vector에서
예외가 없었다. 모든 입력에 대한 증명은 아니다. Go와 Core에는 이 조회와 새 검사가 아직 없다. 정적 검사는 runtime 수용이 아니다.
