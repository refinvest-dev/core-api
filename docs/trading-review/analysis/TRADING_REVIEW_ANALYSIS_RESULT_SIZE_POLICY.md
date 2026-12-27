# Analysis 결과 크기와 pair 조회 정책

**ADR-107 채택(2026-12-26).** 거래가 많은 분석에서 결과와 공개 응답이 한도를 넘는 문제를 다음 세 가지로 푼다.

1. [분석 결과 V2](#1-분석-결과-v2): 결과에서 되풀이되는 목록을 없앤다. 근거와 값은 빠지지 않는다.
2. [거래 수 한도](#2-거래-수-한도): V2로도 담을 수 없는 분석은 접수에서 거절한다.
3. [pair 조회](#3-pair-조회): 공개 Metric 응답에서 pair 목록을 떼어 페이지로 읽는다.

[ADR-060](../../DECISIONS.md)의 계산 정의와 근거 전부를 보존한다는 원칙, [ADR-069](../compute-protocol/TRADING_ANALYTICS_JOB_PROTOCOL.md)의 job 규약, 입력 hash V1은 바꾸지 않는다.
[ADR-102](TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md)의 접수와 [ADR-106](TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md)의 조회는 이 문서가 정한 부분만 바뀐다.
Compute·Go·Core 구현, 실제 수용, 활성화는 후속이다.

## 문제

V1 결과에는 거래 수의 제곱으로 느는 목록이 두 개 있다.

| 목록 | 느는 이유 |
|---|---|
| `relations[].candidates` | 손실마다 30분이 지난 뒤의 모든 진입을 `AFTER_WINDOW` 후보로 적는다 |
| pair의 `baselineEpisodeIds` | pair마다 그 시점까지의 이전 거래 ID를 전부 다시 적는다 |

거래를 10분 간격으로 둔 합성 입력으로 재면 V1은 약 630~890건에서 100 MiB를 넘어 `RESULT_PAYLOAD_TOO_LARGE`로 실패한다. 전달 상한을
512 MiB로 올려도 약 1,450~2,050건이다. 공개 Metric 응답은 모두 손실인 거래 약 230건에서 중계 한도 2 MiB를 넘는다.

## 1. 분석 결과 V2

`TRADING_ANALYTICS_RESULT_SCHEMA_V2`와 `TRADING_ANALYTICS_RESULT_HASH_V2`를 한 쌍으로 쓴다. wire·hash 규칙의 정본은
[결과 무결성 문서의 V2 절](../compute-protocol/TRADING_ANALYTICS_RESULT_INTEGRITY.md#result-v2-adr-107)이고 기대값은
[V2 vector](../../../fixtures/trading-analytics/result-integrity-v2.json)다.

| 대상 | V1 | V2 |
|---|---|---|
| `relations[].candidates` | 30분이 지난 진입까지 포함 | 손실 종료부터 30분 안의 진입만. role에서 `AFTER_WINDOW`를 뺀다 |
| 30분이 지난 진입의 근거 | 후보와 `SELECTION_BOUNDARY` membership | `SELECTION_BOUNDARY` membership의 사유 `ENTRY_AFTER_WINDOW`. V1과 같다 |
| 이전 거래 목록 | pair마다 `baselineEpisodeIds` | `values.baselineGroups`에 종목·방향·통화별로 한 번. pair는 `baselineGroupId`와 `baselineEpisodeCount`로 가리킨다 |

- pair의 이전 거래는 묶음의 `episodeIds` 앞에서 `baselineEpisodeCount`개다. 같은 묶음의 pair는 손실이 늦을수록 목록이 길어질 뿐이라 언제나
  앞부분이 같다. 따라서 V1의 목록을 그대로 되살릴 수 있다.
- Metric의 모집단·공식·값·상태는 같으므로 Metric Definition Version은 올리지 않는다. V2를 만드는 Compute는 `implementationDigest`가 달라져
  `analyticsVersionSetHash`와 `analysisLogicalKey`도 달라진다.
- **V2만 지원한다.** V1과 V2를 함께 지원하지 않는다. 발행된 분석 결과가 없고 접수도 열지 않았기 때문이다. V1 결과를 받으면
  `RESULT_SCHEMA_UNSUPPORTED`다. V1 규칙과 vector는 V2의 바탕이자 기록으로 남기고 고치지 않는다.
- 등록하는 분석 VersionSet은 V2를 만드는 `implementationDigest`만 쓴다.

**크기.** 같은 합성 입력에서 V2 결과는 거래 한 건에 약 11~15 KB이고 거래 수에 비례한다. 100 MiB에는 약 6,800~9,700건이 들어간다. 300~600건으로
잰 값을 늘려 계산한 것이며, 그 크기를 실제로 만들어 보지는 않았다.

## 2. 거래 수 한도

V2에서도 손실 뒤 30분 안에 진입이 몰리면 후보가 거래 수의 제곱으로 는다. 28분 안에 거래 840건을 몰아넣은 합성 입력의 결과는 후보를 줄인
뒤에도 94.7 MB였다. 그래서 접수에서 거래 수를 제한한다.

| 항목 | 규칙 |
|---|---|
| 세는 대상 | 분석할 Revision의 ReviewUnit 가운데 `openedAt`이나 `closedAt`이 `analysisPeriod` 안에 있는 것. 한 건은 한 번만 센다 |
| 기간의 경계 | `startInclusive` 이상, `endExclusive` 미만 |
| 시점 | 접수 Tx. key와 기존 Run을 확인한 뒤, **새 Run을 만들 때만** 검사한다. 재호출은 한도가 바뀌어도 원 Run을 반환한다 |
| 초과 | `422 ANALYSIS_TRADE_COUNT_EXCEEDED`, `retryable: false`. Run·Dispatch·key 결속을 남기지 않는다 |
| 메시지 | `분석 기간의 거래가 9000건으로 한도 5000건을 넘습니다. 기간을 줄여 다시 요청하세요.` 수는 구분 기호 없는 10진수다 |
| 한도 값 | Go의 배포 설정. 기본값은 없으며 설정하지 않으면 접수를 시작하지 않는다 |

- 거래 수가 한도와 같으면 허용한다. 일부만 분석하거나 기간을 자동으로 줄이지 않는다.
- 한도와 실제 거래 수는 오류 응답의 `message`로만 알린다. `AnalysisRunError`에 새 필드를 만들지 않는다. client는 `code`로 구분하고
  `message`에서 수를 뽑아 쓰지 않는다.
- 한도 값은 이 문서가 정하지 않는다. V2를 구현한 뒤 운영과 비슷한 환경에서 결과 크기, 계산 시간, 메모리를 재서 정하며
  [활성화 조건](#활성화-조건)이다. 위의 6,800~9,700건은 한도 값이 아니다.
- `RESULT_PAYLOAD_TOO_LARGE`는 남긴다. 거래 수는 한도 안이지만 진입이 한곳에 몰린 분석은 여전히 이 코드로 실패할 수 있다.

## 3. pair 조회

공개 `INITIAL_EXPOSURE_CHANGE_AFTER_LOSS`의 `values`에서 `pairs`를 빼고 새 조회로 옮긴다. 개수·분포·통화별 분포는 그대로 남는다.

| 공개 operation | 공개 경로 | 내부 operation과 경로 | 위임 scope |
|---|---|---|---|
| `listExposureChangePairs` | `GET /trading-analysis-runs/{analysisRunId}/metrics/{metricId}/pairs` | `listOwnerExposureChangePairs`<br>`GET /internal/trading-review/v1/analysis-runs/{analysisRunId}/metrics/{metricId}/pairs` | `trading-review:analysis:metric-pairs:list` |

- `metricId`는 `INITIAL_EXPOSURE_CHANGE_AFTER_LOSS`만 받는다. 다른 값은 `400 REQUEST_INVALID`다.
- 위임, 현재 권위, 소유·삭제·상태 판정, 오류, `no-store`는 [ADR-106](TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md#조회-대상과-상태)과 같다.
  Metric 조회의 scope로 pair를 읽을 수 없다.
- 정렬은 `(lossId, entryId, currency)`의 UTF-16 code unit 오름차순이다(결과의 정렬 key). 시간순이 아니다.
- `page`·`size`는 [ADR-093](../import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)의 규칙(기본 `0`/`20`, 최대 `100`)이고 범위 밖 page는 빈 `items`와 정확한
  `total`이다. 상위 확인, `items`, `total`은 한 DB snapshot에서 읽는다.
- `total`은 같은 Metric의 `values.pairCount`와 같다. 저장한 pair 수가 다르면 `500 INTERNAL_ERROR`다.
- Metric이 `AVAILABLE`이 아니어도 원 결과에 있는 pair는 반환한다.

**이전 거래는 수만 보낸다.** pair는 `baselineEpisodeIds` 대신 `baselineEpisodeCount`를 가진다. 결과 V2의 `baselineGroupId`와 `baselineGroups`는
공개하지 않는다. 어떤 거래였는지는 `listReviewUnits`를 `metricId=INITIAL_EXPOSURE_CHANGE_AFTER_LOSS&membershipRole=PRIOR_BASELINE`으로 읽고,
진입과 종목·방향이 같으며 `closedAt`이 손실의 `closedAt`보다 이른 것을 고르면 알 수 있다.

**응답 크기.** Review, Metric, ReviewUnit 목록·상세, pair 목록 다섯 조회의 중계 한도는 모두 2 MiB다. 넘으면 자르지 않고 실패한다.
합성 입력으로 계산한 Review와 Metric은 약 24 KB 이하, pair 100개는 약 70 KB다.

## 활성화 조건

[ADR-102](TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md#계약-반영과-활성화-조건)와
[ADR-106](TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md#활성화-조건)의 조건에 다음을 더한다.

- Compute의 V2 생산과 Go의 V2 검증·발행. 두 구현이 V2 vector의 hash를 각자 다시 계산해 확인한다.
- pair 조회의 구현과 Core→Go 경로의 실제 수용. 접수를 열기 전에 마쳐야 하는 결과 조회는 넷이 아니라 다섯이다.
- 운영과 비슷한 환경에서 잰 값으로 정한 거래 수 한도와 그 근거 기록.

## 검토하고 택하지 않은 안

| 안 | 택하지 않은 이유 |
|---|---|
| 전달·중계 한도만 올리기 | 거래 수의 제곱으로 늘어 상한을 5배로 올려도 거래 수로는 약 2.2배다 |
| 목록을 자르거나 일부만 hash에 넣기 | 근거를 생략하지 않는다는 ADR-060에 어긋난다 |
| 결과를 여러 조각으로 나누어 전달 | V2의 크기는 거래 수에 비례해 지금은 필요 없다. 새 전달 규약과 조각별 hash가 필요하다 |
| 거래 수 한도만 두기 | V1에서는 한도가 수백 건이 되어 평범한 기간도 분석할 수 없다 |
| Metric 응답에 pair의 첫 page만 넣기 | pair 조회와 겹치고 첫 page와 목록의 일치까지 보장해야 한다 |
| pair마다 이전 거래 목록 조회를 따로 두기 | 기존 ReviewUnit 목록으로 알 수 있어 지금은 소비자가 없다 |

## 계약 반영

| 대상 | 반영 |
|---|---|
| [Compute OpenAPI](../../../openapi/compute-api.yaml) | 결과 V2 쌍, `AnalyticsBaselineGroup`, pair의 두 필드, 후보 role |
| [공개 OpenAPI](../../../openapi/core-api.yaml) | `listExposureChangePairs`, `ExposureChangePairPage`, Metric `values`의 `pairs` 제거, `ANALYSIS_TRADE_COUNT_EXCEEDED` |
| [내부 OpenAPI](../../../openapi/drafts/trading-review-analysis-run.yaml) | `listOwnerExposureChangePairs`, 한도 측정 조건 |
| [Member Authority](../../../openapi/drafts/trading-review-member-authority.yaml) | scope 한 개 |
| [V2 vector](../../../fixtures/trading-analytics/README.md) | 결과 V2의 section·hash 기대값과 검산 script |

## 확인한 범위

Context `3106d56`, Go `d711146`, Compute `f7f6332`, Core `084a376`을 읽었다. 크기는 Compute 엔진의 별도 사본에 합성 입력을 넣어 쟀으며 실제 사용자
데이터나 운영 환경의 값이 아니다. V2 vector도 V2 모양으로 고친 사본이 만들었고, 별도 JavaScript 구현이 hash를 다시 계산해 확인했다.
Compute·Go·Core 저장소에는 V2, pair 조회, 거래 수 한도가 아직 없다. 정적 검사는 runtime 수용이 아니다.
