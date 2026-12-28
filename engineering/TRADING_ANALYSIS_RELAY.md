# 분석 중계(접수·조회 9개)

[ADR-102 접수](../docs/trading-review/analysis/TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md)·[ADR-106 결과 조회](../docs/trading-review/analysis/TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md)·
[ADR-107 응답 크기와 pair 조회](../docs/trading-review/analysis/TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md)·
[ADR-108 거래의 근거 조회](../docs/trading-review/analysis/TRADING_REVIEW_UNIT_EVIDENCE_POLICY.md)에 맞춰
공개 분석 API 9개를 Go의 내부 API에 연결한다.
Core에는 분석 기능의 Kotlin 구현이 없으므로 중계만 추가하며, 9개 모두 **기본 꺼짐**이다. 구조는 [검증 접수 중계](IMPORT_VALIDATE_RELAY.md)를 따른다.

| operation | 공개 경로 | 내부 경로(`/internal/trading-review/v1` 아래) | 선택 설정(`trading-review.<이름>.enabled`) |
|---|---|---|---|
| `ADMIT` | `POST /ledger-revisions/{ledgerRevisionId}/analyses` | 같음 | `analysis-admit-proxy` |
| `RUN_READ` | `GET /trading-analysis-runs/{id}` | `/analysis-runs/{id}` | `analysis-run-read-proxy` |
| `RUNS_LIST` | `GET /trading-books/{bookId}/analysis-runs` | `/books/{bookId}/analysis-runs` | `analysis-runs-list-proxy` |
| `REVIEW_READ` | `GET /trading-analysis-runs/{id}/review` | `/analysis-runs/{id}/review` | `analysis-review-read-proxy` |
| `METRIC_READ` | `GET …/{id}/metrics/{metricId}` | `/analysis-runs/{id}/metrics/{metricId}` | `analysis-metric-read-proxy` |
| `METRIC_PAIRS_LIST` | `GET …/{id}/metrics/{metricId}/pairs` | `/analysis-runs/{id}/metrics/{metricId}/pairs` | `analysis-metric-pairs-list-proxy` |
| `REVIEW_UNITS_LIST` | `GET …/{id}/review-units` | `/analysis-runs/{id}/review-units` | `analysis-review-units-list-proxy` |
| `REVIEW_UNIT_READ` | `GET …/{id}/review-units/{reviewUnitId}` | `/analysis-runs/{id}/review-units/{reviewUnitId}` | `analysis-review-unit-read-proxy` |
| `REVIEW_UNIT_EVIDENCE_READ` | `GET …/{id}/review-units/{reviewUnitId}/evidence` | `/analysis-runs/{id}/review-units/{reviewUnitId}/evidence` | `analysis-review-unit-evidence-read-proxy` |

## 선택

- 설정마다 operation 하나만 켠다. 다른 분석 operation이나 기존 중계의 설정으로 켜지지 않고 반대도 같다.
- 하나라도 켜려면 owner-query runtime, TLS, 보호된 snapshot이 필요하다. 없거나 값이 `true`/`false`가 아니면 부팅을 거절한다.
- 모든 operation이 Bean `ProxyAnalysisUseCase` 하나를 쓰며, runtime이 요청의 operation으로 서비스를 고른다. 선택하지 않은 operation은 호출해도 `503`이다.
  HTTP client·동시 처리 한도·위임 발급기는 operation마다 따로 있다. 선택과 컨트롤러·필터 구성이 어긋나면 부팅을 거절한다.
- 컨트롤러는 켠 것만 등록되므로 꺼진 경로는 지금과 같이 `404`다.

## Member 권위

- 위임은 `IssueAnalysisDelegationService`가 발급한다. audience는 `refinvest:trading-review:analysis:v1`이고 scope와 caller 권한 컬럼은 operation마다 다르다.

| operation | scope(`trading-review:analysis:` 뒤) | `auth_authority_callers` 컬럼 |
|---|---|---|
| `ADMIT`(쓰기) | `admit` | `analysis_admit_allowed` |
| `RUN_READ` | `run:read` | `analysis_run_read_allowed` |
| `RUNS_LIST` | `runs:list` | `analysis_runs_list_allowed` |
| `REVIEW_READ` | `review:read` | `analysis_review_read_allowed` |
| `METRIC_READ` | `metric:read` | `analysis_metric_read_allowed` |
| `METRIC_PAIRS_LIST` | `metric-pairs:list` | `analysis_metric_pairs_list_allowed` |
| `REVIEW_UNITS_LIST` | `review-units:list` | `analysis_review_units_list_allowed` |
| `REVIEW_UNIT_READ` | `review-unit:read` | `analysis_review_unit_read_allowed` |
| `REVIEW_UNIT_EVIDENCE_READ` | `review-unit-evidence:read` | `analysis_review_unit_evidence_read_allowed` |

- 컬럼은 모두 `NOT NULL DEFAULT FALSE`다. 기존 schema에는
  [권한 컬럼 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-analysis-permission-candidate.sql)(8개)와
  [근거 조회의 컬럼 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-analysis-review-unit-evidence-permission-candidate.sql)를
  검토한 뒤 명시 적용한다. 앞의 것을 이미 적용한 DB에도 뒤의 것만 더할 수 있게 파일을 나눴다.
  컬럼이 없으면 그 컬럼을 쓰는 scope만 "권위 확인 불가"로 실패하고 다른 scope는 그대로다.
- 접수의 Go Tx는 [잠금 함수 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-analysis-admit-candidate.sql)
  `lock_trading_analysis_admit_member(bigint, bigint)`를 부른다. 잠금 순서와 `TRUE`/`FALSE`/`NULL`의 뜻은
  [ImportSession 삭제 함수](IMPORT_SESSION_DELETE_MEMBER_AUTHORITY.md)와 같고 `analysis_admit_allowed`만 읽는다.
- 세 SQL은 명시 설치 자산이다. 이 변경은 운영·공유 DB에 적용하지 않았다.

## 요청

- 접수는 JWT 쿠키와 CSRF가 필요하고, 조회는 JWT 쿠키만 필요하다. 인증·CSRF 실패를 포함한 모든 응답이 `Cache-Control: no-store`다.
- 접수 본문은 16 KiB 이하의 JSON 하나이며 `analysisConfig`(객체, 필수), `analyticsVersionSet`(객체 또는 `null`),
  `publishAsLatest`(boolean)만 받는다. 모양만 검사하고 **받은 바이트를 그대로** 보낸다. 값의 판단과 기간 정규화는 Go가 한다.
  `Idempotency-Key`는 정확히 하나이고 `[A-Za-z0-9._~-]{1,128}`이다. 벗어나면 `400 IDEMPOTENCY_KEY_INVALID`다.
- Run·Revision·Metric ID는 해석하지 않고 넘긴다. 다른 표기(`071` 등)가 `404`인지는 Go가 정한다. `%` escape가 있으면 `400`이다. 목록의 Book ID만 canonical 양의 int64를 요구한다.
- `reviewUnitId`는 Compute가 만든 문자열이라 escape를 허용한다. 다만 `%2F`·`;`·`%25`는 앞단(Tomcat·Spring firewall)이 먼저 거절한다. 지금 발행되는 ID는 영문·숫자·`_`만 쓴다.
- 단건 조회는 query(빈 `?` 포함)와 본문을 받지 않는다. 목록은 `page`(0..2147483647, 기본 0)·`size`(1..100, 기본 20)를 한 번씩만 받고,
  ReviewUnit 목록만 `metricId`·`membershipRole`을 더 받는다. 근거 조회도 `page`·`size`를 받으며 할당 수를 센다. 빈 filter, 중복, 모르는 이름은 `400`이다.
- 내부 경로와 query가 256 byte를 넘으면 Go가 거절하는 요청이므로 보내지 않고 `400`으로 답한다.
- 호출은 한 번이다. 접수의 응답을 잃어도 다시 보내지 않으며 같은 키의 재시도는 호출자가 한다. 대기 중 Core Tx는 없다.

## 응답

- 성공(접수 `202`, 조회 `200`)은 계약의 모양과 요청한 자원(Run·Revision·Book·Metric·ReviewUnit·page/size)에 맞는지 모두 검사한 뒤 원문을 그대로 돌려준다.
  상한은 2 MiB(ADR-107)이고 자르지 않는다. 목록은 `total`로 계산한 개수와 `items` 수가 같아야 한다.
- 근거 응답은 할당마다 record 3개(`EXECUTION`, `FEE`, `VENUE_REPORTED_PNL` 순서)와 그 record들이 가리키는 원본 행이 빠짐없이 한 번씩 있는지,
  할당과 원본 행이 ID의 UTF-16 오름차순인지 검사한다. 할당 밖 근거는 `VENUE_POSITION_SUMMARY` 하나까지다.
  별칭은 `tra_…`/`ord_…`만 받으므로 원문 번호가 오면 넘기지 않는다. `DELETED`인데 `rawReparseAvailable`이 `true`여도 거절한다.
- ADR-106이 보내지 않는다고 정한 필드(`evidenceReference`, `grossTradingPnl` 등)와 모르는 필드는 계약 위반으로 본다. **Go가 필드를 추가하기 전에 Core를 먼저 배포해야 한다.**
- Run의 `failure.code`는 Context가 늘리는 목록이라 형식만 검사한다.

| Go 응답 | 공개 결과 |
|---|---|
| 공통: `400 REQUEST_INVALID`, `403 MEMBER_ACCESS_DENIED`, `404 RESOURCE_NOT_FOUND`, `410 RESOURCE_DELETED`, `500 INTERNAL_ERROR`, `503 AUTHORITY_UNAVAILABLE`·`TRADING_REVIEW_UNAVAILABLE`, `504 REQUEST_DEADLINE_EXCEEDED` | 원문 전달 |
| 접수만: `400 IDEMPOTENCY_KEY_INVALID`, `409 IDEMPOTENCY_PAYLOAD_CONFLICT`·`RESOURCE_STATE_CONFLICT`·`CONCURRENT_MODIFICATION`, `422 VERSION_UNAVAILABLE`·`INVALID_ANALYSIS_CONFIG`·`ANALYTICS_INPUT_UNAVAILABLE`·`ANALYSIS_TRADE_COUNT_EXCEEDED`, `503 RUN_TRADING_ANALYSIS_OUTCOME_UNKNOWN` | 원문 전달 |
| 결과 조회 6개만: `409 RESULT_NOT_AVAILABLE`(`retryable` true/false 모두) | 원문 전달 |
| 내부 `401`, `403 CALLER_NOT_ALLOWED`, 표에 없는 status·코드·메시지·`retryable`, 잘못된 모양·다른 자원·header 위반·2 MiB 초과, 연결 실패 | `502 UPSTREAM_SERVICE_ERROR` |
| 예산 초과 | `504 REQUEST_DEADLINE_EXCEEDED` |

메모리: client마다 동시 요청이 `maxInFlight`개이고 응답은 최대 2 MiB이므로, 켠 operation 수 × `maxInFlight` × 2 MiB가 본문 버퍼의 상한이다.
검증 중에는 본문을 문자열로 한 번 더 들고 있어 그 이상을 쓴다. 실제 heap은 측정하지 않았다.

## 검증

### 근거 조회 추가 (2026-12-28)

Windows에서 실행했다. CI(Linux)는 아직 실행하지 않았다.

- 모듈 경계 검사와 `:app:bootJar`, 앱을 뺀 모든 모듈의 시험 665개가 통과했다.
- 앱 시험 304개는 이 PC에서 한 번의 실행으로 모두 통과하지 못했다. 마지막 전체 실행은 303개 통과, 1개 실패다. 실패 원인은 IPv4 `listen` 오류(`WinError 10014`)이고,
  해당 클래스(`OwnerQueryPreparationTest`, 54개)를 최신 main 위에서 따로 실행하면 통과한다. 소켓 재시도 설정은 앞과 같이 저장소 밖에 두었다.
- 두 실행을 합치면 시험 969개, 건너뜀 0, PostgreSQL 시험 213개다.
- 응답 검사(`AnalysisResponseDecoderTest`): 근거 표본에서 빠지거나 겹친 행, 다른 행을 가리키는 record, 순서·개수·범위 위반을 하나씩 넣어 거절을 확인했다.
  표본은 Context 공개 schema와 대조했다. Go handler가 실제로 만든 응답 2개(최소·전체)도 이 검사를 통과했다. Go 응답 대조는 저장소 밖에서 한 번 실행했다.
- 권한 컬럼 9개의 상호 격리(`PostgresMemberAuthorityTest`). 앞의 8개 컬럼만 있는 DB에서는 그 8개만 판정하고 근거 조회는 거절한다.
- 코드 28곳과 SQL 2곳에 결함을 하나씩 넣었고 30개 모두 시험에서 실패했다.

### 먼저 넣은 8개 (2026-12-27)

Windows에서 실행했다. 이후 [PR의 CI](https://github.com/refinvest-dev/core-api/pull/219)(Linux)도 통과했다.

- 전체: `verifyAggregateModuleBoundaries`·`test`·`:app:bootJar` 통과. `scripts/verify-test-results.py --require-postgres` 결과는
  시험 968개, 실패 0, 건너뜀 0, PostgreSQL 시험 213개다.
- 이 PC는 IPv4 `bind`·`listen`·`connect`가 무작위로 실패한다(`WinError 10014`, Python에서도 같다). 그 호출만 재시도하는 JVM 설정을 저장소 밖에 두고 실행했다.
- 응답 검사(`AnalysisResponseDecoderTest`): 표본의 모든 객체에서 필드 제거·추가·`null`을 하나씩 넣어 거절을 확인했다. 표본은 Context 공개 schema와 대조했다.
- HTTPS client(`AnalysisHttpClientTest`), 서비스(`ProxyAnalysisServiceTest`), 컨트롤러와 필터(`AnalysisProxyControllerTest`), 위임(`IssueAnalysisDelegationServiceTest`).
- Boot 선택·인증·CSRF(`OwnerQueryBootTest`), operation별 서명(`OwnerQueryPreparationTest`), 종료 drain(`OwnerQueryRuntimeTest`).
- 권한 컬럼 8개의 상호 격리와 접수 잠금 함수(`PostgresMemberAuthorityTest`).
- 결함 25개를 넣어 24개가 시험에서 실패했다. 나머지 하나는 접수 본문의 크기 검사를 지운 것으로, `AnalysisRequest.Admit`이 같은 상한을 다시 검사해 결과가 같다.

기존 보안 응답도 고쳤다. 401 `AUTHENTICATION_REQUIRED`와 403 `CSRF_VALIDATION_FAILED`는 `/trading-`으로 시작하는 경로에만 쓰여,
`/ledger-revisions/` 아래의 접수에는 계약과 다른 코드가 나갔다.

## 켜기 전에 남은 일

이 변경은 격리 구현이며 실제 서비스 수용이나 운영 인계가 아니다.

- 근거 조회의 실제 Core→Go 연결 시험. 업로드한 CSV 행과 응답의 일치, 원본 삭제 뒤의 조회, 권위와 삭제의 경합을 확인해야 한다(ADR-108).
  먼저 넣은 8개는 [로컬 연결 시험](https://github.com/refinvest-dev/integration/blob/cc995ce/docs/analysis-main-e2e.md)을 통과했다. 이것도 운영 활성화는 아니다.
- 접수는 결과 조회의 실제 수용, 정규화 결과 V2, Worker·발행, 삭제 연동, 거래 수 한도 확정, 동시성 수용 뒤에 켠다. 근거 조회는 접수의 조건이 아니다.
- Auth DDL 적용과 권한 부여, 운영 설정, 2 MiB 응답이 겹칠 때의 heap 측정.
- 일부 인스턴스만 켠 혼합 배포는 부팅에서 막을 수 없다. 운영 조건으로 남긴다.
