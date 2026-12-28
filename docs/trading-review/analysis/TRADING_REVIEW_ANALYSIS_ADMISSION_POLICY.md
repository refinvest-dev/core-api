# Analysis 접수와 실행 상태 조회 정책

**ADR-102 채택(2026-12-22).** 아래 세 operation에 적용한다. 공개·내부 OpenAPI와 Member Authority에 반영했으며 구현, 실제 수용,
활성화는 후속이다. [ADR-078](../../DECISIONS.md#adr-078--trading-review-analysis-admission-and-read-contract-candidate-draft)
후보 가운데 이 operation에 필요한 AP01·AP05·AP06만 확정하고 나머지는 초안으로 남긴다. 2026-12-23에
[기간 표기 규칙](#분석-기간-표기와-정규화)을 보충했다. 2026-12-24에 [요청 property](#요청-값의-고정), [삭제한 Run의 key](#삭제한-run의-key),
[삭제 뒤 조회](#조회), [V1 Revision 안내](#선행-조건-정규화-결과-v2)를 보충했다. Compute 제출 전 준비 단계의 제품·공개 계약(`deletionGeneration`, 입력 한도·무결성
실패 code, 입력 파일 보존, 기한 뒤 확인)은 [ADR-105](TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md)가 정한다.
2026-12-26에 [ADR-107](TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md#2-거래-수-한도)이 거래 수 한도를 더했다.

| 공개 operation | 공개 경로 | 내부 operation과 경로 |
|---|---|---|
| `runTradingAnalysis` | `POST /ledger-revisions/{ledgerRevisionId}/analyses` | `admitOwnerTradingAnalysis`<br>`POST /internal/trading-review/v1/ledger-revisions/{ledgerRevisionId}/analyses` |
| `pollTradingAnalysisStatus` | `GET /trading-analysis-runs/{analysisRunId}` | `getOwnerTradingAnalysisRun`<br>`GET /internal/trading-review/v1/analysis-runs/{analysisRunId}` |
| `listTradingAnalysisRuns` | `GET /trading-books/{tradingBookId}/analysis-runs` | `listOwnerTradingAnalysisRuns`<br>`GET /internal/trading-review/v1/books/{bookId}/analysis-runs` |

Review, Metric, Review Unit, evidence를 읽는 다섯 operation은 [2단계](#2단계-결과-조회)다. evidence를 뺀 네 조회는
[ADR-106](TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md)이 채택했다. 계산 정의,
[Compute job 규약](../compute-protocol/TRADING_ANALYTICS_JOB_PROTOCOL.md)(ADR-069), 입력·결과 hash 규격은 바꾸지 않는다.

## 채택한 선택

| # | 항목 | 결정 | 근거 |
|---|---|---|---|
| 1 | 채택 범위 | 접수·상태·목록을 먼저 채택하고 결과 조회는 나중에 채택 | Go가 구현을 시작하는 데 필요한 최소 범위다. 결과 조회는 evidence 계약(LP05)이 먼저 필요하다. |
| 2 | 실행의 동일성 | `ledgerRevisionId` + `analyticsVersionSetHash` + `analysisConfigHash` | 이전 key에는 Revision ID가 없어 내용이 같은 다른 Revision의 Run과 합쳐질 수 있다. |
| 3 | 실패한 분석의 재실행 | 새 `Idempotency-Key`로 보내면 새 Run, 같은 key면 원래 실패 Run | 별도 retry API 없이 사용자의 명시적 요청만 다시 실행한다. |
| 4 | 최신 분석 포인터 | Book의 최신 Revision을 분석한 결과만, 나중에 접수한 Run이 우선 | 과거 Revision 분석이나 늦게 끝난 이전 Run이 최신 결과를 덮지 않는다. |
| 5 | `timezoneDatabaseVersion` 입력 | 요청에서 생략할 수 있게 하고 서버가 고정 | 필수 입력이었지만 이 값을 알려 주는 공개 응답이 없다. |
| 6 | Compute 접수 전 준비 시간 | 접수 때 고정하는 유한한 기한, 초기값 1시간 | Compute의 24시간 한도는 job 생성부터라 그 전에는 끝나는 시점이 없다. |
| 7 | 공개 실패 코드 | Compute 최종 실패 코드 10개를 공개 enum에 추가 | 이전 enum으로는 이 실패를 응답할 수 없다. |
| 8 | 활성화 선행 조건 | 정규화 결과 V2 선택을 먼저 활성화 | 현재 신규 Revision은 모두 V1이라 분석 접수가 항상 `422`가 된다. |
| 9 | 접수를 여는 시점 | 결과 조회(2단계)를 채택하기 전에는 사용자에게 열지 않음. 구현은 먼저 시작 가능. 2026-12-24에 '채택' 대상을 ADR-106의 1차 범위로 좁히고, 그 네 조회의 구현·수용까지 요구 | 결과를 읽을 계약 없이 접수만 열면 사용자가 완료한 분석을 볼 수 없다. |
| 10 | 분석 `versionSetHash` | 자기 `versionSetHash`만 제외한 객체의 JCS SHA-256 | 실행의 동일성에 쓰는 값인데 계산 규칙이 없었다. ADR-085의 component hash와 같은 방식이다. |
| 11 | logical key의 `ownerScope` | Member ID의 10진 문자열 | Go의 정규화 logical key와 같은 표현이다. |
| 12 | 분석 기간 표기 | 접수는 RFC 3339 date-time을 받아 UTC canonical로 정규화한 뒤 hash·key·비교에 사용 | 공개 schema는 `format: date-time`이지만 hash 입력은 UTC canonical 한 가지뿐이라 둘 사이를 접수가 이어야 한다. |

## 선행 조건: 정규화 결과 V2

분석 입력에는 V2 Revision의 `analyticsInputSupplement`가 필요하다(ADR-070). 그러나
[정규화 결과 V2 신규 접수 정책](../import/TRADING_REVIEW_NORMALIZATION_V2_ADMISSION_POLICY.md)(ADR-104)의 켜기 조건을 확인하기 전까지
신규 접수는 V1/V1이고 구현의 배포 값도 같다.

| 위치 | 확인한 상태(2026-12-22 main) |
|---|---|
| Go | V2 결과의 수신·검증과 보충 입력 발행을 구현했다. 신규 접수에 기록하는 `resultVersionPin`의 배포 값은 V1이다. |
| Core | 신규 접수는 V1을 선택한다. V2 저장과 분석 입력 조립 코드는 있다. |
| Compute | V1과 V2를 모두 지원한다. |

따라서 이 정책의 구현은 먼저 시작할 수 있지만 활성화는 다음 순서를 지킨다.

1. Go가 V2 결과를 수신·검증하고 보충 입력을 Revision과 함께 발행한다. 코드는 Go main에 있다.
2. ADR-104의 [켜기 조건](../import/TRADING_REVIEW_NORMALIZATION_V2_ADMISSION_POLICY.md#켜기-조건)을 모두 확인한 뒤 신규 접수 설정을
   V2/V2로 바꾼다. V1/V1로 고정했던 Versioning 정본과 ADR-099의 문장은 ADR-104가 개정했다.
3. 분석 Worker와 결과 발행, [결과 조회](#2단계-결과-조회) 1차의 구현·수용을 마친 뒤 분석 접수를 활성화한다.

V1 Revision은 고치지 않고 V2로 자동 변환하지도 않는다. 호환 재처리가 제공되기 전에 분석하려면 원본을 새 Session으로 다시 가져와야 한다.
`422 ANALYTICS_INPUT_UNAVAILABLE`을 받은 사용자에게는 원본 파일을 다시 올리도록 안내한다(2026-12-24). 공개 code와 message는 바꾸지 않는다.

## 위임과 현재 권한

| 항목 | 계약 |
|---|---|
| audience | `refinvest:trading-review:analysis:v1` |
| scope | 접수 `trading-review:analysis:admit`, 단건 `trading-review:analysis:run:read`, 목록 `trading-review:analysis:runs:list` |
| 호출자 허용 | Go ingress와 Core Member Authority에 operation별로 등록하고 기본 거부한다. 초기 호출자는 `core-api`다. |

ADR-078 초안의 공통 `trading-review:analysis:read`는 쓰지 않는다. ADR-092·093처럼 단건과 목록을 나누고, 결과 조회 권한
([ADR-106](TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md)의 네 scope와 [ADR-107](TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md#3-pair-조회)의 pair scope)도 여기서 상속하지 않는다. 그 밖의 header·claim·TTL·key 규칙은
[ADR-091의 위임 profile](../import/TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md#위임과-중계)을 따른다.

- 접수는 Core가 브라우저 JWT와 CSRF를 확인한다. Member의 최종 효력은 [ADR-095](../import/TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md)와
  같이 접수 Tx에서 같은 PostgreSQL primary의 Member 행을 공유 잠금으로 읽어 확인한다.
- 조회는 [ADR-092](../import/TRADING_REVIEW_IMPORT_SESSION_READ_POLICY.md)와 같이 DB 조회 전에 현재 권위를 확인하며 CSRF와 멱등 key를 요구하지 않는다.

## 요청 값의 고정

| 입력 | 새 접수 | 같은 key의 재호출 |
|---|---|---|
| `analyticsVersionSet` 생략 또는 `null` | 승인된 현재 값 전체를 선택해 Run에 고정 | 처음 고정한 값을 사용. 현재 값을 다시 고르지 않음 |
| 명시한 `analyticsVersionSet` | 승인 catalog에 exact 조합이 있으면 고정, 없으면 `422 VERSION_UNAVAILABLE` | 처음 고정한 값과 같으면 같은 요청, 다르면 `409` |
| `analysisConfig` | 필수. 생략한 임계값을 서버가 채우지 않음. 의미가 잘못되면 `422 INVALID_ANALYSIS_CONFIG` | 정규화한 canonical 값이 같아야 함(`analysisPeriod`는 같은 순간이면 표기가 달라도 같음) |
| `analysisConfig.timezoneDatabaseVersion` 생략 | 배포가 지원하는 현재 값을 고정 | 처음 고정한 값을 사용 |
| `publishAsLatest` 생략 또는 `true` | 같은 의도 | `false`와는 다른 의도이므로 `409` |

`timezoneDatabaseVersion` 생략은 이 요청에만 허용한다. Run 응답과 Compute에 보내는 `InternalAnalysisConfig`에는 고정한 실제 값이
항상 있으므로 `analysisConfigHash` 규격은 바뀌지 않는다. 명시한 값은 배포가 지원하는 값과 정확히 같아야 하며, 다르면
`422 INVALID_ANALYSIS_CONFIG`다. 조사한 Compute 분석 코드에는 이 값을 설치된 timezone database와 대조하는 처리가 없으므로 Go 접수가 확인한다.

**요청 모양의 오류(2026-12-24).** `analysisConfig`와 그 하위 객체(`analysisPeriod`, `metricMinimums`, `findingMinimums`)에서 다음은
`400 REQUEST_INVALID`다.

- 필수 property가 없거나 schema에 없는 property가 있음
- property의 JSON 타입이 schema와 다름(정수 자리의 소수 포함)
- property가 `null`

타입이 맞는 값의 의미 오류(허용하지 않는 enum 값, 최솟값 미달, 잘못된 duration·timezone 등)는 기존대로
`422 INVALID_ANALYSIS_CONFIG`다. 생략을 허용한 `timezoneDatabaseVersion`은 누락이 아니지만 `null`은 `400`이다. 확인한 Go main은 이
모양 오류를 `422`로 응답하며 맞추는 구현은 후속이다.

## 분석 기간 표기와 정규화

`analysisConfig.analysisPeriod.startInclusive`·`endExclusive`는 공개 요청에서 RFC 3339 `date-time`으로 받고, 접수가 UTC instant로 바꾼
canonical 표기만 저장·hash·비교에 쓴다. 정규화는 공개 접수 경계에서만 일어난다. Core는 요청 본문을 그대로 중계하고
Compute로 가는 `InternalAnalysisConfig`와 Run 응답의 `analysisConfig`는 항상 canonical이다.

| 항목 | 규칙 |
|---|---|
| 입력 | RFC 3339 `date-time` 가운데 대문자 `T` 구분자, 대문자 `Z` 또는 `+hh:mm`/`-hh:mm` 오프셋, 소수초(`.000`, `.5`, `.123456`)만 받는다. 오프셋은 필수이고 `+00:00`은 받는다. 소문자 `t`·`z`, 공백 구분자, `-00:00`(RFC 3339의 알 수 없는 오프셋)은 받지 않는다. |
| 변환 | 오프셋을 반영해 UTC instant로 정확히 변환한다. 반올림·절단·보정을 하지 않는다. |
| canonical | `YYYY-MM-DDTHH:mm:ss[.f{1,6}]Z`. 소수부 끝의 `0`은 제거하고 소수부가 모두 `0`이면 소수점까지 생략한다. 입력 표기를 하나로 고정해 요청 비교와 hash 동치 판정을 단순하게 한다. |
| hash 입력 | [`InternalAnalysisConfig`](../compute-protocol/TRADING_ANALYTICS_INPUT_IDENTITY.md#analysisconfig-identity)의 canonical 문자열 그대로다. 그 문서의 hash 규칙은 바뀌지 않는다. |
| 요청 동일성 | 정규화한 값으로 비교한다. 같은 key와 같은 순간의 다른 표기는 같은 요청이다. |

| 입력 | canonical 또는 결과 |
|---|---|
| `2025-01-01T09:00:00+09:00` | `2025-01-01T00:00:00Z` |
| `2025-01-01T00:00:00.000Z`, `2025-01-01T00:00:00+00:00` | `2025-01-01T00:00:00Z` |
| `2025-01-01T00:00:00.100000Z` | `2025-01-01T00:00:00.1Z` |
| `2025-01-01T00:59:59.5-01:00` | `2025-01-01T01:59:59.5Z` |
| `2025-01-01T00:00:00-00:00` | 거절 `400 REQUEST_INVALID`. 알 수 없는 오프셋은 기간 경계의 의미가 모호하다. |
| `2025-01-01t00:00:00z`, `2025-01-01T00:00:00z` | 거절 `400 REQUEST_INVALID`. 소문자 `t`·`z` |
| `2025-01-01 00:00:00Z` | 거절 `400 REQUEST_INVALID`. 공백 구분자 |

**거절.** 아래는 Run과 key 결속을 만들지 않는다. 표기 문법 위반은 `400`, 문법은 맞지만 표현할 수 없거나 의미가 잘못된 값은 `422`다.
공개 schema의 `format: date-time`만으로는 아래 문법 규칙 전부를 막지 못하므로 접수가 확인한다. 새 오류 code는 추가하지 않는다.

| 조건 | 응답 |
|---|---|
| RFC 3339 `date-time`이 아님, 값이 문자열이 아님 | `400 REQUEST_INVALID` |
| 오프셋 없음(`2025-01-01T00:00:00`), `-00:00`, 소문자 `t`·`z`, 공백 구분자 | `400 REQUEST_INVALID` |
| 소수부가 6자리를 넘음(`.1234567Z`). 0만 덧붙인 경우도 같다. | `422 INVALID_ANALYSIS_CONFIG` |
| 초가 `60`(윤초)이거나 UTC로 바꾼 연도가 `0001`~`9999` 밖임 | `422 INVALID_ANALYSIS_CONFIG` |
| 정규화한 `startInclusive`가 `endExclusive`보다 작지 않음 | `422 INVALID_ANALYSIS_CONFIG` |

**경계.** 오프셋은 같은 순간의 다른 표기일 뿐이다. 사용자의 local 날짜·시각을 pinned `reviewTimezone`과 timezone database로 UTC로
바꾸는 [기존 규칙](../TRADING_ANALYTICS.md)과 섞지 않는다. 그 변환은 사용자 입력을 Config에 넣기 전 단계의 몫이며, 접수는 오프셋을
`reviewTimezone`으로 해석하거나 대조하지 않는다. `reviewTimezone`은 기존대로 별도 필드로 hash에 들어간다.

[재처리 request profile](../reprocessing/TRADING_REVIEW_REPROCESSING_REQUEST_PROFILE.md)(ADR-082)은 별도 profile이다. 그 profile은 UTC·정확 6자리
소수초만 받고 서버가 표기를 바꾸지 않으며 이 규칙으로 바뀌지 않는다.

Go 접수 구현은 이 규칙을 따라야 한다. 채택 시점의 Go는 `.000Z`와 `+00:00`을 거절하는 canonical-only 검사를 쓰고 형식 위반도
`ErrInvalidConfig`(422)로 묶는다. 정규화와 위 400/422 구분으로 맞추는 구현은 후속이며 이 보충이 구현을 뜻하지 않는다.
2026-12-24에 읽은 Go main(`a89ecd9`)의 접수 코드에는 이 정규화와 400/422 구분이 있다(실행해 확인하지 않았다).

## 분석 VersionSet hash

분석 VersionSet의 `versionSetHash`는 다음과 같이 계산한다. 이 문서의 `analyticsVersionSetHash`는 이 값이다.

```text
analyticsVersionSetHash = lowerhex(SHA-256(JCS(분석 VersionSet에서 자기 versionSetHash 하나만 제외)))
```

- 대상은 `metricDefinitionVersionsByMetricId`, `findingRuleSetVersion`, `analysisConfigVersion`, `evidenceSchemaVersion`,
  `implementationDigest` 다섯 필드다. canonical bytes 규칙은 [ADR-085의 component hash](../TRADING_VERSIONING.md#22-신규-import-normalization-pin-hash-규칙)와 같다.
- 승인 catalog에는 선언한 hash가 계산값과 같은 조합만 등록한다. 계산값으로 덮어써 불일치를 숨기지 않는다.
- 명시한 `analyticsVersionSet`은 `versionSetHash`까지 catalog의 조합과 같아야 한다. 다르면 `422 VERSION_UNAVAILABLE`이다.
- hash 확인은 catalog 등록과 접수에서 한다. `analysisInputHash`와 결과 hash는 Run에 고정한 객체를 `versionSetHash`까지
  그대로 사용하므로 규격이 바뀌지 않는다. Compute의 `require_supported_version_set`은 다섯 필드만 확인하고 hash를 다시 계산하지 않는다.
- `implementationDigest`가 다른 배포는 hash와 `analysisLogicalKey`가 달라진다.

[고정 vector](../../../fixtures/trading-analysis-admission/README.md)가 이 규칙과 아래 logical key의 기대값을 가진다.
[Analytics V1 vector](../../../fixtures/trading-analytics/README.md)의 `versionSetHash`(`2222…`)는 합성 자리표시값이며 이 규칙을 만족하지 않는다.
input·result hash와 Go·Compute의 vector 사본이 달라지므로 바꾸지 않고 별도 vector를 만들었다.

## 실행의 동일성과 재호출

멱등 namespace는 owner + `runTradingAnalysis` + `Idempotency-Key`다. Run의 논리적 동일성은 다음과 같다.

```text
analysisLogicalKey = SHA-256(canonical JSON {
  ownerScope, ledgerRevisionId,
  analyticsVersionSetHash, analysisConfigHash
})
```

- `ownerScope`는 Member ID의 10진 문자열이다. JSON number가 아니며 부호와 앞자리 `0`을 붙이지 않는다. 네 값은 모두 문자열이고,
  key는 JCS bytes의 SHA-256 lowercase hex다.
- `analysisConfigHash`는 `timezoneDatabaseVersion`을 포함해 Run에 고정한 config의 hash다.
- Revision은 불변이므로 ID가 원장 내용과 manifest를 이미 고정한다. 두 hash는 Run의 입력 근거로 계속 저장하고 검증한다.
- `deletionGeneration`은 동일성에서 빼고 Run의 실행 차단 값으로 유지한다. 원본만 삭제해 generation이 바뀌어도 같은 분석이 중복되지 않는다.
  Compute로 보내는 값의 뜻은 [Run의 실행 fence](TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md#c1--deletiongeneration의-뜻)다.
- 이전 Persistence 문서의 `metricDefinitionVersionSetHash` 표기는 `analyticsVersionSetHash`로 통일한다.
  분석 VersionSet 전체의 hash이며 Metric 버전만의 hash가 아니다.
- 채택 시점의 Core·Compute·Go main에는 이 key와 분석 `versionSetHash`를 계산하거나 저장하는 코드가 없다. 이관할 값이 없어
  이전 정의를 직접 교체했다.

처리 순서는 인증·권위 → owner·현재 삭제 상태 → key 확인 → 기존 Run 확인 → 신규 접수 조건이다.

| 상황 | 결과 |
|---|---|
| 같은 key, 같은 요청 | 원래 Run의 현재 상태. `FAILED`여도 새 Run을 만들지 않는다. |
| 같은 key, 다른 요청 | `409 IDEMPOTENCY_PAYLOAD_CONFLICT` |
| 새 key, 같은 논리 실행이 진행 중이거나 완료됨 | 새 key를 그 Run에 결속하고 현재 상태를 반환 |
| 새 key, 같은 논리 실행이지만 `publishAsLatest` 의도가 다름 | `409 RESOURCE_STATE_CONFLICT`. 기존 Run과 포인터를 바꾸지 않는다. |
| 새 key, 같은 논리 실행이 모두 `FAILED` | 새 Run을 만들고 `retryOf`로 직전 실패 Run을 기록 |

같은 논리 실행에서 진행 중인 Run은 하나, 성공한 결과도 하나다. 실패 Run은 수정하지 않는다. 실패 원인에 관계없이 새 key의 재실행을
허용하므로, 고쳐지지 않은 결정적 실패는 다시 실패할 수 있다. 자동 재실행은 하지 않는다.

`publishAsLatest=false`로 완료한 결과를 나중에 최신으로 올리는 기능은 없다. 필요하면 별도 operation으로 정한다.

### 삭제한 Run의 key

(2026-12-24) 삭제가 Run을 지워도 그 Run에 결속했던 owner + `runTradingAnalysis` + `Idempotency-Key`는 다시 쓸 수 없다. 삭제 control의
완료·복구 뒤 `P180D` 동안 차단하며, 삭제가 끝나지 않았거나 `FAILED`인 동안은 만료시키지 않는다. 기간과 기준 시각은
[재처리](../reprocessing/TRADING_REVIEW_REPROCESSING_RECEIPT_RETENTION.md#세-데이터-범위와-clock)와 같다.

- 차단 정보는 key를 식별하고 막는 데 필요한 최소 값만 둔다. 요청 본문, config, 결과, 거래값은 남기지 않으며 원 Run을 재현하는 데 쓰지 않는다.
- 현재 삭제 상태 확인이 key보다 먼저다. 삭제된 Revision을 대상으로 한 재호출은 `404` 또는 `410`이다.
- 접근 가능한 다른 Revision에 차단 중인 key를 보내면 `409 IDEMPOTENCY_PAYLOAD_CONFLICT`다. 새 Run을 만들지 않고 삭제한 대상의 존재를 알리지 않는다.
- Run 행을 지우는 것과 차단 정보를 남기는 것 사이에 key가 풀리는 구간이 없어야 한다.
- 만료 뒤의 같은 key는 보장 범위 밖이다. 클라이언트는 새 요청마다 새 key를 쓴다.

## 접수 조건과 원자성

접수 Tx에서 다음을 다시 확인한다.

- 요청 owner의 발행된 Revision이며 Account와 Book이 `ACTIVE`다.
- Revision, 원본 Session, Book, Account에 이 분석을 막는 삭제가 접수되지 않았다. 원본 파일만 삭제·만료된 경우는 허용한다.
- 정규화 결과가 V2 쌍이고 보충 입력이 완전하다. 아니면 `422 ANALYTICS_INPUT_UNAVAILABLE`이다.
- 새 Run이면 분석 기간에 열거나 닫은 거래 수가 [한도](TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md#2-거래-수-한도) 이하다. 넘으면 `422 ANALYSIS_TRADE_COUNT_EXCEEDED`다. 재호출에는 적용하지 않는다.
- Review Unit이 0개인 V2 Revision은 정상이다. 보충 행이 없다는 사실만으로 V1로 판단하지 않는다.

AnalysisRun, Dispatch와 key 결속은 한 Tx에서 모두 확정하거나 rollback한다. 접수가 실패하면 셋 다 남기지 않는다.
두 입력 artifact 생성과 Compute 제출은 commit 뒤 Worker가 DB Tx 밖에서 한다. SQL 잠금 순서는 구현 전에 기존 writer와 대조한다.

Run에 Revision ID를 저장하므로 ADR-100의 Session 삭제가 종속 분석을 셀 수 있다. 분석 쓰기를 활성화할 때는 Session·Book·Account 삭제의
분석 집계와 정리도 함께 활성화한다.

## 실행 상태와 실패

공개 상태는 `PENDING`, `RUNNING`, `COMPLETED`, `FAILED`를 유지한다. 사용자 취소 API와 공개 `CANCELLED`는 추가하지 않는다.

| 상황 | 공개 Run |
|---|---|
| 접수했으나 Compute job 접수를 확인하지 못함 | `PENDING` |
| 생성 여부를 끝내 확인하지 못해 사람이 Compute의 부재를 확인함 | `FAILED`, `TEMPORARY_DEPENDENCY_FAILURE`, `retryable: true`([ADR-105](TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md#create_held--제출-결과를-끝내-알-수-없는-run)) |
| Compute job 접수 확인 뒤, 재시도와 결과 검증·저장 포함 | `RUNNING` |
| 결과를 검증하고 한 Tx로 발행함 | `COMPLETED` |
| 입력 준비가 일시 장애로 기한을 넘김 | `FAILED`, `TEMPORARY_DEPENDENCY_FAILURE` |
| 입력 내용·참조가 저장된 근거와 어긋남 | 재시도 없이 `FAILED`. code는 [ADR-105 C5](TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md#c5--revision-hashcount-불일치의-공개-code)의 표를 따른다(Revision 행의 hash·count는 `INTERNAL_ERROR`) |
| 입력 파일이 한도를 넘음 | 재시도 없이 `FAILED`, `ANALYTICS_INPUT_TOO_LARGE` |
| 삭제와 무관하게 Compute가 `CANCELLED`를 반환함 | `FAILED`, `INTERNAL_ERROR`. 운영 조사 대상으로 남긴다. |
| 삭제로 중단함 | Run 조회가 `410`이므로 공개 상태로 표현하지 않는다. |

**준비 기한.** 접수부터 Compute job 생성 확인까지의 기한을 접수 때 Run에 고정한다. 초기값은 1시간이며 Go 배포 설정이 공급한다.
job 생성 응답을 확인하지 못했으면 같은 key로 먼저 확인하고, 생성 여부가 확인되기 전에는 기한이 지났다는 이유만으로 `FAILED`로 바꾸지 않는다.
생성 뒤에는 ADR-069의 24시간·최대 3회 규칙을 따른다. ADR-071의 hard deadline은 채택하지 않는다.
기한 뒤의 재전송이 job 생성을 확인하면(`202` 또는 `200`) Run은 `RUNNING`으로 진행하고 job을 취소하지 않는다([ADR-105 C6](TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md#c6--기한-뒤-unknown-재전송이-성공할-때)).

**실패 코드.** Job Protocol에서 Run을 `FAILED`로 끝내는 15개 코드 중 다음 10개를 공개 `TradingReviewFailureCode`에
추가했다. 의미를 잃는 대체 코드로 바꾸지 않는다. Go가 입력 파일을 만들 때 직접 판정하는
`ANALYTICS_INPUT_TOO_LARGE`는 [ADR-105](TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md#c3--입력-한도-초과의-공개-실패-code)가 하나 더한다.

`INPUT_CONTENT_LENGTH_MISMATCH`, `INPUT_CONTENT_HASH_MISMATCH`, `INPUT_SCHEMA_UNSUPPORTED`, `INPUT_HASH_MISMATCH`,
`ANALYSIS_CONFIG_HASH_MISMATCH`, `ENGINE_INVARIANT_VIOLATION`, `RESULT_INTEGRITY_FAILURE`, `RESULT_PAYLOAD_TOO_LARGE`,
`RETRY_EXHAUSTED`, `RESULT_PAYLOAD_EXPIRED`

Run의 `failure.retryable`은 Job Protocol의 자동 재시도 여부를 그대로 전달한다. `false`여도 사용자가 새 key로 다시 요청할 수 있다.

## 최신 분석 포인터

`TradingBook.latestAnalysisRunId`는 결과 발행과 같은 Tx에서 Book 잠금 아래 갱신한다. 다음을 모두 만족할 때만 바꾼다.

1. 접수 때 고정한 `publishAsLatest`가 `true`다.
2. 분석한 Revision이 발행 시점의 `latestRevisionId`와 같다.
3. 현재 포인터가 없거나, 다른 Revision의 Run이거나, 같은 Revision에서 먼저 접수된 Run이다.

조건을 만족하지 않아도 Run은 정상적으로 `COMPLETED`가 된다. 새 Revision이 발행되면 기존 포인터를 지우지 않으므로, 잠시 최신 Revision과
다른 Revision의 분석을 가리킬 수 있다. 소비자는 Run의 `ledgerRevisionId`로 구분한다. 가리키던 Run이 삭제되면 남은 완료 Run 중 1을 만족하고
현재 `latestRevisionId`를 분석한 가장 나중에 접수된 Run으로, 없으면 null로 바꾼다.

## 조회

**단건.** 부재와 타인 소유는 같은 `404`, 소유한 Run의 Revision·Session·Book·Account가 삭제됐거나 상위가 비활성이면 `410`이다.
원본 파일만 삭제된 경우에는 계속 조회한다. `410`은 Run 행이 남아 있는 동안의 규칙이다. 삭제가 Run 행을 지운 뒤에는 부재와 같은
`404`다(2026-12-24).

**목록.** [ADR-093](../import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)의 페이지 입력 규칙과 상위 Guard를 적용한다.

- 기본 `page=0`, `size=20`, 최대 `size=100`이다.
- 정렬은 `createdAt DESC`, 같은 시각이면 Run ID 오름차순이다.
- 실패한 Run과 재실행한 Run을 각각 표시한다. 삭제로 차단된 Run은 `items`와 `total`에서 함께 제외한다.
- 상위 확인, `items`, `total`은 한 DB snapshot에서 읽는다.

## 응답과 오류

접수 성공은 `202`와 현재 `TradingAnalysisRun`이다. 기존 Run을 반환하면 이미 terminal일 수 있다. commit 결과를 확인하지 못하면
`503 RUN_TRADING_ANALYSIS_OUTCOME_UNKNOWN`을 반환하고 클라이언트는 같은 key와 입력으로 다시 보낸다.

| 상태 | 코드 | 적용 |
|---|---|---|
| 400 | `REQUEST_INVALID` | 전체 |
| 400 | `IDEMPOTENCY_KEY_INVALID` | 접수 |
| 401·403 | `AUTHENTICATION_REQUIRED`, `MEMBER_ACCESS_DENIED` | 전체 |
| 403 | `CSRF_VALIDATION_FAILED` | 접수 |
| 404·410 | `RESOURCE_NOT_FOUND`, `RESOURCE_DELETED` | 전체 |
| 409 | `IDEMPOTENCY_PAYLOAD_CONFLICT`, `RESOURCE_STATE_CONFLICT`, `CONCURRENT_MODIFICATION` | 접수 |
| 422 | `ANALYTICS_INPUT_UNAVAILABLE`, `VERSION_UNAVAILABLE`, `INVALID_ANALYSIS_CONFIG`, `ANALYSIS_TRADE_COUNT_EXCEEDED` | 접수 |
| 500·502 | `INTERNAL_ERROR`, `UPSTREAM_SERVICE_ERROR` | 전체 |
| 503 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE` | 전체 |
| 503 | `RUN_TRADING_ANALYSIS_OUTCOME_UNKNOWN` | 접수 |
| 504 | `REQUEST_DEADLINE_EXCEEDED` | 전체 |

rollback이 확인된 `409 CONCURRENT_MODIFICATION`과 `502`·`503`·`504`는 `retryable: true`, 나머지는 `false`다.
모든 응답에 `Cache-Control: no-store`를 적용한다. Core는 내부 인증 실패를 브라우저의 `401`로 바꾸지 않고 `502`로 응답하며
Kotlin 구현으로 fallback하지 않는다.

## 계약 반영과 활성화 조건

| 대상 | 반영 |
|---|---|
| [공개 OpenAPI](../../../openapi/core-api.yaml) | 세 operation의 오류 응답, `timezoneDatabaseVersion`을 생략할 수 있는 접수 요청 schema, 실패 코드 10개, `AnalysisPeriod`의 [표기 규칙](#분석-기간-표기와-정규화) 설명 |
| [내부 OpenAPI](../../../openapi/drafts/trading-review-analysis-run.yaml) | 세 operation을 별도 파일로 분리. ADR-078 초안에서는 같은 operation을 제거 |
| [Member Authority](../../../openapi/drafts/trading-review-member-authority.yaml) | 분석 audience와 scope 세 개 |
| [API](../TRADING_REVIEW_API.md#6-analysis와-review), [Persistence](../TRADING_REVIEW_PERSISTENCE.md#6-immutability-and-latest-pointers) | 실행의 동일성, 재실행, 최신 포인터, 삭제한 Run의 key |
| [고정 vector](../../../fixtures/trading-analysis-admission/README.md) | 분석 `versionSetHash`와 `analysisLogicalKey`의 기대값 |

Core 중계와 Go route는 기본 비활성이다. 결과 조회의 채택 조건은 [ADR-106](TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md)의 1차 범위로
좁혔고 그 채택으로 충족했다(2026-12-24). 접수·상태·목록의 구현을 먼저 시작하는 것은 막지 않는다. 다음이 모두 준비되기 전에는 접수를
활성화하지 않는다.

- [ADR-106](TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md) 네 조회와 [ADR-107](TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md#3-pair-조회) pair 조회의 구현과 Core→Go 경로의 실제 수용
- 분석 결과 V2의 생산·검증과, 측정해서 정한 [거래 수 한도](TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md#2-거래-수-한도)의 설정
- 정규화 결과 V2의 명시적 활성화와 실제 V2 Revision 발행
- 분석 Worker, 결과 검증·발행·ACK
- Session·Book·Account 삭제의 분석 집계·중단·정리, Compute의 [Analytics Run 삭제 operation](../compute-protocol/TRADING_RUNTIME_DELETION.md#analytics-runtime-deletion) 구현과 create를 보낸 Run의 `ABSENT` 확인
- 같은 입력의 동시 접수, commit 응답 유실, 접수와 삭제의 경합을 실제 PostgreSQL과 Core→Go→Compute 경로에서 확인한 결과

## 2단계: 결과 조회

[ADR-106](TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md)이 1차 범위(Review, Metric, ReviewUnit 목록·상세)를 채택했다(2026-12-24).
`/trading-review/v2` 경로를 추가하는 [초안](drafts/TRADING_REVIEW_ANALYSIS_HTTP_DRAFT.md) 대신 기존 공개 schema를 직접 고쳤다.
근거 조회(`getReviewUnitEvidence`)는 [ADR-108](TRADING_REVIEW_UNIT_EVIDENCE_POLICY.md)이 채택했다. 접수를 여는 조건에는 더하지 않는다.

## 확인한 범위

채택 시점(2026-12-22)의 각 저장소 `origin/main`을 정적으로 대조했다. 테스트나 서비스 실행으로 확인하지 않았다.

| 저장소 | commit | 공개 분석 operation |
|---|---|---|
| context | `020f6d6` | 공개 8개 선언(이 정책 반영 전) |
| Core | `5e1fa9c` | controller·service·Run 저장소 없음. 입력 조립·Revision reader·artifact 저장만 있음 |
| Go | `56edcdb` | 분석 입력 두 파일과 `analysisInputHash` 생성, 삭제에 필요한 분석 코드가 있음. 접수·상태·목록·실행은 없음. 입력 코드는 받은 `versionSetHash`를 다시 계산하지 않음 |
| Compute | `4da0c9a` | 내부 분석 job API와 Worker 있음. `versionSetHash`는 형식만 확인 |
| Web·integration | `272fe8d`·`915f423` | 호출하는 코드 없음 |

저장소 밖의 공개 API 소비자와 운영 DB에 남은 자료는 확인하지 않았다. 활성화 전에 확인한다.
