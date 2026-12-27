# Analysis 결과 조회 1차 정책

**ADR-106 채택(2026-12-24).** 아래 네 조회에 적용한다. [ADR-102](TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md)가 '2단계'로 남긴
결과 조회 가운데 1차 범위다. 기존 [공개 OpenAPI](../../../openapi/core-api.yaml)의 schema를 직접 고치고 `/trading-review/v2`는 만들지 않는다.
이 공개 operation들은 채택 시점에 구현도 소비자도 없다. 계산 정의, [결과 무결성](../compute-protocol/TRADING_ANALYTICS_RESULT_INTEGRITY.md)의 wire·hash,
ADR-069의 job 규약은 바꾸지 않는다. Go 구현, 실제 수용, 활성화는 후속이다.

2026-12-26에 [ADR-107](TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md#3-pair-조회)이 Metric 응답에서 pair를 떼어 다섯째 조회 `listExposureChangePairs`로 옮기고 응답 한도를 정했다.

filter 없는 ReviewUnit 목록의 [집합](#reviewunit-목록상세)과 [접수를 여는 조건](#활성화-조건)도 이 결정에 포함한다.

| 공개 operation | 공개 경로 | 내부 operation과 경로 | 위임 scope |
|---|---|---|---|
| `getTradingReview` | `GET /trading-analysis-runs/{analysisRunId}/review` | `getOwnerTradingReview`<br>`GET /internal/trading-review/v1/analysis-runs/{analysisRunId}/review` | `trading-review:analysis:review:read` |
| `getBehaviorMetric` | `GET /trading-analysis-runs/{analysisRunId}/metrics/{metricId}` | `getOwnerBehaviorMetric`<br>`GET /internal/trading-review/v1/analysis-runs/{analysisRunId}/metrics/{metricId}` | `trading-review:analysis:metric:read` |
| `listReviewUnits` | `GET /trading-analysis-runs/{analysisRunId}/review-units` | `listOwnerReviewUnits`<br>`GET /internal/trading-review/v1/analysis-runs/{analysisRunId}/review-units` | `trading-review:analysis:review-units:list` |
| `getReviewUnit` | `GET /trading-analysis-runs/{analysisRunId}/review-units/{reviewUnitId}` | `getOwnerReviewUnit`<br>`GET /internal/trading-review/v1/analysis-runs/{analysisRunId}/review-units/{reviewUnitId}` | `trading-review:analysis:review-unit:read` |

`listExposureChangePairs`의 경로와 scope는 [ADR-107](TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md#3-pair-조회)에 있다. `getReviewUnitEvidence`는 [ADR-108](TRADING_REVIEW_UNIT_EVIDENCE_POLICY.md)이 정한다.

## 위임과 현재 권한

audience는 접수·상태와 같은 `refinvest:trading-review:analysis:v1`이고 operation마다 위 scope 하나를 쓴다. 접수·상태·목록 scope나
[ADR-078 초안](drafts/TRADING_REVIEW_ANALYSIS_HTTP_DRAFT.md)의 `trading-review:analysis:read`로 대신하지 않는다. header·claim·TTL·key는
[ADR-091의 위임 profile](../import/TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md#위임과-중계)을 따르고, 현재 권위는
[ADR-092](../import/TRADING_REVIEW_IMPORT_SESSION_READ_POLICY.md)와 같이 DB 조회 전에 확인한다. CSRF와 멱등 key는 없다. Go ingress와
Core Member Authority에 operation별로 등록하고 기본 거부하며 초기 호출자는 `core-api`다.

## 조회 대상과 상태

`COMPLETED` Run의 발행된 결과만 읽는다. 다음 순서로 판정한다.

| 순서 | 상황 | 응답 |
|---|---|---|
| 1 | 현재 Member 권위 거절 | `403 MEMBER_ACCESS_DENIED` |
| 2 | Run이 없음, 타인 소유, 삭제가 Run 행을 지운 뒤 | `404 RESOURCE_NOT_FOUND` |
| 3 | 소유한 Run 행이 있고 Run·Revision·Session·Book·Account가 삭제됐거나 상위가 비활성 | `410 RESOURCE_DELETED` |
| 4 | Run이 `PENDING`·`RUNNING` | `409 RESULT_NOT_AVAILABLE`, `retryable: true` |
| 4 | Run이 `FAILED` | `409 RESULT_NOT_AVAILABLE`, `retryable: false`. 실패 Run은 바뀌지 않는다 |
| 5 | Run 결과에 없는 ReviewUnit을 단건 조회 | `404 RESOURCE_NOT_FOUND` |

원본 파일만 삭제·만료된 경우에는 계속 조회한다. 결과 조회는 재계산·재처리를 시작하지 않는다.

## 결과의 원천과 보존

| 응답의 값 | 원천 |
|---|---|
| Metric의 상태·통계·값·membership, `resultHash`, `evidenceHash` | 보존한 원본 분석 결과 |
| `analysisConfig`, `analysisConfigHash`, `analyticsVersionSet`, `ledgerRevisionId` | Run에 고정한 값 |
| ReviewUnit의 사실, `capabilitySnapshot`, `qualitySummary` | 분석한 `LedgerRevision`이 발행 때 저장한 값 |
| `createdAt`(Review) | 결과를 발행한 Tx가 저장한 시각. Run의 `completedAt`과 같다 |

Go는 검증한 **원본 결과 payload를 보존**하고 조회는 보존한 값에서 만든다. Compute의 24시간 보존이나 ACK 뒤 정리와 무관하다.
보존한 값을 보정·재계산하지 않고 `metricHash`·`resultHash`를 다시 만들어 덮지 않는다.

- 보관 상한은 Revision의 수명이다. Book·Session·Account(Member 포함) 삭제의 정리에서 지우고 실제 부재를 확인한다.
  Raw-only 삭제는 지우지 않는다. [ADR-105 C4](TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md#c4--분석-입력-파일의-보존-등급)의 입력 파일 규칙과 같다.
- Object와 row의 배치, 암호화, 색인 같은 물리 설계는 구현 저장소가 정한다. 분류는 [Data Lifecycle](../TRADING_DATA_LIFECYCLE.md)의
  `TradingAnalysisResult` 행을 따른다.

## Review 응답

| 필드 | 처리 |
|---|---|
| `populationCount`, `eligibleCount`, `excludedCount`, `exclusionReasonCounts` | **schema에서 제거한다.** 세 Metric은 기간 anchor·모집단이 서로 달라 합치는 정의가 없고, ADR-069는 root count를 section 구조의 개수로만 쓴다. 통계는 각 `metrics[]`의 값이 정본이다 |
| `metrics` | 정확히 세 개이며 `metricId` 오름차순이다(결과 `METRICS` section의 순서) |
| `findings` | V1 rule set(`TRADING_FINDING_RULES_DISABLED_V1`)에서는 빈 배열이다 |
| `capabilitySnapshot` | 분석한 Revision의 capability다. Metric 정의가 요구하는 `requiredCapabilities`와 다르다 |
| `qualitySummary` | 분석한 Revision의 quality report 전체다. 누락을 빈 값이나 `0`으로 채우지 않는다 |
| `lineage` | 이 범위의 Run은 `runTradingAnalysis`가 만든 것이라 `null`이다. 재처리가 만든 결과의 lineage는 재처리를 활성화할 때 정한다 |
| `resultHash`, `evidenceHash` | 분석 결과 전체의 hash와 `EVIDENCE_MEMBERSHIPS` section hash다 |

## Metric 응답

`BehaviorMetric`은 `definitionId`로 구분하는 세 형태이고, 정의마다 다른 값을 `values`에 담는다. 이전의 단일 `value`
(`BehaviorMetricValue`)는 제거한다. 하나의 scalar에는 분모·분포·currency를 담을 수 없어 값을 버리게 되기 때문이다.
`values`의 field, nullable 규칙, 단위(rational·canonical decimal·microsecond)는
[결과 무결성 문서](../compute-protocol/TRADING_ANALYTICS_RESULT_INTEGRITY.md#public-sections-and-types)와 Compute의 typed Metric과 같고 변환하지 않는다.
다만 `INITIAL_EXPOSURE_CHANGE_AFTER_LOSS`의 `pairs`와 `baselineGroups`는 이 응답에 없다. pair는 [페이지 조회](TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md#3-pair-조회)로 읽는다.
`AVAILABLE`이 아니어도 원본에 있는 개수와 pair는 그대로 두며, `null`을 `0`으로 바꾸지 않는다.

| 필드 | 값 |
|---|---|
| `id` | 원 `metricId`(V1은 `definitionId`와 같다) |
| `populationCount`·`eligibleCount`·`excludedCount`·`excludedReasonCounts` | Metric별 원 값. `excludedReasonCounts`는 사유별 ReviewUnit 수라 합이 `excludedCount`를 넘을 수 있다 |
| `requiredCapabilities` | 원 값(추가한 필드) |
| `capabilitySnapshot` | Review와 같은 Revision capability |
| `analysisPeriod` | 고정한 config의 기간 |
| `resultHash` | 분석 결과 전체의 hash. `metricHash`가 아니다 |
| `memberships.total` | 이 Metric의 전체 membership 수 |
| `memberships.items` | `membershipId` 오름차순의 첫 20개(공개 목록의 기본 `size`) |

**membership role.** 공개 `EvidenceMembershipRole`을 결과의 일곱 값(`SUBJECT`, `COMPARISON`, `EXCLUDED`, `RELATION_CANDIDATE`,
`RELATED_ENTRY`, `PRIOR_BASELINE`, `SELECTION_BOUNDARY`)으로 바꾼다. 이전 네 값으로는 관계 후보·관련 진입·이전 기준선을 표현할 수 없다.
`exclusionReason`은 `EXCLUDED`의 사유이고 그 밖에는 `null`이다. 사유가 여러 개면 membership도 사유마다 하나다.

**보내지 않는 것.** `evidenceReference`(Metric과 `memberships`)는 필수에서 빼고 보내지 않는다. 결과 사슬은 opaque 참조를 쓰지 않으며
근거는 [ADR-108](TRADING_REVIEW_UNIT_EVIDENCE_POLICY.md)의 조회로 읽는다. `comparisonDefinition`, `scalarInputsReference`도 보내지 않는다. 원 `scalarInputs`·`relationIds`·
`membershipIds`·`metricHash`는 보존하되 이 차수에서 공개하지 않는다.

## ReviewUnit 목록·상세

ReviewUnit의 사실은 분석한 Revision의 발행된 ReviewUnit을 그대로 투영한다. 값을 합성하지 않는다.

| 공개 필드 | 원천 |
|---|---|
| `id`, `analysisRunId` | `reviewUnitId`, 조회한 Run |
| `instrumentIds` | `[instrumentId]` |
| `outcome.classification`, `outcome.netTradingPnl` | 원 `outcomeClassification`, `netTradingPnl`(`sourceScale` 포함) |
| `outcome.fundingTreatment` | `EXCLUDED` |
| `outcome.grossTradingPnl`·`venuePositionPnl`·`tradingFees` | 발행된 ReviewUnit에 없으므로 보내지 않는다. 생략은 `0`이 아니다 |
| `dataQuality` | 원 `exclusionReasons` |
| 그 밖(`openedAt`, 수량, 상태, `capability` 등) | 같은 이름의 원 값 |

**집합.**

- `metricId`만 있으면 그 Metric의 membership이 가리키는 ReviewUnit, `membershipRole`만 있으면 어느 Metric이든 그 role을 가진
  ReviewUnit, 둘 다 있으면 그 Metric의 그 role이다. 같은 ReviewUnit은 한 번만 세고 `total`도 ReviewUnit 수다.
- 둘 다 생략하면 결과의 `outcomeClassifications`가 가리키는 ReviewUnit이다. Analytics V1에서는 분석 기간에 종료한 거래다. 기간 전의
  baseline 거래나 아직 닫히지 않은 재진입 거래는 이 목록에 없고, `metricId`·`membershipRole` filter나 단건 조회로 읽는다. 따라서 filter를
  준 목록이 filter 없는 목록에 없는 ReviewUnit을 돌려줄 수 있다.
- 단건 조회는 결과의 `outcomeClassifications`나 membership이 가리키는 ReviewUnit을 읽는다. 어떤 목록이 돌려준 항목도 단건으로 읽을 수
  있어야 하기 때문이다. Revision에 있지만 결과가 가리키지 않는 ReviewUnit은 `404`다.

**정렬과 page.** `reviewUnitId`의 UTF-16 code unit 오름차순이다(결과 section의 정렬 key). 시간순이 아니다. `page`·`size`는
[ADR-093](../import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)의 입력 규칙(기본 `0`/`20`, 최대 `100`)을 따르고, 범위 밖 page는 빈 `items`와
정확한 `total`이다. 상위 확인, `items`, `total`은 한 DB snapshot에서 읽는다. 저장에 있어야 할 ReviewUnit이 없으면 건너뛰지 않고
`500 INTERNAL_ERROR`다.

## 응답과 오류

성공은 `200`이고 단건 조회(`getTradingReview`, `getBehaviorMetric`, `getReviewUnit`)는 query와 body를 받지 않는다. 목록은 위 네
query만 받는다.

| 상태 | 코드 |
|---|---|
| 400 | `REQUEST_INVALID`(알 수 없는 `metricId`·`membershipRole` 포함) |
| 401·403 | `AUTHENTICATION_REQUIRED`, `MEMBER_ACCESS_DENIED` |
| 404·410 | `RESOURCE_NOT_FOUND`, `RESOURCE_DELETED` |
| 409 | `RESULT_NOT_AVAILABLE` |
| 500·502 | `INTERNAL_ERROR`, `UPSTREAM_SERVICE_ERROR` |
| 503 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE` |
| 504 | `REQUEST_DEADLINE_EXCEEDED` |

`502`·`503`·`504`와 `PENDING`·`RUNNING`의 `409`는 `retryable: true`, 나머지는 `false`다. 모든 응답에 `Cache-Control: no-store`를
적용한다. 중계 규칙은 ADR-102와 같다. 모든 결과 조회의 중계 한도는 2 MiB다([ADR-107](TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md#3-pair-조회)).
응답 크기(membership, 품질 issue)는 활성화 전에 실측하고, 한도를 넘는다는 이유로 값을 잘라 보내지 않는다.

## 활성화 조건

네 route와 pair 조회는 기본 비활성이다. 분석 Worker와 결과 검증·발행·ACK, 원본 결과 보존과 삭제 연동, Core→Go 경로의 실제 수용(권위·삭제 경합,
원본 결과와 응답의 일치, 응답 크기)을 마치기 전에는 열지 않는다.

접수의 '결과 조회 채택' 조건은 이 1차 범위의 채택으로 충족한다. evidence 조회는 기다리지 않는다. 다만 분석 접수를 사용자에게 열기
전에 **이 네 조회와 ADR-107 pair 조회의 구현과 실제 수용**을 마쳐야 한다. 완료한 분석을 볼 수 없는 상태로 접수를 열지 않기 위해서다. 접수의 나머지 조건은
[ADR-102](TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md#계약-반영과-활성화-조건)에 적힌 그대로다.

## 다음 차수

[ADR-108](TRADING_REVIEW_UNIT_EVIDENCE_POLICY.md)이 2026-12-27에 정했다. `getReviewUnitEvidence`를 할당 단위 page로 채택하고, `memberships`의 첫 20개 뒤는 전용 조회 없이
`listReviewUnits`의 filter와 근거 응답의 `memberships`로 읽는다. `scalarInputs`·`observations`·`relations`는 계속 공개하지 않는다.

## 계약 반영

| 대상 | 반영 |
|---|---|
| [공개 OpenAPI](../../../openapi/core-api.yaml) | 네 operation의 오류 응답과 `no-store`, typed `BehaviorMetric`, `TradingReview`의 전역 count 제거, `EvidenceMembershipRole` 일곱 값, `ReviewUnit` 설명 |
| [내부 OpenAPI](../../../openapi/drafts/trading-review-analysis-run.yaml) | 네 operation 추가 |
| [Member Authority](../../../openapi/drafts/trading-review-member-authority.yaml) | scope 네 개 |
| [API](../TRADING_REVIEW_API.md#6-analysis와-review), [Persistence](../TRADING_REVIEW_PERSISTENCE.md), [Data Lifecycle](../TRADING_DATA_LIFECYCLE.md) | 조회 의미, 원본 결과 보존 |

## 확인한 범위

context `83be1b1`, Go `a89ecd9`, Compute `f7f6332`의 `origin/main`을 정적으로 읽었다. 서비스나 test를 실행하지 않았다. 확인 시점의 Go에는
결과 poll·수신·발행·조회와 결과 삭제가 없고, `COMPLETED` Run이 있는 삭제는 보류한다. 위 변경의 정적 검사는 runtime 수용이 아니다.
