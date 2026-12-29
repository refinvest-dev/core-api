# AI_AGENT.md — 에이전트 작업 워크플로우

> **Analysis 접수.** [ADR-102](docs/trading-review/analysis/TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md)는 접수·실행 상태·목록의 전용 위임, 실행 동일성, 재호출과
> 최신 포인터, 분석 VersionSet hash를 확정했다. 결과 조회 1차(Review·Metric·ReviewUnit 목록·상세)는
> [ADR-106](docs/trading-review/analysis/TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md)이, 거래의 근거 조회는 [ADR-108](docs/trading-review/analysis/TRADING_REVIEW_UNIT_EVIDENCE_POLICY.md)이 채택했다.
> 분석 결과 V2, 거래 수 한도와 pair 목록 조회는 [ADR-107](docs/trading-review/analysis/TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md)이 정한다.
> 정규화 결과 V2 활성화와 이 조회들의 구현·수용이 접수의 선행 조건이며 구현은 후속이다. Compute 제출 전 준비 단계의 계약은
> [ADR-105](docs/trading-review/analysis/TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md)가 정한다(Analytics 실행 자원의 실제 부재는 Compute의 Run 삭제 operation으로 정하며 구현은 후속).

> **LedgerRevision 조회.** [ADR-103](docs/trading-review/ledger/TRADING_REVIEW_LEDGER_READ_POLICY.md)은 목록·단건 GET의 전용 위임, 발행 때 고정한
> 자료만 쓰는 응답, 가시성과 정렬을 채택했다. 공개·내부 OpenAPI와 Member Authority에 반영했으며 구현·수용은 후속이다.
> evidence와 ADR-077의 나머지 후보는 DRAFT다.

> **ImportSession 삭제.** [ADR-100](docs/trading-review/deletion/TRADING_REVIEW_DELETE_IMPORT_SESSION_POLICY.md)은 전용 위임, ACTIVE 부모 조건, 원 키 복구,
> 종속 Revision 범위와 실제 부재 완료 기준을 확정했다. 공개·내부 OpenAPI와 Member Authority에 반영했으며 저장 설계·구현·수용은 후속이다.

> **ImportSession 검증 접수.** [ADR-099](docs/trading-review/import/TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md)는 전용 위임, Session에 고정한
> VersionSet·terms 사용, 원 요청 replay와 원자 접수를 채택했다. 공개·내부 OpenAPI와 Member Authority에 반영했으며 구현·Worker·운영 수용은 후속이며
> ADR-076의 나머지 후보는 DRAFT다. 재시도 접수는 [ADR-110](docs/trading-review/import/TRADING_REVIEW_IMPORT_RETRY_POLICY.md)이 정한다.

> **삭제 전환 정책.** [ADR-097](docs/trading-review/deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)은 Raw-only → ImportSession 구현 순서,
> 두 경로의 기존 영수증 호환과 공유 Core 삭제 Worker 종료 전의 인계 조건을 확정했다. 내부 wire·구현·운영 검증은 후속이다.

> [ADR-096 Account 삭제](docs/trading-review/deletion/TRADING_REVIEW_DELETE_ACCOUNT_POLICY.md)의 차단, 하위 Book 정리와
> 전체 live 부재 판정을 적용한다. 기존 Book DELETE 접수는 ADR-094를 따른다.

> **Import Artifact 업로드.** [ADR-095](docs/trading-review/import/TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md)의 전용 위임,
> 파일을 읽기 전 권위 확인과 최종 등록 Tx 재검증, 기존 두 part 순서·filename·원 키 복구 정책을 따른다.
> 공개·내부 OpenAPI와 Member Authority에 반영했으며 실제 스트리밍 수용은 후속이다.

> [ADR-094 Book 삭제 접수](docs/trading-review/deletion/TRADING_REVIEW_DELETE_BOOK_POLICY.md)는 Go 위임의 ARCHIVED 허용,
> 전용 위임·Member 잠금·원 키 재호출과 Record·Analysis의 접수 원자성을 확정했다.
> OpenAPI와 Member authority에 반영했으며 기존 status GET 호환과 실제 삭제 검증은 후속이다.

> **ImportSession 목록 조회.** [ADR-093](docs/trading-review/import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)은 목록 GET 전용 위임·페이지·상위 Guard와 동일 스냅샷을 확정했다. 목록 wire와 Member authority에 반영했으며 응답 예산 측정과 runtime 검증은 후속이다.

> **ImportSession 단건 조회.** [ADR-092](docs/trading-review/import/TRADING_REVIEW_IMPORT_SESSION_READ_POLICY.md)은 단건 GET 전용 위임·현재 Member 확인·Go 소유권 조회와 Core 중계를 확정했다. 실제 HTTP/운영 수용은 후속이다.

> **Book 생성 정책.** [ADR-090](docs/trading-review/account-book/TRADING_REVIEW_CREATE_BOOK_POLICY.md)은 CreateBook 전용 위임·Member commit 검증·상위 Guard·같은 키 재호출과 레거시 timezone 보존을 채택했다. 실제 권한·HTTP·DB 인계는 후속이다.

> **Account 생성 정책:** [ADR-089](docs/trading-review/account-book/TRADING_REVIEW_CREATE_ACCOUNT_POLICY.md)은 CreateAccount 전용 위임, Member 차단과 commit 순서, 같은 키 복구·오류를 채택했다. 실제 권한/Tx·Core→Go 중계·DB 인계는 후속이다.

> **Owner Query 보안 정책:** [ADR-086](docs/trading-review/access/TRADING_REVIEW_OWNER_QUERY_AUTH_POLICY.md)은 Account·Book metadata 단건 GET 두 개의
> 서비스 인증·RS256 위임/TTL·현재 Member authority·오류 중계·키 운영 원칙을 채택했다. ADR-074 전체·목록/쓰기·Worker 권한은
> 별도이며 production issuer/권위 state·Go HTTP·운영 수용은 미완료다. 기존 DRAFT 표기로 이 좁은 채택을 재승인하지 않는다.

> **Account 목록 정책:** [ADR-087](docs/trading-review/account-book/TRADING_REVIEW_ACCOUNT_LIST_POLICY.md)은 기존 audience 아래 목록 전용 scope/operation 허용·page/size·삭제 가시성·응답/오류·상한을 채택했다. 단건 read scope·Book 목록/쓰기 권한을 확대하지 않으며 [wire/consumer 상세](docs/trading-review/account-book/TRADING_REVIEW_ACCOUNT_LIST_WIRE_CONTRACT.md)는 정적으로 반영했으며 consumer/runtime 구현·실제 수용은 후속이다. 과거 DRAFT로 재승인하지 않는다.

> **Import 생성 정책:** [ADR-084](docs/trading-review/import/TRADING_REVIEW_IMPORT_CREATE_POLICY.md)는 Create 한정 pin/원 replay·scalar 100·ACTIVE parent·동일 Tx 보장을 채택했다. 신규 승인 profile의 hash·초기 Normalization 범위·terms snapshot·원 승인 출처는 [ADR-085/Versioning §2.2](docs/trading-review/TRADING_VERSIONING.md#22-신규-import-normalization-pin-hash-규칙)로 확정했다. [신규 hash 고정 vector](fixtures/trading-import-pins/README.md)와 Node/Python 독립 검증을 따르되 실제 registry/배포 지원과 구분한다. 기존 legacy/계산 hash는 유지하며 ADR-076 전체·Validate/Retry·HTTP/운영 구현은 별도다.

> **Book 목록 정책:** [ADR-088](docs/trading-review/account-book/TRADING_REVIEW_BOOK_LIST_POLICY.md)은 Book 목록 전용 scope/operation·입력·9필드 응답/상한·parent404/410·수명을 채택했다. [wire/consumer 상세](docs/trading-review/account-book/TRADING_REVIEW_BOOK_LIST_WIRE_CONTRACT.md)는 정적으로 반영했으며 실제 issuer/authority·HTTP/Main·BL-A/운영 수용은 후속이다. 단건/Account 목록 권한을 상속하지 않고 과거 DRAFT로 재승인하지 않는다.

> **Book metadata 정책:** [ADR-083](docs/trading-review/account-book/TRADING_REVIEW_BOOK_METADATA_POLICY.md)은 ARCHIVED parent/Book의 GetBook/ListBooks metadata 조회만 채택했다. 생성·replay·삭제·grant 및 ADR-074/075 전체로 확대하지 않는다. 실제 구현/consumer·HTTP·운영 수용은 별도다.

> Trading Review는 ADR-072와 [서비스 경계](docs/trading-review/TRADING_REVIEW_SERVICE_BOUNDARY.md)를 먼저 읽는다.
> 새 Go 구현 규칙은 Go 저장소 AGENTS.md/ARCHITECTURE.md를 따른다.

`AGENTS.md`를 먼저 읽었다는 전제로 작성한다. 이 문서는 "무엇을" 만들지가 아니라 "어떻게" 작업을 진행할지를 다룬다.

---

## 1. 작업 시작 전 체크리스트

새 작업(이슈/티켓)을 받으면 다음을 순서대로 확인한다.

1. **어느 레포의 작업인가?** — `core`(인증/Strategy/Backtest), `trading-review`(Go 업무/API/Worker), `compute`(계산/데이터 적재), `web`(UI), `context`(정본), `integration`(조합/E2E)인지 먼저 구분한다. 하나의 기능이 여러 레포에 걸치는 경우(예: 새 Condition Type 추가)가 흔하므로, 영향받는 레포를 전부 나열한 뒤 시작한다.
2. **`docs/DECISIONS.md`에 관련 ADR이 있는가?** — 있다면 그 결정을 따른다. 결정과 다르게 구현해야 할 이유가 있다면, 코드를 먼저 바꾸지 말고 ADR을 수정하는 PR을 먼저 제안한다.
3. **`docs/DOMAIN.md`의 관련 Aggregate 불변식을 확인한다.** — 특히 Strategy/BacktestRun의 상태 전이 규칙을 위반하지 않는지 확인한다.
4. **Trading Review 작업인가?** — `docs/trading-review/TRADING_REVIEW.md`의 product scope, capability, provenance와 version 경계를 확인한다. Binance One-way reconstruction 구현/fixture라면 `docs/trading-review/TRADING_RECONSTRUCTION.md`의 상태 전이, 보존식, tolerance와 expected result도 적용한다. 초기 Behavior Metric analytics 구현/fixture라면 `docs/trading-review/TRADING_ANALYTICS.md`의 population, relation, comparison, status와 boundary expected result를 적용한다.
   artifact 저장·조회·log·삭제·backup·재처리 경계를 다루면 `docs/trading-review/TRADING_DATA_LIFECYCLE.md`의 pinned
   policy, deletion generation/state와 `TR-I14`~`TR-I24`도 적용한다. Adapter/schema/reconstruction/Metric/Finding
   version 변경, 과거 데이터 재처리, lineage 또는 trend compatibility를 다루면
   `docs/trading-review/TRADING_VERSIONING.md`와 `TR-I25`~`TR-I38`을 적용한다.
   Trading Review 구현, fixture 또는 E2E라면 `docs/trading-review/TRADING_REVIEW_ACCEPTANCE.md`의 Scenario ID와 상태 전이,
   idempotency, outcome, evidence 및 service ownership assertion도 적용한다.
   Trading Review public/internal API, persistence, orchestration 구현이면 `docs/trading-review/TRADING_REVIEW_API.md`,
   `docs/trading-review/TRADING_REVIEW_PERSISTENCE.md`와 ADR-063의 upload, polling, ownership, durable dispatch, large payload와
   transaction 경계를 적용한다. 정확한 wire schema는 두 OpenAPI를 추측 없이 사용한다.
5. **Core↔Go 또는 Core/Go↔Compute 경계를 넘는 변경인가?** — API 계약(`system` 레포의 OpenAPI 스펙)이 바뀌어야 한다면, 계약을 먼저 수정하고 두 레포에 각각 반영한다. 한쪽 레포만 보고 임의로 응답 필드를 추측해 구현하지 않는다.

## 2. Core (Kotlin + Spring Boot) 작업 규칙

- 패키지 구조는 `docs/ARCHITECTURE.md` §2의 모듈 경계를 따른다. `strategy`, `backtest`(오케스트레이션), `asset`, `user`, `subscription` 모듈 간 직접 참조 대신 각 모듈이 노출하는 Application Service를 통해서만 상호작용한다.
- Core의 Compute 호출은 backtest/asset의 adapter에 둔다. Trading Review 계산 위임은 Go가 담당한다. 기존 Core tradingreview는 이관 시 비활성화하며 새 업무를 추가하지 않는다. Core의 중계가 Go 업무 권한 검증을 대체하지 않는다.
- Core의 백테스트 실행 엔드포인트(Web이 호출하는 public API, `openapi/core-api.yaml`의 `POST /strategy-versions/{versionId}/backtests`)는 **비동기**다. 요청 즉시 `BacktestRun(status=PENDING)`을 반환하고, 실제 계산은 `backtest` 모듈이 Compute의 내부 API(`docs/ARCHITECTURE.md` §6, `POST /backtests`)에 위임한 뒤 상태를 폴링해 갱신한다. 절대 이 엔드포인트를 동기로 만들지 않는다 (Compute 응답을 기다리며 커넥션을 오래 잡고 있지 않는다).
- DSL 관련 필드(Condition, Signal Asset 등)는 `docs/GLOSSARY.md`의 네이밍을 그대로 코드 식별자로 사용한다. 임의로 축약하거나 다른 용어로 바꾸지 않는다.
- 테스트: Aggregate 불변식(예: "Primary Signal Asset은 정확히 1개") 위반 시나리오를 반드시 실패 테스트로 커버한다.

## 3. Compute (Python + FastAPI) 작업 규칙

- **Backtest Engine**, **Market Data Ingestion**, **Trading Review**는 같은 레포 안이라도 명확히 분리된 모듈/패키지로 유지한다 (`engine/`, `ingestion/`, `trading_review/`). Ingestion 실패가 Engine에 영향을 주면 안 된다.
- 시계열 계산(Return, Change, Relative, Lag)은 `docs/DECISIONS.md` **ADR-003(4대 Temporal Rule)**을 그대로 구현한다 — 이 규칙은 이 서비스의 핵심 계약이므로 임의로 최적화하며 규칙을 변형하지 않는다. 특히 Cross-Calendar Metric Anchor Rule(**ADR-004**)을 건드리는 변경은 반드시 해당 ADR을 함께 갱신한다.
- Dataset은 항상 **Immutable Snapshot**을 참조해서 계산한다. Ingestion이 만든 최신 스냅샷을 실행 중인 백테스트가 참조하다가 중간에 갱신되는 일이 없도록 스냅샷 ID를 파라미터로 명시적으로 받는다.
- 벡터화 연산(pandas/polars)을 사용하되, Point-in-Time Correctness를 해치는 방식(예: 전체 시계열을 미리 로드해두고 미래 인덱스에 실수로 접근하는 패턴)을 피하기 위해 계산 함수는 항상 "이 시점까지 확정된 데이터"만 인자로 받도록 설계한다.
- Compute는 외부에 인증 없이 노출하지 않는다. Core(기존 업무)와 Go(Trading Review)가 호출하는 내부망 서비스로 취급한다. Compute table은 두 호출자가 직접 수정하지 않는다.

## 4. Web (Next.js) 작업 규칙

- 초기 Core API를 호출한다(`openapi/core-api.yaml`). 향후 Gateway 전환은 별도 계약으로 연결한다. Compute의 존재를 프론트가 알 필요가 없다.
- 백테스트 결과 대기는 **폴링**(2~3초 간격)으로 구현한다. WebSocket 등 실시간 채널은 지금 도입하지 않는다.
- Strategy Builder는 Progressive Disclosure(Level 1 → 2 → 3) 구조를 그대로 UI 상태로 반영한다. Level 3(Relative/Lag/Cross-Market)를 처음부터 노출하지 않는다.
- 차트는 `docs/ARCHITECTURE.md` §5에 명시된 라이브러리 선택을 따른다.

## 5. PR 작성 시 확인할 것

- `.github/pull_request_template.md`와 AGENTS.md의 PR 본문 형식을 따른다.
  Summary/Changes만 필수이며 제목은 영어 H2, 본문은 한국어로 작성한다.
  그 외 항목은 이번 변경의 검토에 필요한 내용이 있을 때만 추가하고 같은 설명을 반복하지 않는다.

- 기존 ADR과의 충돌이나 새 결정이 있으면 해당 변경과 근거를 명시한다.
- Core↔Compute API 계약을 바꿨다면 `system` 레포의 OpenAPI 스펙도 같은 PR 세트에 포함한다(레포가 다르더라도 PR 설명에 서로 링크).
- Determinism에 영향을 주면 변경 의미와 필요한 마이그레이션 계획을 명시한다. 영향 없는 PR에 동일 문구를 반복하지 않는다.

## 6. 모호할 때

스펙에 없는 엣지 케이스를 만나면, 영향 범위에 따라 다르게 대응한다.

- **계산 엔진 핵심 로직**(Temporal Rule, Signal/Lag/Execution 판정, Determinism, Missing Session 처리 등 `docs/DECISIONS.md` ADR-002~010이 다루는 영역)에 영향을 준다면 — 임의로 구현을 정하지 않는다. 우선순위 기준(아래)으로 가장 타당한 안을 스스로 도출하되, **코드를 병합하기 전에** `docs/DECISIONS.md`에 그 판단과 근거를 담은 ADR 초안을 추가하고 사람의 리뷰를 요청한다. 여기서는 잘못된 기본값이 조용히 틀린 백테스트 결과로 이어질 수 있기 때문에 신중함이 우선한다.
- **그 외 영역**(API 필드 명명 세부사항, 에러 메시지 문구, 내부 함수 분리 방식 등 정정 비용이 낮은 결정)은 아래 우선순위 기준으로 스스로 판단해 진행하고, PR 설명에 어떤 근거로 그렇게 정했는지만 남긴다. 매번 멈추고 확인을 구하지 않는다.

이 서비스의 우선순위는 **Data Correctness > Temporal Correctness > Execution Correctness > Statistical Interpretation > Research UX > Feature Count** 순이다. 트레이드오프가 생기면 이 순서를 기준으로 판단한다.

## 7. Trading Review 현재 작업 규칙

- 현재 우선순위는 `docs/ROADMAP.md`의 TR-0이며 실제 Binance Trade/Position History fixture package로 ADR-058의 입력 계약과 reconciliation을 먼저 검증한다.
- 구현과 harness fixture는 `docs/DOMAIN.md`의 `TR-I01`~`TR-I42` 중 적용되는 불변식과 expected result를 명시한다.
- provider row를 조용히 버리거나 불완전한 position episode를 완성했다고 추정하지 않는다.
- 같은 `LedgerRevision + Reconstruction/Metric/Finding versions + AnalysisConfig`는 같은 결과를 내야 한다.
- Finding은 source row까지 provenance를 제공하고, 행동과 결과 사이의 인과관계나 심리 상태를 단정하지 않는다.
- Backtest `Asset`/`Trade`와 Trading Review `Instrument`/`TradingRecord`/`ReviewUnit`은 별도 타입이다.
- ADR-058로 확정한 identity/timezone/mode/reconciliation 의미와 ADR-061의 retention/deletion 경계는
  구현에 사용하되, TR-0에 남은 fixture 검증이 끝나기 전에는 persistence/OpenAPI를 추측해 고정하지 않는다.
- ADR-059와 `docs/trading-review/TRADING_RECONSTRUCTION.md`의 signed state machine, allocation, failure/status, manifest hash 규칙을 구현자 재량으로 바꾸지 않는다. Golden fixture는 scenario expected field와 TR-I07~TR-I10 보존 결과를 함께 명시한다.
- ADR-060과 `docs/trading-review/TRADING_ANALYTICS.md`의 outcome, window, comparison group, capability/status 우선순위,
  sample threshold와 evidence 규칙을 구현자 재량으로 바꾸지 않는다. Analytics fixture는 28개 boundary
  scenario의 population/membership/intermediate/status/result를 별도 해석 없이 옮긴다.
- ADR-061과 `docs/trading-review/TRADING_DATA_LIFECYCLE.md`의 raw TTL, evidence masking, 삭제 scope/state/SLA,
  deletion generation, log/AI/backup 경계를 설정으로 완화하거나 immutable ledger를 영구 보관 근거로 쓰지 않는다.
- ADR-062와 `docs/trading-review/TRADING_VERSIONING.md`의 exact compatibility, 새 Revision/Run, idempotency, lineage,
  completed-only publication과 deterministic hash를 적용한다. 새 version 배포·결과 조회를 기존 결과의 자동
  재처리 trigger로 사용하거나 unavailable version을 가까운 version으로 대체하지 않는다.
- ADR-070의 V2 Normalization `analyticsInputSupplement`는 Compute가 직접 생성하고 Go가 독립 검증 후 새 Revision에 불변 저장한다. Analytics 입력을 만들 때 누락 근거·배분 금액을 canonical record에서 추정하거나 0으로 채우지 않는다.
- `docs/trading-review/TRADING_REVIEW_ACCEPTANCE.md`의 Scenario ID는 Integration/PR evidence에서 그대로 사용하고,
  `FIXTURE_PLANNED`를 실제 fixture 없이 검증 완료로 표시하지 않는다. AcceptanceOutcome을 Aggregate status나
  HTTP status로 구현하지 않는다.
- ADR-063의 public Core multipart upload, 명시적 validation, Core 중계→Go durable dispatch→Compute polling,
  opaque terminal payload/ack와 generation/hash 검증을 callback/direct Web→Compute 흐름으로 바꾸지 않는다.
  persistence 구현은 `TRADING_REVIEW_PERSISTENCE.md`의 논리 constraint를 실제 schema/transaction으로 강제한다.

## 8. Trading Review Go 작업 라우팅

- 제품 계약은 context, Go 계층/패키지/조립은 Go 저장소, 실행 조합은 integration이 소유한다.
- 기존 Trading Review 문서의 Core actor는 서비스 경계의 역할 대응 규칙으로 읽는다. wire/hash 입력은 바꾸지 않는다.
- 기존 Kotlin 구현은 이관 비교 근거이며 Go 코드를 Core 소스나 Gradle 모듈 안에 추가하지 않는다.
- snapshot/fixture 전파와 Go 포함 증적은 별도 gate다. 문서 변경 후 기존 동기화가 통과했다고 가정하지 않는다.
- Workflow 재처리 계약은 [ADR-079/WP01~04](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_CONTRACT_DRAFT.md)와
  [identity·child](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_IDENTITY_DRAFT.md)의 미채택 후보를 확인한다.
  요청 산출물·동기 실패와 durable Run·replay/retry·accepted Session 보존은 current wire와 구분한다.
  [Workflow HTTP](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_HTTP_DRAFT.md)·[DTO 후보](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_DTO_DRAFT.md)의
  기존 삭제 registry 재사용·재처리 profile/원 receipt/selector·retry/error Run 연결도 미채택 문서 모델이다.
  후속 [Reprocessing OpenAPI 후보](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_OPENAPI_DRAFT.md)의 public/internal YAML·정적 사례를 읽는다.
  synthetic schema 검사를 hash oracle·실제 HTTP/authority/consumer 지원·업무 구현 전환으로 해석하지 않는다.
  [Consumer/legacy 리뷰](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_CONSUMER_REVIEW_DRAFT.md)의 source 관측·실제 데이터 미조사·
  불명 pin/receipt·Web 중계·child별 projection 차이를 읽는다. 저장 데이터/legacy 의도를 추정해 자동 변환하지 않는다.
  후속 [① identity/hash 논의안](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_IDENTITY_POLICY_DRAFT.md)의 ownerId/ownerScope·신규 표현을
  기존 byte 호환성·정책 채택으로 보지 않는다. profile별로 중복 방지 경계를 나눠 legacy 충돌을 우회하지 않는다.
- [WR-G01~08](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_CONTRACT_ACCEPTANCE_DRAFT.md)의 schema/consumer·legacy/hash·
  child/물리 Tx·수명/실제 부재·authority/운영 수용 전에는 후보를 활성화하지 않는다.


## 재처리 채택 정책과 후속 설계

[ADR-080 채택 정책](docs/trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_POLICY.md)을 최신 정본으로 읽는다. ①~④ 동작 원칙은2026-11-15 명시 채택됐다.
정확 schema/code·request/receipt 비교·수명/삭제/key 재사용·profile/legacy 적용은 관련 구현 전에 문서 설계로 확정한다.
물리 table/Port·함수/파일은 확정한 의미/Tx·의존 경계 안에서 상세 설계·구현 검증으로 구체화한다.
채택 범위에 재승인을 요구하지 않는다. 과거 DRAFT의 미채택 표기는 이번 명시 채택을 취소하지 않으며 미결 상세·다른 ADR·업무 구현/활성화는 별도다.


ADR-080 후속 [request/receipt·No-Run 상세안](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_ADMISSION_CONTRACT_DRAFT.md)은
원 descriptor/facts·No-Run422 전용 code/schema와 기존 Run 참조 실패를 구분한다. [수명안](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_RECEIPT_RETENTION_DRAFT.md)의
30일/Book 매핑 수치는 명시 선택 대기다. 기존 원칙 채택을 취소/재승인하지 않으며 수명/consumer·실제 수용 전 업무 구현/활성화로 확대하지 않는다.


**현재 수명 상태(2026-11-15)**: [ADR-081 정본](docs/trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_RECEIPT_RETENTION.md)은
최소 원장 Book 수명·진단30일·삭제 후 최소 차단180일을 명시 확정했다. 과거 선택 대기 문구로 재승인을 요구하지 않는다.
관련 명시 삭제/현재 Guard·예약 공백 없는 전환·owner+operation key 차단을 유지하고 실제 저장/보안·clock/cleanup·경합/복원·업무 구현/활성화는 별도다.

## 재처리 request profile 검토 후보

[ADR-082 정본](docs/trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_REQUEST_PROFILE.md)은2026-11-16 재검토 후 명시 채택됐다. 신규 재처리 전용 versioned profile의 구조·시각·상한·압축/오류 정책을 따른다.
기존 profile/shared/legacy·ADR-080/081·원 hash/key/receipt는 유지한다. [wire 상세](docs/trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_WIRE_CONTRACT.md)의 endpoint 고정 profile·오류·Core 원문 중계와 [consumer 수용 계획](docs/trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_CONSUMER_ACCEPTANCE.md)을 따른다. DRAFT YAML/정적 검사는 실제 API/consumer·runtime 수용이 아니다.
과거 후보/검토 문구로 채택 원칙·수치의 재승인을 요구하지 않는다.

## ADR-082 채택 전 source 리뷰

[과거 리뷰](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_REQUEST_PROFILE_REVIEW_DRAFT.md)는 hash/DTO 관측 기록이다.
현재 규칙은 [정본](docs/trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_REQUEST_PROFILE.md)의 UTC Z·0 fraction 생략/비영6자리 입력이며 원 Config/hash의 자동 정규화·storage-driven int32 제한은 허용하지 않는다.
실제 producer/DTO/hash·inputIdentity/fingerprint 왕복과 HTTP/업무 수용은 별도 검증한다.

## ADR-082 요청 예산 검토

[예산 관측](docs/trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_REQUEST_BUDGET_REVIEW_DRAFT.md)의 기존200자·UTF8 bytes·map 개수·wire body/depth 차이를 유지한다.
신규 profile 상한은 채택됐고 모두 동시에 적용한다. Content-Encoding 생략/identity만 허용하며400/413/415와 business receipt를 구분한다.
synthetic 구조/byte 측정을 실제 caller/HTTP/메모리·업무/운영 수용으로 해석하지 않는다.
