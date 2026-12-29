# DECISIONS.md — Architecture & Domain Decision Records

이 문서는 지금까지 논의를 통해 확정한 결정을 ADR(Architecture Decision Record) 형식으로 기록한다. 각 ADR을 뒤집으려면 코드를 먼저 바꾸지 말고 이 문서를 먼저 갱신한다.

---

## ADR-001 — MVP Asset Universe 고정

**결정**: MVP는 5개 자산으로 제한한다(ADR-050에 따라 VIX 보류).

- Assets: `QQQ`, `SPY`, `TQQQ`, `SOXL`, `BTCUSDT`

일봉(Daily Bar)만 지원하며, Intraday 데이터는 다루지 않는다.

**이유**: 자산 수·데이터 빈도를 늘리는 것보다 "가설 → 백테스트 → 재검증" 루프의 정확성과 속도를 검증하는 게 MVP의 목표이기 때문. 데이터 비용/컴퓨트 비용도 이 범위에서 통제 가능하다.

**Alternatives considered**: 개별 미국 주식 전체 지원 — 기각. 진입장벽만 낮추고 검증해야 할 핵심 가치(Cross-Calendar 정합성, Determinism)와 무관하게 스코프만 키운다.

---

## ADR-002 — Primary Signal Asset은 항상 명시적으로 지정

**결정**: 하나의 전략은 정확히 하나의 **Primary Signal Asset**을 가진다. 이 값은 시스템이 자동으로 추론하지 않고 사용자가 Strategy Builder에서 항상 명시적으로 선택한다.

**이유**: `BTC.return(7) > QQQ.return(7)` 같은 Relative 조건에서 "첫 번째 Operand", "Execution Asset과 동일한 자산", "먼저 평가되는 자산" 등 여러 자동 추론 규칙이 가능했지만, 전부 DSL의 의미가 코드 구조나 입력 순서에 암묵적으로 의존하게 만든다는 문제가 있었다. 조건 순서를 바꿨을 뿐인데 백테스트 결과가 달라지는 버그를 원천 차단하기 위해 명시적 지정으로 확정한다.

**단일 자산 조건의 경우**: UI에서는 자동으로 채워주되(UX), 내부 도메인 모델에는 항상 명시적 값을 저장한다(Domain). Fallback 규칙("Signal Asset 미지정 시 첫 번째 Operand")은 안전장치로만 코드에 남기고, 실제로는 UI가 항상 강제하므로 정상 경로에서 발동하지 않는다.

**Condition에 등장하지 않는 자산을 Primary Signal Asset으로 지정하는 것도 허용한다** (예: `SIGNAL ASSET = BTCUSDT`, 조건은 `QQQ.change(5) > 0.20`). 다른 시장의 상태로 특정 자산의 진입 타이밍을 결정하는 것은 핵심 사용 사례이기 때문이다.

---

## ADR-003 — 4대 Temporal Rule 고정 계약

**결정**: 모든 시간 관련 계산은 다음 4가지 규칙으로 환원된다. 이 표는 Backtest Engine 구현의 최상위 계약이다.

| 요소 | 기준 |
|---|---|
| Metric Window (Return/Change/Lookback) | **Referenced Asset 자신의** Trading Session |
| Signal Timestamp | **Primary Signal Asset**의 Calendar |
| Lag / Holding Period(Exit) | **Primary Signal Asset**의 Signal Session |
| Execution (Entry/Exit 공통) | **Execution Asset**의 Next Available Session |

**이유**: Cross-Calendar(24/7 Crypto vs 거래일 기준 US Equity) 조건에서 "N일"이 어느 자산 기준인지 모호하면 재현 불가능한 백테스트가 된다. Metric 계산과 Signal 타이밍을 서로 다른 개념으로 분리한 것이 핵심이다 — `BTC.return(7) > QQQ.return(7)`에서 두 Return은 각자의 Calendar로 계산되지만, 이 조건이 만든 Signal이 "언제 발생한 것"으로 취급되는지는 오직 Primary Signal Asset 하나로 결정된다.

**Related**: ADR-002, ADR-004

---

## ADR-004 — Cross-Calendar Metric Anchor Rule

**결정**: Referenced Asset에 Signal Timestamp 시점의 세션이 존재하지 않으면, **Signal Timestamp 이전에 이미 확정되어 있는 가장 최근 완료 세션**을 기준으로 Metric을 계산한다. 미래 세션을 미리 참조하지 않는다.

예: BTC 토요일 신호 평가 시 QQQ는 토요일 세션이 없으므로, 직전 금요일 종가까지의 데이터로 `QQQ.return(7)`을 계산한다.

**이유**: Point-in-Time Correctness(Look-ahead Bias 방지)를 Cross-Calendar 상황에서도 예외 없이 지키기 위한 규칙. 이 규칙이 없으면 "가장 가까운 세션"을 과거/미래 중 어느 쪽으로 찾을지가 구현자마다 달라질 수 있다.

---

## ADR-005 — Missing Session은 Fail-fast, 임의 보정 금지

**결정**: 예상되는 세션(Expected Session)에 데이터가 없으면 이전 가격 복제, 선형 보간, 임의 가격 추정 등 어떤 형태의 보정도 하지 않고 **백테스트를 중단**하며 오류를 표시한다. 정상적인 Calendar 차이(예: QQQ의 토요일)는 Missing Data가 아니므로 이 규칙의 대상이 아니다.

Primary Signal Asset의 결측은 특히 엄격하게 처리한다 — Signal Calendar 자체를 신뢰할 수 없게 만들기 때문이다.

**이유**: 어떤 형태든 임의 보정은 Determinism과 정확성 신뢰를 동시에 훼손한다. 사용자에게 "정확하지만 때때로 실패하는" 도구가 "항상 답을 주지만 가끔 틀린" 도구보다 이 서비스의 포지셔닝(연구 도구, 신뢰 기반)에 맞다.

**차트 렌더링과의 관계**: 차트에서 시각적으로 값을 이어 그리는 방식(interpolation)은 순수한 렌더링 정책이며 이 ADR의 대상이 아니다(Data Explorer는 별도 정책 적용 가능). 백테스트 계산에만 이 규칙이 강제된다.

**Fatal Error 종류** (Backtest Engine이 실행을 중단하는 경우, `openapi/compute-api.yaml`의 `FatalErrorCode`와 동일):
```text
MISSING_REQUIRED_DATA        # 이 ADR의 대상 — 예상 세션 결측
DATASET_CORRUPTION
CALENDAR_RESOLUTION_FAILED
PRICE_DATA_MISSING
DSL_INVALID                  # 실행 전 Validation 단계에서 걸러짐 (Job을 큐에 넣지 않고 즉시 실패)
```
이 중 `DSL_INVALID`만 실행 전(pre-flight) 검증이고, 나머지 4종은 실행 중 데이터 접근 시점에 발생한다. 반대로 Signal/Trade가 0건인 것은 오류가 아니라 **정상 완료**다(ADR-006).

---

## ADR-006 — Zero Trades와 Low Sample Warning은 별도로 처리

**결정**:
- Trade Count < 10 → **Low Sample Warning** 표시 (`⚠ Only N trades occurred. Performance statistics may not be statistically meaningful.`)
- Trade Count = 0 → 별도 **Empty State**로 처리. 백테스트는 정상 완료하되 전략 성과 지표는 `null`로 보존하고, Win Rate/Sharpe/Profit Factor 등을 `0`으로 표시하지 않고 "조건을 충족한 신호가 한 번도 발생하지 않았습니다"라는 안내로 대체한다.

**이유**: 0으로 나누는 연산(Win Rate = 승리 거래 / 전체 거래)을 그대로 노출하면 오해를 부르는 숫자(`Win Rate: 0%`처럼 "전략이 항상 실패했다"는 잘못된 인상)가 나갈 수 있다.

---

## ADR-007 — Benchmark 정책: Execution Asset이 Primary

**결정**:
- Primary Benchmark = **Execution Asset Buy & Hold**
- Secondary Reference = **Signal Asset Buy & Hold** (Cross-Market 전략에서만 참고용으로 별도 표시)

Signal Asset을 Primary Benchmark로 사용하지 않는다.

**이유**: "같은 자산을 그냥 들고 있는 것보다 전략이 나았는가"(Execution Asset 기준)와 "신호를 준 시장 자체보다 나았는가"(Signal Asset 기준)는 서로 다른 질문이며, 전자가 실제 투자 의사결정에 더 직접적으로 연결된다.

---

## ADR-008 — Exit은 MVP에서 Time-based만 지원

**결정**: `HOLD N signal_sessions` 형태의 Time-based Exit만 지원한다. Condition-based Exit(`EXIT WHEN RSI > 50` 등)은 지원하지 않으며 **Phase 5**(`docs/ROADMAP.md` — Portfolio & Commercialization)에서 재검토한다.

**이유**: Condition-based Exit을 포함하면 Exit Priority, Multiple Exit Condition 결합, Entry/Exit 동시 발생 처리, Position State 관리 등으로 DSL 복잡도가 급증한다. MVP는 "Entry Condition → 고정 보유 기간 → Outcome"이라는 단순한 형태를 빠르게 검증하는 것을 우선한다.

---

## ADR-009 — Duplicate Entry Signal은 무시(Ignore)

**결정**: 이미 포지션을 보유한 상태에서 새 Entry Signal이 발생하면 무시한다. Queue에 쌓지 않고, 기존 포지션을 강제로 교체하지도 않는다.

**포지션 모델**: Long Only, Single Active Position, 100% Capital Allocation. Short/Multi-position/Portfolio Allocation은 MVP 범위 밖(Phase 5 이후 검토).

**이유**: Determinism을 위해 포지션 상태 전이를 하나의 규칙으로 고정할 필요가 있다. Queue 기반 처리나 조건부 교체는 각각 별도의 정책 결정(우선순위, 타임아웃 등)을 요구해 MVP 범위를 벗어난다.

---

## ADR-010 — Dataset Snapshot & Backtest Determinism Contract

**결정**: 백테스트에 사용한 정규화 데이터는 **Immutable Dataset Snapshot**으로 저장한다. Backtest Result에는 `Dataset Snapshot ID`, `Strategy Version`, `Engine Version`, `Fee/Slippage Model`을 함께 기록한다. 동일한 4가지 입력이면 항상 동일한 결과가 나와야 한다(Determinism Contract).

체결 규칙: `Reference Price = Execution Session Open`, Slippage/Fee는 고정 비율(매수 `Open × (1 + Slippage)`, 매도 `Open × (1 - Slippage)`). Intraday 체결 시뮬레이션(VWAP, Limit Order 등)은 지원하지 않는다.

**이유**: Adjusted Price는 배당/분할 등으로 벤더 측에서 소급 변경(Restatement)될 수 있어, "현재 API 응답"만으로는 재현성을 보장할 수 없다. 스냅샷을 고정해야 "3개월 전에 실행한 백테스트를 지금 다시 열어도 같은 결과가 나온다"를 보장할 수 있다.

---

## ADR-011 — Regulatory Positioning: 연구·시뮬레이션 도구

**결정**: 서비스는 "과거 데이터에 대한 연구·시뮬레이션 도구"로 포지셔닝하며 투자 추천을 제공하지 않는다. 결과 화면 문구는 항상 과거형/조건형으로 표현한다.

```text
❌ 이 전략은 돈을 벌 수 있습니다 / 좋은 전략입니다
✅ 선택한 과거 기간에서 해당 조건은 다음과 같은 결과를 보였습니다.
```

유료 플랜 출시 전 자본시장법·유사투자자문업 해당 여부에 대한 법률 검토를 진행한다(코드 작업과 별개의 트랙).

**이유**: 백테스트 결과의 상업적 제공이 국내 규제상 어떤 범주에 해당하는지는 별도 법률 검토가 필요한 영역이며, 최소한 제품 문구 수준에서 확정적 수익 예측 표현을 배제해 리스크를 낮춘다.

---

## ADR-012 — 기술 스택 및 레포/컨테이너 구조

**결정**:

| 레포 | 스택 | 역할 |
|---|---|---|
| `core-api` | Kotlin + Spring Boot | Core Server (도메인/API) |
| `compute-api` | Python + FastAPI | Compute (Backtest Engine + Data Ingestion) |
| `web` | Next.js + TypeScript | 프론트엔드 |
| `context` | 문서 전용 | 이 문서들 + Core↔Compute OpenAPI 계약 |

- 4개 레포, 4개 컨테이너로 분리한다.
- **DB는 단일 Postgres를 공유**하되 테이블 소유권을 문서(`docs/ARCHITECTURE.md` §4)로 명확히 구분한다. 서비스별 물리 DB 분리는 하지 않는다.
- Core↔Compute 통신은 **REST + 비동기 폴링**이다. Compute는 백테스트 요청을 즉시 accept(202)하고 내부 큐/워커로 처리하며, Core는 상태를 폴링한다. WebSocket/이벤트 브로커는 지금 도입하지 않는다.
- Web은 Compute를 직접 호출하지 않는다. 항상 Core를 거친다.

**이유**:
- Kotlin은 도메인 로직(유저/전략/구독/사용량 제한)의 타입 안전성과 트랜잭션 관리에 강점이 있다.
- Python은 시계열 벡터 연산(Cross-Calendar 정렬, Metric 계산) 생태계가 압도적으로 유리하다.
- 백테스트는 동기 처리하기엔 무거울 수 있어(10년치 일봉 × Cross-Calendar 조인) 비동기로 분리해야 API 서버가 블로킹되지 않는다.
- DB 물리 분리는 지금 데이터 볼륨(5개 자산 × 일봉)에서 얻는 이득보다 운영 복잡도가 커서 보류한다. 테이블 소유권만 코드 리뷰 규칙으로 강제한다.

**Alternatives considered**: DB도 서비스별로 완전 분리(참고 아키텍처 패턴) — 검토했으나 이번 프로젝트는 데이터 볼륨이 작고 팀 규모도 작아 오버엔지니어링으로 판단, 보류. 향후 트래픽/팀 규모가 커지면 재검토(§ Revisit 참고).

**Revisit 조건**: Compute가 다루는 참조 데이터(Asset/Calendar/Snapshot) 볼륨이 커지거나, Core/Compute를 서로 다른 팀이 전담하게 되면 DB 분리를 다시 검토한다.

---

## ADR-013 — StrategyVersion은 생성 후 불변

**결정**: Strategy는 여러 개의 **StrategyVersion**(불변 엔터티)을 가진다. 사용자가 조건을 수정하면 기존 버전을 덮어쓰지 않고 새 버전을 생성한다. 백테스트는 항상 특정 StrategyVersion을 참조한다.

**이유**: ADR-010의 Determinism Contract가 성립하려면 "Strategy Version"이 시간에 따라 바뀌지 않는 고정된 참조여야 한다. 참고 프로젝트의 자연어 파싱 확인 흐름과 달리 이 서비스는 Form+Block UI로 직접 조건을 구성하므로, 별도의 mutable Draft 상태 없이 "백테스트 실행" 시점에 현재 편집 중인 조건을 새 StrategyVersion으로 확정하는 단순한 흐름을 사용한다.

---

## ADR-014 — BTCUSDT 데이터 공급사: Binance Public Data

**결정**: `BTCUSDT`의 MVP 기준 시장은 **Binance Spot**이며, Compute는
`data.binance.vision`의 공개 archive를 초기 이력 적재와 일일 갱신의 입력으로 사용한다.
이 결정은 RefInvest의 현재 출시 전 개인 사용 단계와 Binance Public Data의 상업적 이용·서버 측
보관·고객 대상 파생 결과 표시 권리가 허용된다는 전제에 한정한다.

**운영 경계**: 이 source는 Compute ingestion 전용이다. Web, Core의 사용자 요청 경로 및 사용자
브라우저는 Binance API나 archive를 직접 호출하지 않는다. RefInvest는 원시 OHLCV·가격 차트·다운로드를
MVP 사용자에게 제공하지 않고, fixed snapshot을 사용한 백테스트의 파생 결과만 제공한다(ADR-049).

**재검토**: 실제 공개 또는 유료 플랜 출시 전에 당시 적용되는 공급사 약관과 허용 범위를 다시 확인한다.
허용 범위가 달라지면 이 ADR을 갱신하고 대체 공급사 또는 asset 범위를 결정한다.

**관련**: ADR-010(Determinism Contract), ADR-049(MVP 시장 관찰과 원시 데이터 노출 경계), ADR-051(Binance archive ingestion). Determinism과 Point-in-Time Correctness에 영향 없음.

---

## ADR-015 — AI는 MVP 범위 밖 (선제적 가드레일)

**결정**: Phase 5 이전에는 Compute에 어떤 형태로든 LLM/AI 클라이언트 의존성을 추가하지 않는다. 향후 AI가 도입되더라도, AI는 자연어를 Strategy DSL로 변환하거나 이미 계산된 Backtest Result를 설명하는 역할만 하며 **직접 수치를 계산하거나 만들어내지 않는다**.

**이유**: "AI가 투자를 추천하는 서비스가 아니다"라는 포지셔닝(ADR-011)을 아키텍처 레벨에서도 지키기 위해, Compute의 핵심 계산 경로에 AI가 끼어들 여지를 원천적으로 만들지 않는다.

---

## ADR-016 — 레버리지 ETF 결과에는 구조적 경고를 항상 표시

**결정**: `TQQQ`, `SOXL` Execution Asset이 포함된 `BacktestResult`를 보여줄 때, Web은 다음 경고를 조건 없이 고정 표시한다(숨기거나 접을 수 없음).

> ⚠ TQQQ/SOXL은 일일 레버리지 목표를 추구하는 상품으로, 변동성과 일일 복리 효과(volatility decay)에 의해 장기 성과가 기초지수의 단순 배수와 일치하지 않을 수 있습니다.

**이유**: 레버리지 ETF는 횡보장에서 기초지수보다 구조적으로 손실이 누적되는 특성이 있어, 결과 화면의 수익률만 보면 "전략이 좋아서"인지 "레버리지 상품 특성 때문"인지 사용자가 오인하기 쉽다. ADR-011(투자 추천 아님)의 연장선으로, 결과 해석의 한계를 능동적으로 알린다.

---

## ADR-017 — Core↔Compute 내부 인증: API Key + 네트워크 격리

**결정**: `compute-api`는 고정 API Key(요청 헤더, 예: `X-Internal-Api-Key`)를 요구하는 것을 최소 인증으로 삼는다. 여기에 배포 인프라가 표준으로 제공하는 네트워크 격리(VPC/보안 그룹, k8s `NetworkPolicy` 등 — 배포 대상이 정해지는 시점에 확정)를 두 번째 방어선으로 얹는다. 전송 구간 암호화(TLS)는 인증과 별개로 항상 활성화하며, 인프라가 제공하는 방식(로드밸런서 TLS 종료, 사설 인증서 등)을 따른다.

mTLS는 지금 도입하지 않는다.

**이유**: 배포 인프라(Kubernetes/VM/관리형 컨테이너 서비스 등)가 아직 정해지지 않았다(`docs/ARCHITECTURE.md` §7). API Key는 어느 인프라를 선택하든 동일하게 동작해 인프라 결정을 선제적으로 제약하지 않는 유일한 옵션이다. mTLS는 옵션 자체는 더 강력하지만 사설 CA 운영·인증서 로테이션 인프라가 필요해, 서비스 메시(Istio/Linkerd) 같은 게 이미 없다면 이 프로젝트 규모에 비해 운영 부담이 크다 — ADR-012에서 DB 물리 분리를 지금 규모엔 오버엔지니어링으로 보고 보류한 것과 같은 논리다. 네트워크 격리만으로는 방어선이 하나뿐이라 보안 그룹 설정 실수나 내부망의 다른 서비스가 침해당했을 때(lateral movement)에 취약해, API Key를 추가 계층으로 둔다.

**API Key 관리**: 코드에 하드코딩하지 않는다. 배포 인프라가 정해지면 그 인프라의 시크릿 관리 방식(환경변수 주입, 클라우드 시크릿 매니저 등)을 따른다. 로테이션 주기는 운영 단계에서 정한다.

**Revisit 조건**: (1) 서비스 메시 등 mTLS를 자동으로 관리해주는 인프라를 도입하게 되면 mTLS로 전환을 검토한다. (2) `compute-api`를 호출하는 내부 클라이언트가 `core-api` 외에 여러 개로 늘어나 클라이언트별 식별·개별 폐기(revocation)가 필요해지면 단일 고정 Key 대신 클라이언트별 Key 또는 mTLS로 전환을 검토한다.

---

## ADR-018 — core-api: Feature-centric Gradle 멀티모듈 + Hexagonal 아키텍처

**결정**: `core-api`는 단일 Gradle 모듈에 패키지로 경계를 표현하는 대신, **feature(모듈)별로 물리적으로
분리된 Gradle 모듈**을 사용한다. 각 feature는 `domain`(순수 도메인), `port`(inbound/outbound 인터페이스),
`application`(Use Case 구현), `adapter:<technology>`(기술별 구현체, 방향 구분 없이 기술 이름으로 명명)로
나뉜다. 공통 요소는 `shared:kernel`(순수 primitive), `shared:infrastructure`(공통 기술 구현), `app`(실행
진입점/composition root)에 둔다.

세부 컨벤션(디렉터리 구조, Gradle project path, persistence 포트 네이밍 `{Domain}Store`/`{Domain}Reader`
— `Repository`라는 이름은 쓰지 않음, Spring component 규칙, ID 생성은 Snowflake 기반 typed ID를
feature별 outbound port로 정의)은 **`core-api/AGENTS.md` §4가 정본**이다. 이 문서(`ARCHITECTURE.md`)는
그 전체를 재설명하지 않고, feature 목록과 모듈 간 규칙(다른 레포에서도 알아야 하는 부분)만 유지한다.

**이유**: `docs/ARCHITECTURE.md` §2의 "모듈은 서로의 domain을 직접 참조하지 않는다"는 규칙을 **컴파일
타임에 강제**하기 위해서다. 단일 모듈 + 패키지 분리는 설정이 간단하지만 경계 위반이 테스트(ArchUnit)를
돌려야만 잡힌다 — 컴파일 자체는 통과해버린다. 물리적으로 Gradle 모듈을 분리하면 애초에 다른 모듈의
`domain`을 import하는 게 컴파일 에러가 되어, 사람이든 에이전트든 경계를 실수로 넘기 어렵다. 이 프로젝트가
에이전트에게 상당 부분의 구현을 맡기는 만큼, "규칙을 지켜라"보다 "애초에 못 하게 만든다"는 방향이
`docs/GIT_WORKFLOW.md`에서 이미 취한 것과 같은 원칙이다.

**트레이드오프**: 설정 복잡도가 단일 모듈보다 높다(모듈별 `build.gradle`, 모듈 간 의존성 그래프 관리,
`build-logic`의 convention plugin 유지 등). 이 비용은 `gradle/libs.versions.toml`과 convention plugin
(`kotlin-common-conventions`, `domain-conventions` 등)으로 반복을 줄여 완화한다.

**Revisit 조건**: 이 구조가 실제로 빌드 시간이나 개발 속도에 부담을 줄 정도로 무거워지면(feature 수가
많아지며 Gradle 설정 관리 자체가 병목이 되는 경우), 덜 자주 바뀌는 feature들을 다시 묶는 것을 검토한다.

---

## ADR-019 — 소셜 로그인 + RefInvest JWT Cookie 세션

**결정**: MVP 인증은 Kakao, Naver, Google OAuth2/OIDC 소셜 로그인만 지원한다. Provider의 access token,
refresh token, subject는 RefInvest의 인증 credential이 아니며, 내부 `MemberId`는 Snowflake 기반으로 별도
발급한다. `SocialIdentity(provider, providerSubject)`는 유일하고, provider가 다른 identity를 email만으로
자동 병합하지 않는다.

로그인 성공 시 Core는 짧은 수명의 Access JWT와 긴 수명의 Refresh JWT를 각각 HttpOnly Cookie로 발급한다.
Access JWT는 내부 MemberId(`sub`), role, issuer, audience, issued-at, expiry, jti만 포함한다. Refresh는
Rotation 상태를 서버에 저장하고, 한 번 사용된 Refresh credential을 재사용하면 replay로 처리해 해당 token
family의 활성 credential을 폐기한다. 로그아웃은 Cookie 제거와 Refresh 상태 폐기를 함께 수행한다.

Cookie 인증은 CSRF 보호 대상이다. Web과 Core의 허용 origin은 환경별 명시 설정으로 관리하며, 개발 기본값은
`http://localhost:3001`과 `http://localhost:8080`이다. 운영 Cookie는 `Secure`와 명시적 `SameSite`를
필수로 한다. 로그인 후 복귀 위치는 검증된 Web 내부 상대 경로만 OAuth state에 보존한다.

**이유**: provider token을 애플리케이션 세션으로 재사용하면 provider별 만료·권한·탈퇴 정책이 RefInvest의
인가 경계에 스며든다. 별도 JWT와 server-side rotation 상태는 내부 role의 정본을 RefInvest DB에 유지하면서
탈취된 refresh credential의 재사용을 탐지·폐기할 수 있게 한다. Cookie 기반 세션을 쓰면서 CSRF를 비활성화하면
cross-site 요청에 취약하므로, JWT라는 표현 방식과 무관하게 browser cookie 보안 모델을 따른다.

---

## ADR-020 — Backtest Quota & Entitlement Policy (MVP)

**결정**: Backtest 실행 정책은 Subscription tier별 `BacktestPolicy` 경계에서 관리한다. FREE는 월간 30회·동시 1회·최대 365일·`QQQ`/`SPY`/`BTCUSDT`만, PRO는 월간 500회·동시 3회·최대 3,650일·ADR-001의 MVP Asset Universe 전체를 허용한다. PRO도 MVP에서는 유한 한도를 둔다.

실행 시 primarySignalAsset, 모든 Condition이 참조하는 Asset, executionAsset이 현재 tier에 모두 허용되어야 한다. 이 entitlement는 `StrategyVersion` 정의·저장에는 적용하지 않고 `RunBacktest`에만 적용한다. 기간은 API `Period.start`와 `end`를 포함한 UTC calendar day 수로 계산한다.

quota month는 UTC calendar month다. entitlement와 기간 검사를 통과하여 `BacktestRun(PENDING)`이 정상 접수될 때 월간 1회를 소비하며, 이후 Compute 실패에도 자동 환불하지 않는다. 월간 quota와 `PENDING`/`RUNNING` 동시 실행 capacity는 PostgreSQL transaction/locking 또는 동등한 atomic conditional update로 예약한다. 비원자적 check-then-write나 quota만을 위한 Redis는 사용하지 않는다. terminal 상태 전이는 동시 실행 reservation만 해제한다.

월간 한도와 동시 실행 한도 초과는 각각 HTTP 429 (`BACKTEST_MONTHLY_LIMIT_EXCEEDED`, `BACKTEST_CONCURRENCY_LIMIT_EXCEEDED`)로, 기간과 Asset entitlement 위반은 각각 HTTP 403 (`BACKTEST_PERIOD_NOT_ALLOWED`, `ASSET_NOT_ALLOWED_FOR_PLAN`)으로 반환한다. 공통 `ErrorResponse`는 항상 machine-readable `code`와 `message`를 포함한다.

**이유**: quota(얼마나 실행할 수 있는가)와 entitlement(무엇을 실행할 수 있는가)를 분리하면, Controller나 Application 곳곳에 tier 조건을 하드코딩하지 않고 향후 실제 비용·사용량에 따라 정책만 조정할 수 있다. 원자적 reservation은 동시 요청이 한도를 우회하는 것을 막고, PENDING 접수 시점 차감은 Compute 실패·재시도 정책과 billing 정책을 MVP 범위에서 분리한다.

**관련**: ADR-001(MVP Asset Universe), ADR-018(feature-centric Core architecture).

---

## ADR-040 — Backtest Submission Idempotency

**결정**: Core는 논리적 Backtest 제출마다 하나의 불투명한 UUID v4 `Idempotency-Key`를 생성하고, 24시간 이내 transport 재시도에서는 정확히 같은 키를 사용한다. 새 사용자의 제출은 새 키를 사용한다.

`POST /backtests`는 이 헤더를 필수로 하며, Compute는 키·canonical request fingerprint·생성한 `runId`·초기 acceptance를 durable job과 원자적으로 저장한다. 같은 키와 같은 요청은 같은 `runId`가 담긴 최초 `202 Accepted`를 다시 반환하며 실행을 재시작하지 않는다. 같은 키로 다른 payload를 보내면 `409 Conflict`를 반환한다.

**이유**: Core가 timeout 또는 응답 유실을 겪으면 Compute가 job을 접수했는지 알 수 없다. 명시적 idempotency key 없이 재시도하면 중복 계산과 중복 polling state가 생긴다. HTTP header는 계산 입력인 StrategyVersion/Engine payload와 retry identity를 분리한다.

**운영 조건**: Core는 key를 영속화하고 24시간보다 짧은 retry horizon에서만 재사용한다. Compute의 terminal job·request·idempotency 기록은 같은 24시간 retention을 갖는다. 이 결정은 DatasetSnapshot, EngineVersion, 계산 입력을 바꾸지 않으므로 Determinism과 Point-in-Time Correctness에 영향이 없다.

---

## ADR-041 — Backtest Job Retention and Cleanup

**결정**: Compute는 terminal(`COMPLETED`, `FAILED`) job과 runtime result/failure payload, request payload, idempotency 정보를 terminal 전이 후 24시간 보관한다. terminal 전이에는 `terminal_at`을 원자적으로 기록하며, cleanup timer는 매시간 PostgreSQL 현재 시각 기준으로 24시간 이상 지난 terminal row만 최대 1,000건 삭제한다. `PENDING`과 `RUNNING` job은 삭제하지 않는다.

Core는 retention 만료 전에 terminal 결과를 자신의 장기 저장소에 복사한다. 이후 `GET /backtests/{runId}`의 `404`는 Compute가 모르는 run이거나 runtime retention이 만료됐음을 뜻하며, Core는 이를 근거로 같은 논리 요청을 재제출하지 않는다. Compute acceptance를 기록한 dispatch의 `runId`가 `404`이면 Core는 runtime 상태 유실로 간주하고 `BacktestRun`을 `FAILED`로 종료한다. 이때 failure reason은 `COMPUTE_RUNTIME_STATUS_UNAVAILABLE`이며, Core가 실행 시작을 관측하지 못했다면 `actualPeriod`, `datasetSnapshotId`, `engineVersion`은 `null`일 수 있다. terminal 전이로 동시 실행 capacity만 해제하고 월간 quota는 환불하지 않는다.

**이유**: Compute는 실행 runtime만 소유하고 장기 product result는 Core가 소유한다. terminal job과 idempotency record의 retention을 동일하게 두면 replay key가 원 acceptance 없이 남지 않는다. 이 결정은 dataset artifact나 계산 의미론을 변경하지 않는다.

---

## ADR-042 — Backtest Execution Deadline and Process Isolation

**결정**: snapshot-pinned execution attempt 하나의 deadline은 isolated child process 시작부터 결과 생산까지 10분이다. lease를 소유한 worker의 parent process만 PostgreSQL `COMPLETED`/`FAILED` 전이를 기록하고, child process는 local IPC로 outcome만 반환한다.

deadline 초과 시 parent는 child를 종료하고 최대 30초 후 force-kill하며 `EXECUTION_TIMEOUT` terminal failure를 기록한다. 이 경우 일반 transient retry는 하지 않는다. 기존 60초 lease와 15초 heartbeat는 parent worker 장애 복구용이며 execution deadline이 아니다.

**이유**: 비협조적인 engine/data-loader 호출이 worker를 무한정 점유하지 않게 하며, 종료된 child가 terminal state를 다시 덮어쓰지 못하게 한다. `EXECUTION_TIMEOUT`은 Compute error-code 계약에 포함한다.

---

## ADR-044 — Backtest Admission Capacity

**결정**: Compute의 Backtest admission은 전역 Backtest pool에서 최대 20개의 active Backtest job만 허용한다. active는 `PENDING` 또는 `RUNNING`이며 bounded transient retry 대기 중인 `RUNNING`도 포함한다. terminal job은 capacity를 소비하지 않는다. Trading Review는 ADR-064의 별도 pool을 사용하며 이 20개 예약량을 차감하지 않는다.

capacity가 가득 차면 새 제출은 `503 Service Unavailable`, `BACKTEST_CAPACITY_EXCEEDED`, `Retry-After: 30`으로 거절한다. 같은 `Idempotency-Key`와 canonical request의 replay는 capacity 검사보다 먼저 기존 `202/runId`를 반환한다. capacity 거절은 job과 idempotency record를 만들지 않으므로 Core는 안내된 시간 뒤 같은 key로 재시도할 수 있다.

PostgreSQL transaction-scoped advisory lock이 idempotency lookup, active-job count, insert를 직렬화한다. Core는 member별 quota·rate limit·priority를 소유하고 Compute는 user-specific policy를 적용하지 않는다.

**이유**: Backtest overload를 durable runtime state 생성 전에 명시적으로 차단하면서도, Core의 product policy와 Compute의 Backtest execution capacity를 분리한다. admission은 snapshot 선택이나 engine semantics를 변경하지 않는다.

---

## ADR-046 — Immutable Snapshot Series API

**결정**: `GET /series`는 요청 시작 시 정확히 하나의 immutable `DatasetSnapshot`을 해석한다. caller가 `datasetSnapshotId`를 주면 그것을 사용하고, 없으면 Compute가 latest published snapshot 하나를 선택한다. 모든 200 응답은 snapshot ID, creation time, adjustment policy를 반환한다.

endpoint는 1~5개의 서로 다른 지원 symbol, 최대 10년·20,000 point의 date range를 받으며 `PRICE`(session close), `RETURN`(직전 available session close 대비 수익률), `NORMALIZED`(범위 안 첫 available close를 100으로 정규화)를 제공한다. Asset별 trading session은 독립적으로 반환하며 common date를 만들거나 이전 값 복제·interpolation을 하지 않는다. expected session의 close 결측 또는 손상된 snapshot artifact는 `503 DATASET_CORRUPTION`, latest snapshot 부재는 `503 DATASET_UNAVAILABLE`, 명시한 snapshot 미존재는 `404`다.

**이유**: Data Explorer가 vendor의 mutable latest data에 의존하지 않고 동일 snapshot을 반복 조회해 재현 가능해야 한다. Cross-calendar 시각 정렬은 Core/Web의 presentation concern이며 Compute의 관측값을 바꾸지 않는다.

---

## ADR-047 — Core Backtest Durable Dispatch and Pre-acceptance Failure

**결정**: Core는 `RunBacktest`가 entitlement·기간·quota 검사를 통과하면 `BacktestRun(PENDING)`과 Compute dispatch record를 같은 database transaction에서 만든다. dispatch record는 Core의 `BacktestRunId`, Compute가 요구하는 UUID v4 `Idempotency-Key`, Compute acceptance 뒤의 `runId`, retry/lease 상태를 Core 소유 데이터로 보관한다.

dispatcher는 database transaction 밖에서 Compute에 요청한다. timeout, connection failure, `503`은 같은 idempotency key로 재시도한다. `400` 또는 `409`처럼 Compute가 job을 영구적으로 접수하지 않은 경우 Core는 해당 run을 `PENDING → FAILED`로 전이하고, failure reason을 기록하며 동시 실행 capacity만 해제한다. 이 pre-acceptance failure에는 actual period, dataset snapshot, engine version이 없다. acceptance가 기록된 뒤 Compute runtime 상태를 더 이상 조회할 수 없는 경우의 종료 규칙은 ADR-041을 따른다. 월간 quota는 Core의 PENDING 정상 접수 시 이미 소비됐으므로 환불하지 않는다.

**이유**: 외부 HTTP 호출을 Core database transaction 안에 넣으면 lock과 rollback 경계가 원격 호출에 묶이고, 반대로 단순 post-commit 호출은 request 유실을 만든다. durable dispatch와 idempotency key를 함께 영속화하면 응답 유실에도 중복 job 없이 재시도할 수 있다. Compute가 job을 만들기 전에 거절한 경우도 public API가 이미 반환한 PENDING run의 terminal outcome으로 표현해야 polling이 무한 대기하지 않는다.

**관련**: ADR-020(quota/entitlement), ADR-040(idempotent Compute submission), ADR-041(runtime retention), ADR-044(admission capacity). Determinism과 Point-in-Time Correctness에 영향 없음.

---

## ADR-048 — Signal-to-Execution Delay Result Contract

**결정**: `BacktestResult.signalExecutionDelay`는 각 체결 거래의 immutable calendar 기준 `entryTime - signalTime`을 시간(hours) 단위 `Decimal`로 기록한다. `distribution`은 거래 입력 순서를 보존한 각 거래의 delay이며, `median`은 오름차순 정렬한 값의 중앙값(짝수 개면 두 중앙값의 산술 평균), `max`는 최댓값이다. 거래가 없으면 `distribution`은 빈 배열이고 `median`, `max`는 `0`이다. 모든 값은 0 이상이며 Core와 Compute는 동일한 `median`, `max`, `distribution` 필드로 이 단위를 사용한다.

`signalTime`과 `entryTime`은 이미 결과의 Trade payload가 사용하는 immutable session completion timestamp다. Reference Price가 execution session open이라는 ADR-010의 체결 가격 규칙은 이 결과 metadata로 변경하지 않는다.

**이유**: Cross-Market 전략에서는 Primary Signal Asset의 신호 확정과 Execution Asset의 다음 가능 세션 사이에 실제 시간 차이가 생긴다. 이를 명시적으로 보존하면 Web이 단순 lag 설정과 calendar 차이로 생긴 실제 체결 지연을 구분해 설명할 수 있다. 단위와 zero-trade 표현을 계약으로 고정해 Core가 임의의 기본값을 만들지 않게 한다.

**관련**: ADR-003(Temporal Rule), ADR-010(Determinism Contract). Determinism과 Point-in-Time Correctness에 영향 없음.

---

## ADR-049 — MVP 시장 관찰과 원시 데이터 노출 경계

**결정**: MVP의 시장 관찰은 사용자가 자신의 증권사·거래소 또는 기타 외부 도구에서 수행한다.
RefInvest는 전략 템플릿, 조건 빌더와 백테스트 결과 해석을 제공한다. 사용자용
Data Explorer, 원시 가격/수익률/정규화 시계열 차트, OHLC 또는 원시 데이터 다운로드는 MVP에서
제공하지 않는다. 증권사·거래소 계정 연동, 주문 실행, 사용자 요청에 따른 실시간 또는 벤더 API
조회도 MVP 범위 밖이다.

Compute는 백테스트를 위해 상업적 이용·캐싱 권리가 확인된 공급사 데이터만 정기 ingestion으로
immutable `DatasetSnapshot`에 적재한다. Web의 어떤 사용자 흐름도 벤더 API를 직접 또는 Core/Compute
경유로 호출하지 않는다. `GET /series`와 Core의 `/assets/series`는 향후 Data Explorer를 위한 계약 및
Compute capability로 유지하되 MVP Web은 호출하거나 노출하지 않는다. 해당 공개 기능을 다시 도입하려면
원시 데이터 표시·재배포·보관 권리를 공급사와 서면으로 확인하고 이 ADR 및 공개 API 정책을 재검토한다.

백테스트 결과의 Equity Curve, Drawdown, 지표, 거래 이벤트와 같이 원시 시세를 재게시하지 않는 파생
결과도 공급사 계약상 고객 대상 표시가 허용되는지 별도로 확인한다. 이 정책은 데이터 라이선스 검토를
대체하지 않는다.

**이유**: 초기 제품의 핵심은 외부에서 관찰한 가설을 조건으로 정의하고, 고정된 스냅샷으로 재현 가능한
과거 시뮬레이션을 수행하는 데 있다. 원시 데이터 탐색·차트·다운로드를 제외하면 벤더 호출량과 고객 대상
데이터 재배포 범위를 줄이고, 계정 연동·실시간 시세·주문 실행에 따른 보안 및 규제 범위 확대를 피할 수
있다. 전략 정의와 백테스트 결과 해석에는 영향을 주지 않는다.

**관련**: ADR-010(Determinism Contract), ADR-014(BTCUSDT 데이터 공급사), ADR-046(Immutable Snapshot Series API). Determinism과 Point-in-Time Correctness에 영향 없음.

---

## ADR-050 — VIX MVP 보류

**결정**: VIX를 MVP Asset Universe에서 제외한다. 따라서 MVP StrategyVersion의
`primarySignalAsset`, `executionAsset`, Condition operand는 VIX를 참조할 수 없다.
MVP Asset Universe는 `QQQ`, `SPY`, `TQQQ`, `SOXL`, `BTCUSDT` 다섯 자산이다.

VIX 데이터 공급·보관·고객 대상 파생 결과 표시 권리가 서면으로 확인되고, 이를 사용하는
가설의 제품 가치를 재검토한 뒤에만 별도 ADR과 계약 변경으로 다시 도입한다.

**이유**: Cboe VIX 데이터의 상업적 사용 조건이 확정되지 않은 상태에서 signal/reference
자산으로 남기면, 사용자에게 생성 가능한 전략이 실제 published DatasetSnapshot에서 실행되지
않는 경로가 생긴다. 자산을 contract와 DSL에서 함께 제외하면 snapshot ingestion, entitlement,
availability, Web 조건 선택지가 일관되게 유지된다.

**관련**: ADR-001(MVP Asset Universe), ADR-014(BTCUSDT 데이터 공급사), ADR-049(MVP 시장 관찰과 원시 데이터 노출 경계). Determinism과 Point-in-Time Correctness에 영향 없음.

---

## ADR-051 — Binance Public Data Archive Ingestion

**결정**: `BTCUSDT` 일봉 데이터의 초기 backfill은 Binance Spot 월별 Kline archive로, 이후 갱신은
전일의 일별 Kline archive로 수행한다. Compute는 source archive의 `.CHECKSUM`을 검증한 뒤에만
정규화 데이터를 적재하고, source URI·SHA-256·수집 시각을 생성하는 `DatasetSnapshot`의 provenance로
보관한다. BTCUSDT의 Trading Session은 `CRYPTO_UTC` 기준 UTC 일봉이며 corporate action adjustment를
적용하지 않는다.

동일 URI의 archive SHA-256이 기존 provenance와 다르면 Compute는 기존 snapshot이나 정규화 행을
수정하지 않고 새 revision과 immutable `DatasetSnapshot`을 생성한다. checksum 검증 실패·archive 누락·
정규화 실패가 발생하면 새 snapshot을 publish하지 않으며, 이미 publish된 snapshot은 계속 백테스트에
사용할 수 있다.

**이유**: 월별 archive는 초기 이력 적재의 요청 수를 줄이고, 일별 archive는 운영 갱신 범위를 고정한다.
공개 archive도 사후 수정될 수 있으므로, URI만 기록하면 과거 입력을 식별할 수 없다. source hash와
수집 시각을 snapshot에 고정하면 공급사 수정이 기존 결과를 조용히 바꾸지 않으며 ADR-010의 재현성
계약을 유지한다.

**관련**: ADR-003(Temporal Rule), ADR-010(Determinism Contract), ADR-014(BTCUSDT 데이터 공급사), ADR-049(MVP 시장 관찰과 원시 데이터 노출 경계). Determinism에 영향 있음: 동일 snapshot에는 동일한 source artifact와 정규화 데이터가 고정된다. Point-in-Time Correctness에 영향 없음.

---

## ADR-052 — Backtest Result Visualization Contract

**결정**: MVP 결과 화면은 원시 시세를 노출하지 않고, pinned `BacktestResult` 안의 파생
portfolio series와 거래 이벤트만으로 다음을 표시한다.

- Equity Curve는 Strategy와 Primary Benchmark(Execution Asset Buy & Hold)를 함께 표시한다.
- Drawdown은 각 equity curve의 `value / runningPeak - 1`로 Web이 결정론적으로 계산한다.
  별도의 drawdown series를 Core/Compute 계약에 중복 저장하지 않는다.
- Timeline은 각 `Trade`의 `signalTime`, `entryTime`, `exitTime`으로 만든다. 결과에는
  `signalExecutionMarketRelation`을 보존해, Primary Signal Asset과 Execution Asset의
  calendar가 다를 때(`CROSS_MARKET`) 신호와 체결의 시장 구분을 명확히 표시한다.

`equityCurve`와 각 Buy & Hold의 `equityCurve`는 모두 시작값 `1`의 portfolio index다.
Strategy curve는 Execution Asset의 session별 전략 자본가치이고, Buy & Hold curve는 해당
asset의 session close를 첫 available close로 나눈 값이다. date/value는 원시 close나 OHLC가
아니며 백테스트가 고정한 Snapshot의 파생 결과다. 서로 calendar가 다른 series를 차트에 함께
그릴 때 Web은 session을 합성하거나 이전 값을 복제·보간하지 않고, 관측된 date에만 값을 표시한다.

Primary Benchmark에는 asset symbol과 curve를 항상 포함한다. Secondary Reference는
`primarySignalAsset != executionAsset`일 때만 포함하며, Signal Asset Buy & Hold를 나타낸다.
이는 Cross-Market 여부와 별개로 서로 다른 signal/execution asset을 해석할 수 있게 하는 참고값이다.

**이유**: 기존 엔진은 이미 pinned snapshot에서 B&H curve를 계산하지만, public result에는
집계 지표만 전달해 Strategy와 동일 축에서 비교할 수 없었다. 비교 curve와 event의 의미를 결과
계약에 고정하면 Web이 원시 가격을 다시 요청하거나 자체 시장 데이터를 추측하지 않고 결과를
해석할 수 있다. Drawdown은 동일한 immutable portfolio index로부터 유일하게 계산되므로 중복
저장은 version drift와 persistence 용량만 늘린다.

**관련**: ADR-003(Temporal Rule), ADR-007(Benchmark), ADR-010(Determinism Contract),
ADR-048(Signal-to-Execution Delay), ADR-049(원시 데이터 노출 경계). Determinism과
Point-in-Time Correctness에 영향 없음.

---

## ADR-053 — 재현 가능한 성능 Benchmark와 초기 Runtime Observability 분리

**결정**: 성능 최적화의 근거는 고정된 StrategyVersion, DatasetSnapshot, 기간, Fee/Slippage,
Engine version 및 실행 환경을 사용하는 반복 가능한 benchmark로 삼는다. 최적화 전후에는 canonical
`BacktestResult` hash, trade count, terminal status와 deterministic/cross-calendar regression을 먼저
비교한다. 결과가 달라지는 최적화는 성능 개선으로 인정하지 않는다.

Prometheus metric, 소수의 Grafana dashboard, JSON structured log와 `runId` correlation은 개발·검증
환경의 runtime 상태와 병목 후보를 찾는 별도 관측 수단으로 둔다. runtime traffic은 입력과 실행 조건이
통제되지 않으므로 benchmark의 결과 동일성이나 최적화 효과를 대신 증명하지 않는다.

현재는 baseline과 운영 조직·트래픽 특성이 확정되지 않았다. 따라서 완전한 운영 관측 플랫폼을 선제
도입하지 않고 Alertmanager/당직, 자동 SLO와 error budget, 분산 tracing, 중앙 로그 플랫폼, continuous
profiling, frontend RUM, Prometheus HA/장기 storage를 보류한다. 초기 performance CI는 correctness와
functional failure만 차단하고 성능 저하는 경고로 다룬다. 절대 latency SLO와 자동 성능 gate는 실제
baseline과 환경 편차를 확보한 뒤 별도 결정한다.

**이유**: benchmark는 통제된 조건에서 원인과 개선 효과를 재현하기 위한 실험이고 runtime
observability는 다양한 실제 실행에서 이상과 병목 위치를 발견하기 위한 수단이라 표본과 판정 목적이
다르다. 두 데이터를 분리해야 환경·입력 편차를 최적화 효과로 오인하지 않는다. 또한 현 단계에 완전한
운영 플랫폼을 도입하면 baseline을 만드는 데 필요한 최소 계측보다 운영 복잡성이 먼저 증가한다.

세부 scenario, 단계 경계, metric 의미와 cardinality, 저장소 ownership, artifact 보관 및 회귀 정책은
[`docs/operations/PERFORMANCE_OBSERVABILITY.md`](operations/PERFORMANCE_OBSERVABILITY.md)를 따른다.

**관련**: ADR-003~005(Temporal/Data Correctness), ADR-010(Determinism Contract),
ADR-012(Core↔Compute 비동기 구조). Determinism과 Point-in-Time Correctness에 영향 없음.

---

## ADR-054 — RefInvest 제품 정체성과 Trading Review 우선 검증

**결정**: RefInvest를 사용자가 설계한 전략과 실제 거래 행동을 재현 가능한 데이터로 검증하는 개인
투자 분석 서비스로 정의한다. 제품 축은 Strategy Validation과 Behavior Review이며, 향후 두 결과를
Execution Gap에서 연결할 수 있다.

현재 구현 우선순위는 Trading Review TR-0/TR-1이다. Strategy Validation의 기존 계약과 구현은 유지하되
추가 기능 개발은 잠시 중단한다. Trading Review는 실제 체결의 행동과 함께 나타난 결과를 설명하며,
종목/방향/시점 추천, 심리 진단, 인과 단정, 주문 실행을 제공하지 않는다. `행동 교정`은 사용자가 직접
선택한 BehaviorFocus의 후속 준수 측정이 가능해진 이후 범위다.

**이유**: 실제 거래 기록은 전략 작성 없이 첫 분석에 도달할 수 있고 기존 Core/Compute/Web 기반을
재사용해 제품 가치를 더 빠르게 검증할 수 있다. 동시에 검증 가능한 근거와 결정론이라는 RefInvest의
기존 신뢰 원칙을 유지한다.

**관련**: ADR-010(Determinism), ADR-015(AI 역할), `docs/trading-review/TRADING_REVIEW.md`.

---

## ADR-055 — Trading Record 확장 경계와 상품별 Reconstruction

**결정**: 실제 거래 도메인은 `TradingAccount → TradingBook → immutable LedgerRevision` 경계를 사용한다.
TradingBook은 같은 product family, position mode, settlement asset의 독립 복원 단위다. Backtest
`Asset`과 실제 `InstrumentDescriptor`, Backtest `Trade`와 canonical `TradingRecord`/`ReviewUnit`,
`DatasetSnapshot`과 `LedgerRevision`을 별도 타입으로 유지한다.

Canonical record는 Execution/Fee/VenueReportedPnl 등 type별로 표현한다. 상품 확대는 공통 모델에
nullable 필드를 누적하지 않고 상품별 Terms, Adapter, `ReconstructionPolicy`, `ReviewUnit`을 추가한다.
Behavior Metric은 required `AnalysisCapability`를 선언하며 capability가 없을 때 숫자 0을 만들지 않는다.
모든 derived unit과 finding은 `TradingSourceArtifact` row까지 provenance를 보존한다. Import는 원자적으로
accept/reject하고 accepted record/Revision을 수정하지 않는다. Reconstruction은 execution 수량과 통화별
fee/reported PnL의 allocation 보존을 검증하며, 불완전하거나 모순된 ReviewUnit을 추정으로 완성하지 않는다.

**이유**: 선물 flat-to-flat episode, Spot inventory, Options multi-leg는 같은 거래 단위를 공유하지 않는다.
명시적 상품 경계와 capability gating은 현재 Linear Perpetual을 정확히 구현하면서 다른 상품의 의미를
왜곡하지 않고 확장할 수 있게 한다.

**관련**: ADR-054, `docs/trading-review/TRADING_REVIEW.md` §3~10.

---

## ADR-056 — Trading Analysis 결정론과 증거 계약

**결정**: Trading Analysis 결과는 다음 입력에 대해 결정론적이어야 한다.

```text
LedgerRevision
+ ReconstructionPolicyVersion
+ MetricDefinitionVersion
+ FindingRuleSetVersion
+ AnalysisConfig
= TradingAnalysisResult
```

`TradingAnalysisRun`은 `PENDING → RUNNING → COMPLETED | FAILED` 단방향 상태를 사용한다. COMPLETED에는
reconstruction quality report와 result가 함께 있어야 한다. Core가 사용자 원장과 장기 결과를 소유하고,
Compute는 normalization/reconstruction/analytics와 제한된 runtime 상태만 소유한다.

`BehaviorObservation`은 관찰 가능한 사실만 표현한다. `BehaviorFinding`은 eligible/excluded sample과
제외 사유, comparison definition, supporting/comparison ReviewUnit과 source evidence를 제공한다. capability
부족, 적용 불가, 표본 부족은 실제 값 0과 구분한다. 표본 수만으로 `HIGH CONFIDENCE`를 표시하거나 행동이
손익의 원인이라고 표현하지 않는다. 기간 추세는 같은 definition version/config로 재계산한 결과만 비교한다.

**이유**: Parser·복원·분석 정의는 독립적으로 바뀔 수 있다. 입력과 각 버전을 고정하고 근거 경로를
보존해야 결과 변화의 원인을 설명하고 과거 Review를 재현할 수 있다.

**관련**: ADR-010, ADR-054, ADR-055.

---

## ADR-057 — Binance USDⓈ-M Trading Review MVP 범위

**결정**: 첫 Trading Review는 Binance USDⓈ-M Linear Perpetual, 사용자 선언 One-way Mode, 공식 Trade
History와 Position History CSV의 묶음 수동 업로드만 지원한다. 시작과 종료가 모두 관측되고 두 source가
유일하게 조정된 `COMPLETE` FuturesPositionEpisode만 분석한다. left/right censored, inconsistent,
ambiguous, unsupported episode를 임의 보정하지 않는다.

MVP outcome은 Trade History `Realized Profit` 합계에서 같은 통화의 trading fee를 차감하며 Position
History `Closing PNL`은 gross PnL reconciliation에 사용한다. Funding은 제외 사실을 표시한다. 실제
margin/leverage를 확정할 수 없으므로 ROE를 제공하지 않는다. 초기 분석은 다음 세 가지다.

- `ENTRY_WITHIN_WINDOW_AFTER_LOSS`
- `INITIAL_EXPOSURE_CHANGE_AFTER_LOSS`
- `WIN_LOSS_HOLDING_DURATION_DIFFERENCE`

같은 execution에서 발생한 position reversal은 일반 rapid re-entry에서 분리한다. API sync, Hedge,
COIN-M, Spot, Options, 열린 포지션, 실시간 알림, AI, Strategy mapping과 Execution Gap은 제외한다.

**이유**: 단일 venue/product/mode로 reconstruction 의미를 제한하고 Trade History의 상세 체결과 Position
History의 종료 요약을 함께 검증해야 첫 결과의 정확성과 evidence chain을 확인할 수 있다. 다른 상품이나
확인되지 않은 CSV 변형은 명시적으로 실패시킨다.

**관련**: ADR-054~056, ADR-058, `docs/trading-review/TRADING_REVIEW.md`, `docs/ROADMAP.md` TR-0/TR-1.

---

## ADR-058 — Binance dual-artifact import와 reconciliation 계약

**결정**: 하나의 `TradingImportSession`에는 `BINANCE_USDS_TRADE_HISTORY_V1`과
`BINANCE_USDS_POSITION_HISTORY_V1` artifact가 각각 정확히 하나씩 필요하다. 두 dialect는 확인된 영문
logical field를 이름과 대소문자까지 정확히 판별하고 순서 변경과 알 수 없는 추가 column만 허용한다. 실제
익명 표본의 두 artifact는 모두 UTF-8 BOM, comma delimiter, CRLF였고 quote character는 없었다. V1 parser는
UTF-8의 optional 단일 leading BOM을 transport marker로 제거해 첫 header를 `Uid`로 읽고 `\uFEFFUid`라는
field로 취급해서는 안 된다. comma CSV, CRLF와 LF record terminator, RFC 4180 double-quote escaping을
지원한다. quote 유무와 BOM 필수 여부, 향후 Binance export의 line ending은 한 표본에서 일반화하지 않는다.
required header 누락은 `REQUIRED_COLUMN_MISSING`, duplicate required header나 이름/대소문자 변경은
`UNSUPPORTED_SOURCE_SCHEMA`, decode/CSV row width 오류는 `FILE_FORMAT_INVALID`다.

Trade `Time`과 Position `Opened`/`Closed`는 모두 exact `yyyy-MM-dd HH:mm:ss` source local timestamp다.
CSV 안에는 offset이 없으므로 사용자가 session에 고정한 IANA `sourceTimezone`을 적용해 UTC instant로
canonicalize한다. export filename의 timezone 표시는 파일 내용의 증거가 아니며 parser가 timezone을
추론하는 데 사용하지 않는다. 각 artifact는 다른 기간을 가질 수 있으므로 Trade는 `Time`의 min/max,
Position은 `Opened`의 min과 `Closed`의 max를 earliest/latest observed instant로 계산하고,
row count, source timezone, `SECOND` precision과 `coverageCompleteness=NOT_PROVEN`을 독립 보존한다. 관측
min/max만으로 거래소 export가 그 사이의 모든 record를 포함한다고 단정하지 않는다.

source `Symbol`은 Unicode를 포함할 수 있는 lossless opaque identifier다. trim, case conversion, Unicode
normalization 또는 ASCII-only validation으로 identity를 바꾸지 않으며 exact symbol을 pinned
`InstrumentDescriptor` registry에 조회해 지원 상품을 판정한다. fee asset의 별도 ASCII grammar는 symbol
규칙이 아니다.

Trade identity는 `HMAC(stableIdentityKey, canonicalTuple(venue, Uid))`로 만든 account fingerprint와 exact
Symbol, raw Trade ID의 length-prefixed canonical tuple이며 ID field는 문자열로 보존한다. opaque symbol을
separator string concatenation으로 조합하지 않는다. identity key는 별도 version을 기록하고 회전 시 기존
fingerprint를 연결하는 migration이 필요하다. 같은 ImportSession 입력 안에서 같은 identity와
같은 내용은 provenance를 합쳐 deduplicate하며 내용이 다르면 conflict로 거절한다. 서로 다른 Session의
동일 identity/다른 내용은 각각의 고정 입력 Revision을 만들 수 있고 통합 때의 충돌 해소는 ADR-065의
Dataset composition 책임이다. Position row는 stable venue ID가 확인되지 않았으므로
`artifactId + sourceRowNumber`로 식별하고 값 기반 deduplication을 하지 않는다.
원본 UID는 log, public API와 AI context에 노출하지 않는다.

Trade row는 Execution/Fee/VenueReportedPnl record, Position row는 `VenuePositionSummaryRecord`로 정규화한다.
Fee source amount의 부호를 보존해 양수는 cost, 음수는 rebate로 처리한다. CSV로 확인할 수 없는 execution
origin은 `UNKNOWN`이다. 서로 다른 fee asset의 valuation이 없으면 affected episode의 net outcome capability만
누락시키고 import를 거절하지 않는다.

Trade row의 source 순서나 `Order ID`는 의미 순서가 아니다. instrument별 execution을 canonical
`occurredAt`과 숫자 Trade ID로 정렬해 flat-to-flat episode를 복원하며, 같은 Order ID의 여러 행도 각각의
fill로 보존하고 주문이나 execution 하나로 합치지 않는다. 그 뒤 Position summary의 direction, exact
opened/closed instant, max/closed quantity와 realized PnL 제약으로 유일하게 조정한다. 상태는 `EXACT`,
`WITHIN_ROUNDING_TOLERANCE`, `AMBIGUOUS`, `INCOMPLETE_TRADES`, `SUMMARY_MISMATCH`,
`UNSUPPORTED_OVERLAP`이며 앞의 두 상태만 분석 가능하다. tolerance는 source decimal scale과 고정된
instrument terms에서 도출한다. 가장 가까운 후보를 임의 선택하지 않는다. V1 Position status는 정확히
`Closed`만 지원한다. Import compute job은 allocation과 status를 versioned `ReconciliationManifest`로 반환하고
LedgerRevision이 그 hash와 reconstruction version을 고정한다. Analysis는 pinned manifest를 사용한다.

Trade History에만 `Uid`가 있고 Position History에는 account identifier가 없다. Trade UID fingerprint는 Trade
row identity에는 쓰지만 두 artifact가 같은 계정·sub-account에서 왔음을 증명하지 않는다. 사용자 선언,
같은 ImportSession upload, 기간·symbol·episode reconciliation evidence와 향후 authenticated venue evidence를
구분해 보존한다. 현재 CSV만으로 실제 동일 계정을 강하게 증명할 수 없으며 잘못 조합한 파일 탐지는
미확인 경계다. raw UID는 canonical identity 처리에 필요할 수 있어도 log, public API, retained evidence와
AI context에 평문으로 노출하지 않는다.

**이유**: Trade History만으로 계산한 episode를 venue의 Position History와 대조하면 누락·중복·경계 오류를
사용자에게 노출할 수 있다. 두 source의 정밀도와 identity가 다르므로 하나의 row 모델이나 단순 시간 join을
쓰면 모호함이 숨겨진다. 원자적 session과 명시적 reconciliation 상태가 분석 신뢰성과 향후 상품 확장 경계를
동시에 보존한다.

**관련**: ADR-055~057, `docs/trading-review/TRADING_REVIEW.md` §6~9.

---

## ADR-059 — Binance One-way Futures Reconstruction and Reconciliation

**결정**: Binance USDⓈ-M Linear Perpetual One-way V1은 exact source symbol을 pinned instrument에 매핑한 뒤
instrument별 execution을 canonical UTC `occurredAt`, 그다음 숫자로만 구성된 raw `Trade ID`의
arbitrary-precision integer 값 순으로 처리한다. 전체 canonical serialization의 partition key는 instrument며
source row 순서와 `Order ID`는 tie-breaker가 아니다. ID 원문과 decimal source scale은 보존한다. signed
delta는 BUY `+quantity`, SELL `-quantity`이고, exact Decimal
`nextPosition = previousPosition + signedDelta`의 부호와 절댓값으로 `OPEN/INCREASE/REDUCE/CLOSE`를
결정한다. epsilon으로 flat을 만들거나 서로 다른 symbol의 동시 체결에 전역 순서를 만들지 않는다.

한 execution이 position 부호를 바꾸면 기존 episode의 `REVERSAL_CLOSE`와 새 episode의
`REVERSAL_OPEN`으로 수량을 분할한다. reported realized PnL은 closing allocation에 전부, opening에는 0을
배정한다. fee는 closing/opening 수량 비율로 source scale에서 배분하고 결정론적 잔여분을 opening에 두어
수량, asset별 fee와 PnL 합계를 보존한다. 모든 금융 source 값은 arbitrary-precision Decimal이며 평균값은
exact numerator/denominator로 유지하고 표시 직전에만 규정된 rounding을 적용한다.

관측된 flat-to-flat과 보존 검사를 통과한 episode만 `COMPLETE`다. 시작/종료가 관측되지 않거나 모순되거나
지원하지 않는 자료는 각각 `LEFT_CENSORED`, `RIGHT_CENSORED`, `INCONSISTENT`, `UNSUPPORTED`로 보존하고
추정으로 승격하지 않는다. Trade History는 execution과 gross realized PnL의 oracle, Position History는
종료 position aggregate constraint의 oracle이며 어느 한쪽으로 다른 쪽을 덮어쓰지 않는다.

reconciliation은 instrument/exact source symbol, direction, exact opened/closed instant, max quantity, closed volume과 gross PnL로
candidate graph를 만들고 unique one-to-one matching만 채택한다. 평균 entry/close price는 equality 기반
secondary evidence일 뿐 nearest heuristic이 아니다. tolerance는 source decimal scale, pinned step/tick,
settlement precision에서 field별로 계산하며 고정 magic number를 사용하지 않는다. `EXACT`와
`WITHIN_ROUNDING_TOLERANCE`만 분석 대상이다.

CSV에서 manual/API/bot/liquidation/ADL을 알 수 없으므로 execution origin은 `UNKNOWN`이고
`EXECUTION_ORIGIN_KNOWN` capability를 부여하지 않는다. import는 allocation, tolerance, match/status,
exclusion과 provenance를 canonical `ReconciliationManifest`에 기록한다. `LedgerRevision`은 manifest hash와
reconstruction policy version을 고정하며 Analysis는 이를 다시 추정하지 않는다. canonical input, pinned
terms와 version이 같으면 manifest hash가 같아야 한다.

계산식, 상태 전이, tolerance, 실패 결과와 golden scenario의 상세 정본은
[`docs/trading-review/TRADING_RECONSTRUCTION.md`](trading-review/TRADING_RECONSTRUCTION.md)다.

**이유**: 부분 체결, reversal, exact-second venue summary와 source별 반올림을 구현자 재량에 맡기면 같은
입력에서도 episode 경계, fee/PnL 귀속과 eligible 모집단이 달라진다. signed state machine, 보존식과
one-to-one constraint matching을 고정하면 모호함을 숨기지 않으면서 결과와 근거를 재현할 수 있다.

**관련**: ADR-054~058, `docs/DOMAIN.md` TR-I03~TR-I12,
`docs/trading-review/TRADING_RECONSTRUCTION.md`.

---

## ADR-060 — Trading Behavior Metric Definitions

**결정**: Trading Review 초기 세 Metric의 계산 정본을
[`docs/trading-review/TRADING_ANALYTICS.md`](trading-review/TRADING_ANALYTICS.md)로 고정한다. V1은 `FuturesPositionEpisode`만 사용하고
`COMPLETE`이면서 reconciliation이 `EXACT` 또는 `WITHIN_ROUNDING_TOLERANCE`인 episode만 eligible로
승격한다.

공통 outcome은 same-settlement-currency `netTradingPnl = realized profit - signed source fee`의 exact
Decimal 부호로 `LOSS | BREAKEVEN | WIN | UNAVAILABLE`을 정한다. 양수 fee는 cost, 음수 fee는 rebate이며
Funding은 제외한다. fee 누락이나 다른 fee asset valuation 누락으로 net PnL을 만들 수 없으면 gross PnL로
대체하지 않고 affected metric을 `MISSING_CAPABILITY`로 둔다.

`ENTRY_WITHIN_WINDOW_AFTER_LOSS`의 V1 window는 `0 < entry.openedAt - loss.closedAt <= PT30M`이다. 정확히
30분은 포함하고 같은 instant는 제외한다. loss는 reversal close로 종료됐어도 subject가 될 수 있지만
`REVERSAL_OPEN`은 일반 re-entry에 넣지 않고 별도 immediate-reversal evidence로 남긴다. same/different
instrument와 direction을 모두 허용한다. window 안 첫 `openedAt`을 찾고 그 instant의 모든 entry를 순서 없는
`relatedEntrySet`으로 연결한다. loss 하나는 entry 수와 관계없이 numerator를 최대 한 번만 증가시킨다.
analysis end까지 전체 window를 볼 수 없는 loss는 제외한다.

`INITIAL_EXPOSURE_CHANGE_AFTER_LOSS`는 위 relation을 그대로 재사용한다. initial exposure는 reconstruction이
고정한 첫 opening allocation 직후 수량에 그 execution price와 pinned contract multiplier를 곱한
initial notional이다. 같은 timestamp의 이후 increase나 다른 episode를 합산하지 않는다. primary는 각
related entry initial notional을 직전 loss episode initial notional로 나눈 ratio들의 중앙값
`NEXT_ENTRY_VS_LOSS_EPISODE_RATIO`다. 다른 settlement currency는 환산하지 않는다. supporting
`AFTER_LOSS_VS_PRIOR_BASELINE_RATIO`는 event 전에 이미 종료된 same-instrument, same-direction 과거 episode의
initial notional 중앙값만 사용하고 subject/loss, subject entry와 미래 episode를 제외한다. 전체 기간 미래
자료를 쓰는 descriptive baseline은 V1에 없으며 도입하면 별도 definition/version으로 만든다.

`WIN_LOSS_HOLDING_DURATION_DIFFERENCE`는 Trade History execution instant의
`holdingDuration = closedAt - openedAt`을 사용한다. breakeven과 unavailable은 win/loss group에 넣지 않는다.
primary는 `lossMedian - winMedian`이고 group별 distribution, mean과 median ratio는 supporting measure다.
duration 0과 reversal episode를 허용하며 outlier를 제거하지 않는다.

Metric 상태는 `AVAILABLE | INSUFFICIENT_SAMPLE | MISSING_CAPABILITY | NOT_APPLICABLE`만 사용하고 우선순위는
`NOT_APPLICABLE → MISSING_CAPABILITY → INSUFFICIENT_SAMPLE → AVAILABLE`이다. 계산 minimum과 Finding 노출
minimum을 분리하며 threshold는 permanent constant가 아니라 canonical `AnalysisConfig`의 versioned default다.
V1 계산 default는 re-entry loss 1, exposure pair 1, prior baseline 3, holding win/loss 각 2이고 Finding 노출
default는 각 subject/group 5다. threshold 변경은 새 AnalysisRun으로 재분석하고 계산 의미 변경은 Metric
Definition Version을 올린다.
표본 수만으로 confidence를 만들지 않는다.

Capability는 episode scope로 판정한다. 세 Metric은 net outcome의 `CLOSED_OUTCOME`/`FEES`, exact
execution-based 경계의 `STABLE_EPISODE_TIME`을 요구하며 exposure Metric은 `INITIAL_EXPOSURE`도 요구한다.
`STABLE_EPISODE_TIME`은 pinned manifest에 summary timestamp로 보정하지 않은 non-null execution
`openedAt`/`closedAt`이 있고 순서가 유효할 때만 부여한다. 다른 capability의 필요 여부와 missing result는
계산 정본의 matrix를 따른다.

모든 결과는 analysis period, definition/version, canonical config, population/eligible/excluded count와 이유,
subject/comparison membership, relation, scalar input, capability snapshot과 다음 evidence chain을 보존한다.

```text
BehaviorMetric → BehaviorObservation → FuturesPositionEpisode
→ PositionAllocation → TradingRecord → source CSV row
```

대용량 membership은 별도 immutable evidence artifact로 page할 수 있지만 logical result와 canonical hash에서
생략하지 않는다. 같은 LedgerRevision/ReconciliationManifest, definition versions와 config는 같은 population,
exclusion, scalar result와 evidence hash를 만든다.

**이유**: 자연어 이름만으로는 loss fee 처리, window 경계, 동시 cross-instrument entry, reversal, exposure
분모, 미래 baseline과 표본 부족을 구현자마다 다르게 해석할 수 있다. outcome, relation, comparison,
capability와 evidence를 함께 고정해야 같은 원장에서 재현 가능한 행동 결과를 만들고 unavailable을 실제
0과 구분할 수 있다.

**관련**: ADR-054~059, `docs/DOMAIN.md` TR-I04, TR-I09~TR-I13,
`docs/trading-review/TRADING_ANALYTICS.md`, `docs/trading-review/TRADING_RECONSTRUCTION.md`.

---

## ADR-061 — Trading Data Retention and Deletion

**결정**: Trading Review lifecycle의 상세 정본을
[`docs/trading-review/TRADING_DATA_LIFECYCLE.md`](trading-review/TRADING_DATA_LIFECYCLE.md)로 고정한다. Core가 private object storage의
raw CSV와 metadata, allowlist `SourceEvidenceSnapshot`, canonical ledger와 장기 결과를 소유하고 Compute는
job에 필요한 최소 payload와 terminal 후 최대 24시간의 encrypted runtime만 보관한다.

Raw CSV는 artifact별 envelope encryption으로 accepted import의 `acceptedAt + P7D`, rejected import의
`rejectedAt + PT24H`까지만 보관한다. non-terminal upload는 `uploadedAt + PT24H`에 만료한다. 기간은
`TRADING_DATA_POLICY_V1`에 고정하며 server configuration으로 연장하지 않는다. raw는 application backup과
object versioning에서 제외한다. 전송·저장 암호화, KMS 또는 동등한 key-management 경계, key version/rotation,
private object와 최대 5분의 job-bound signed read를 요구한다. key를 source/environment file에 저장하지 않는다.

Raw 만료 뒤에는 full line 대신 `SOURCE_EVIDENCE_MASK_V1` allowlist snapshot을 유지한다. UID는 snapshot에
남기지 않고 Trade/Order ID는 owner+artifact scope HMAC alias로 masking한다. Symbol, 시각, 수량, 가격, fee와
PnL은 owner evidence에 표시할 수 있지만 operator/log/AI에는 노출하지 않는다. UI는 이를 원본 행이 아닌
“원본 삭제 후 보존된 evidence snapshot”으로 표시한다. raw 삭제 뒤 Adapter reparse는 불가능하고 재업로드가
필요하지만 retained canonical record만 필요한 재분석은 가능하다.

사용자는 raw-only, ImportSession, Book, Account와 Member 범위 삭제를 요청할 수 있다. session 삭제는 그
session을 포함한 immutable LedgerRevision 전체와 종속 result를 purge하고, Book/Account/Member는 하위 scope를
cascade한다. 불변 데이터를 수정해 삭제를 흉내 내지 않는다. 같은 hash의 다른 owner object를 공유하거나
삭제하지 않는다. deletion request commit 즉시 정상 접근·신규 job·retry를 차단하고 24시간 안에 primary
DB/live object/Compute runtime을 purge한다.

Artifact는 `ACTIVE → RETENTION_SCHEDULED → DELETION_PENDING → DELETED | DELETION_FAILED`, deletion request는
`REQUESTED → CANCELLING_JOBS → PURGING_PRIMARY → PURGING_OBJECTS → COMPLETED | FAILED`를 사용한다. retry는
미완료 checklist만 idempotently 처리한다. `DELETED`/`COMPLETED`는 live object와 usable key/primary data가
실제로 없을 때만 사용하며 partial failure를 성공으로 표시하지 않는다. 모든 job/callback은
`deletionGeneration`을 확인하고 tombstone보다 오래된 결과를 저장하지 않는다.

Backup은 별도 암호화 경계에서 최대 30일 rolling retention을 사용한다. 정상 접근은 삭제 요청 즉시
차단하지만 backup의 최종 물리 제거는 live purge 완료 후 최대 30일이다. restore는 격리 상태에서 180일
보관하는 payload-free deletion ledger를 replay하고 삭제 scope 0건을 검증한 뒤에만 서비스를 연다.
Operational log는 30일, operator/deletion audit는 180일이며 raw row/UID/ID/fingerprint/Symbol/시각/수량·가격·
fee·PnL·filename/path를 기록하지 않는다. operator 거래 접근은 기본 차단하고 승인·MFA·ticket·최대 30분의
break-glass와 audit를 요구한다.

AI Summary/Query는 MVP 밖이다. 별도 ADR, 사용자 동의와 provider retention/no-training 확인 전에는 Trading
Review 데이터를 외부 AI provider에 보내지 않는다. 이후에도 raw/UID/fingerprint/full Trade·Order ID/source
row는 금지하고 allowlist Metric/evidence summary와 Symbol·금액 masking만 후보로 삼는다.

각 import는 `dataPolicyVersion`, `retentionPolicy`, `maskingPolicyVersion`, `rawExpiresAt`,
`evidenceRetention`, `deletionPolicyVersion`을 고정해야 accept할 수 있다. 정책 변경은 신규 import부터
적용하며 기존 raw TTL을 소급 연장하지 않는다. redaction/access/deletion 강화와 explicit user deletion은
모든 version에 즉시 적용한다.

**이유**: full raw를 영구 보관하지 않으면서 사용자에게 계산 근거를 제공하고, immutable ledger·비동기
job·backup이 삭제 권리를 무력화하지 않게 하려면 retention clock, evidence 대체물, tombstone과 restore
순서를 하나의 계약으로 고정해야 한다. 7일/24시간은 초기 Adapter 결함 복구 창과 raw 노출 부담을 구분한
MVP 절충이고 30일 backup 상한은 재해 복구와 최종 삭제 시점을 동시에 명시한다.

**확정된 MVP 기본값**: accepted raw 7일, rejected/non-terminal raw 24시간, live purge 24시간, backup 30일,
operational log 30일, audit/deletion ledger 180일, Option B evidence snapshot과 위 상태/접근 경계.

**운영 configuration**: bounded retry 횟수·backoff·alert threshold와 provider adapter 식별자는 설정할 수
있지만 확정 기간, 상태 의미, masking allowlist와 SLA를 바꿀 수 없다.

**법률 검토 필요**: 출시 지역의 필수 보관/삭제 의무, audit 기간, subprocessor/backup 고지와 legal hold.
검토 전 임의의 장기 보관이나 legal hold를 추가하지 않는다.

**후속 결정 대상**: ADR-062로 확정한 versioning/reprocessing의 persistence/OpenAPI/worker,
deletion worker와 cloud KMS/backup 제품 선택, 향후 AI data boundary.

**관련**: ADR-054~060, `docs/DOMAIN.md` TR-I01~TR-I24,
`docs/trading-review/TRADING_DATA_LIFECYCLE.md`.

---

## ADR-062 — Trading Analysis Versioning and Reprocessing

**결정**: Trading Review version compatibility, 재처리와 result lineage의 상세 정본을
[`docs/trading-review/TRADING_VERSIONING.md`](trading-review/TRADING_VERSIONING.md)로 고정한다. 하나의 `analyticsVersion` 대신
`sourceDialectVersion`, `adapterVersion`, `normalizerVersion`, `canonicalSchemaVersion`,
`instrumentTermsVersion`, `reconstructionPolicyVersion`, `reconciliationVersion`,
`reviewUnitSchemaVersion`, `metricDefinitionVersion`, `findingRuleSetVersion`, `analysisConfigVersion`,
`evidenceSchemaVersion`, `dataPolicyVersion`을 분리한다. 사용자에게 의미 있는 definition/schema/policy는
명시적 immutable version, 실행 artifact는 immutable `implementationDigest`, config와 합성 VersionSet은
canonical serialization hash로 식별한다. source commit이나 mutable image tag만으로 runtime version을
식별하지 않는다.

version registry는 `ACTIVE | DEPRECATED | READ_ONLY | UNAVAILABLE`을 사용한다. 구현 artifact를 영구 보관한다고
가정하지 않으며, old implementation이 없어 동일 version replay가 불가능해도 lifecycle상 남아 있는 result
payload와 version metadata는 조회할 수 있다. 각 producer/consumer는 exact compatibility를 선언하고 unknown
field/forward compatibility는 schema가 명시한 경우만 허용한다. 호환되지 않는 version을 가장 가까운 version으로
대체하거나 암묵 변환하지 않는다.

accepted record, `LedgerRevision`과 완료된 `TradingAnalysisResult`는 수정하지 않는다. Adapter/normalizer 변경은
active raw에서 다시 파싱해 새 Revision을 만들고, canonical schema 변경은 등록된 lossless migration 또는 raw
reparse로 새 Revision을 만든다. instrument terms, reconstruction 또는 reconciliation 변경은 retained compatible
canonical record로 새 manifest와 Revision을 만든다. Metric, Finding 또는 `AnalysisConfig` 변경은 compatible
기존 Revision으로 새 `TradingAnalysisRun`을 만든다. Finding-only 재평가도 immutable result/evidence 경계를
위해 새 Run이다. data policy 변경은 계산 재실행이 아니라 ADR-061 lifecycle로 처리한다.

재처리는 기존 ImportSession이나 AnalysisRun을 다시 열지 않고 Core 소유 `TradingReprocessingRun`으로 추적한다.
type은 `REPARSE_SOURCE | REBUILD_LEDGER | RERUN_RECONSTRUCTION | RERUN_ANALYTICS |
REEVALUATE_FINDINGS`, status는 `PENDING → VALIDATING_INPUT → RUNNING → COMPLETED | FAILED | CANCELLED`다.
새 Revision과 Analysis를 함께 요청해도 완전한 결과, hash, lineage와 deletion generation 검증 전에는 어느
산출물도 current 결과로 publish하지 않는다. 실패·취소는 기존 정상 Review와 latest pointer를 바꾸지 않는다.

입력 가용성은 `RAW_AND_CANONICAL | CANONICAL_ONLY | RESULT_ONLY | DELETED`로 구분한다. raw 삭제 뒤
`SourceEvidenceSnapshot`은 Adapter 입력을 대체하지 않으며 reparse는 실패한다. compatible canonical이 남으면
reconstruction/analytics는 가능하고 result만 남으면 기존 조회만 가능하다. 재업로드는 새 ImportSession이며
owner/Book/source identity와 conflict 검증 뒤에만 기존 lineage에 연결한다. 삭제된 artifact를 재처리하려고
backup에서 복원하지 않는다.

새 version 배포는 기존 결과를 자동 reparse/rebuild/rerun하지 않고 결과 조회도 lazy reprocessing을 유발하지
않는다. 기본 trigger는 사용자 요청 또는 승인된 migration plan이다. bug/security/correctness incident의
대량 재처리는 별도 plan, 대상, notification, capacity와 audit가 필요하고 항상 새 Revision/Run을 만든다.
우선순위는 `Deletion > Security hold > Reprocessing > New analysis`이며 법률상 hold는 별도 결정 전 만들지
않는다. 여기서 security hold는 incident 동안 계산/publication을 멈추는 운영 gate이고 retention을 늘리는
legal hold가 아니다.

idempotency key는 owner/Book, source Revision content hash, optional source result hash, target VersionSet hash,
optional AnalysisConfig hash와 reprocessing type의 canonical hash다. 생성 시각, random ID, worker와 attempt는
제외한다. 같은 key의 진행 중 요청은 기존 run을, 성공 요청은 기존 immutable result를 반환한다. 실패 retry는
같은 key와 새 attempt/run을 `retryOf` lineage로 연결한다.

lineage는 여러 ImportSession/Revision을 표현할 수 있는 DAG이며 parent Revision IDs, optional parent Run,
source ImportSession IDs, reprocessing run/type/reason, source/target VersionSet, initiator, input availability,
result hash와 created time을 보존한다. cycle과 cross-owner/Book parent는 금지한다. latest는 mutable pointer일 수
있지만 fully validated `COMPLETED` Revision/Result만 가리킨다. 과거/현재 결과는 source Revision, definition
versions, config, reason, created time과 difference summary를 구분해 조회한다.

기간 trend는 Metric definition, period를 제외한 canonical config, outcome basis, comparison definition,
review timezone/timezone database, required capability set과 ReviewUnit schema가 모두 같을 때만 비교한다. 다르면
`NOT_COMPARABLE_VERSION`이며 최신 VersionSet으로 과거 기간 전체를 다시 완료해야 새 comparable series를 만든다.
재처리 diff는 version이 다른 old/new 결과를 병렬 설명할 수 있지만 기간 trend가 아니며 숫자 변화의 원인을
자동 단정하지 않는다.

failure taxonomy는 `VERSION_UNAVAILABLE`, `VERSION_INCOMPATIBLE`,
`REPROCESSING_SOURCE_UNAVAILABLE`, `REPROCESSING_NOT_SUPPORTED`,
`CANONICAL_SCHEMA_INCOMPATIBLE`, `INSTRUMENT_TERMS_UNAVAILABLE`, `TARGET_VERSION_RETIRED`,
`REPROCESSING_CONFLICT`, `REPROCESSING_CANCELLED`, `RESULT_HASH_MISMATCH`,
`STALE_RESULT_AFTER_DELETION`, `LINEAGE_INCONSISTENT`를 사용하고 trend 불일치는
`NOT_COMPARABLE_VERSION`으로 표현한다. 같은 canonical source/terms/target
VersionSet/config는 ADR-059/060의 canonical JSON, Decimal, ordering, timezone 규칙으로 같은 result hash를
만들어야 하며 불일치는 publish하지 않는다.

**이유**: parser, schema, terms, 복원, Metric과 Finding은 서로 다른 속도로 바뀌고 raw는 짧게 보관된다. 변경을
한 version에 숨기거나 기존 결과를 덮어쓰면 어떤 정의로 계산됐는지, raw 없이 무엇을 재실행할 수 있는지,
숫자가 왜 달라졌는지 설명할 수 없다. immutable 결과와 명시적 compatibility/lineage/publication 경계가
재현 가능성과 최신 정의 재계산을 동시에 보장한다.

**확정된 도메인 계약**: 위 version taxonomy/identifier, registry 상태, compatibility fail-fast, 변경별 새
Revision/Run, ReprocessingRun/type/status, input availability, 자동 재처리 금지, idempotency, DAG lineage,
publication, historical view, trend comparability, lifecycle 우선순위, failure와 deterministic hash.

**운영 configuration**: bounded retry/backoff, rate limit, batch size, 동시 실행 capacity, notification channel과
alert threshold. 이 값은 상태 의미, 삭제 우선순위, compatibility와 immutable publication을 바꿀 수 없다.

**migration plan 필요**: system-wide bug/security/correctness fix, canonical schema migration, deprecated version
retirement와 대규모 재계산.

**후속 구현 결정**: persistence/OpenAPI, queue/worker, registry 배포 방식, full payload diff 보관, Web UI와 과금.

**관련**: ADR-054~061, `docs/DOMAIN.md` TR-I25~TR-I38,
`docs/trading-review/TRADING_VERSIONING.md`.

---

## ADR-063 — Trading Review API and Persistence Boundaries

**결정**: Trading Review의 정확한 public/internal HTTP schema는 `openapi/core-api.yaml`과
`openapi/compute-api.yaml`, API 의미와 흐름은 `docs/trading-review/TRADING_REVIEW_API.md`, 논리 persistence 경계는
`docs/trading-review/TRADING_REVIEW_PERSISTENCE.md`로 고정한다.

Web은 JWT Cookie/CSRF가 적용된 Core public API만 호출하고 Compute를 직접 호출하지 않는다. Compute는 기존
`X-Internal-Api-Key` 하나와 network isolation/TLS를 사용하는 내부 API만 제공한다. Import, Analysis,
Reprocessing과 Deletion은 callback 없이 polling하며 Core의 기존 durable dispatch pattern을 재사용한다.
Core Aggregate 생성/상태 전이와 dispatch를 같은 DB transaction에서 만들고 원격 HTTP는 transaction 밖에서
idempotently 수행한다. Compute는 Core table을 직접 수정하지 않는다.

Raw upload는 MVP에서 Option A를 선택한다. Web은 artifact당 최대 50 MiB의 `text/csv` 또는
`application/vnd.ms-excel` file을 multipart로 Core에 보내며 file upload도 CSRF 예외가 아니다. Core는 raw
SHA-256/size를 streaming 검증하고 artifact별 envelope encryption으로 private object storage에 저장한다.
encrypted write/verification이 끝나야 role slot을 채우며 partial upload는 resource를 만들지 않는다. 두 role이
준비돼도 validation은 별도 command 전에는 시작하지 않는다. filename은 path/identity가 아니고 raw lifecycle과
함께 삭제한다. source cell은 실행하지 않으며 향후 CSV export는 formula injection을 escape한다.

Compute input은 public URL이나 영구 download URL이 아니라 최대 5분의 single-read, job-bound signed artifact
grant다. 만료는 retryable attempt failure이며 Core가 raw TTL/deletion generation을 다시 확인해 새 grant로
재시도한다. 생성 replay·pre-create binding·조건부 grant update·최종 attempt 검증은
ADR-064를 따른다. terminal 대용량 output은 response에 records를 inline하지 않고 opaque payload ID, media type,
size/hash/expiry로 전달한다. Core가 internal endpoint에서 stream-download해 장기 저장하고 ack한 뒤 Compute는
cleanup할 수 있으며 terminal runtime/payload는 어떤 경우에도 24시간을 넘기지 않는다.

Core는 Account/Book/Import/Artifact metadata, evidence snapshot, canonical record, immutable Revision/manifest,
Analysis/Reprocessing/Deletion, durable dispatch, 장기 result와 latest pointer를 소유한다. Compute는 Job/Attempt,
input lease와 terminal payload만 소유한다. 하나의 `TradingRecord`는 한 owner/Book에 속하고 같은 owner/Book의
여러 Revision이 같은 immutable record를 참조할 수 있다. Revision membership은 별도
`LedgerRevisionRecord` relation이다. record 행의 재사용 범위는 ADR-101이 한 source evidence로 좁힌다. artifact/source row snapshot은 여러 canonical record provenance가
공유한다. cross-user logical/physical deduplication은 금지한다.

accepted record, Revision membership, manifest와 completed result는 immutable이다. correction/reprocessing은
새 Revision/Run을 만든다. mutable `latestRevisionId`/`latestAnalysisRunId`는 immutable payload와 분리하고,
fully validated `COMPLETED` publication transaction에서만 갱신한다. 새 Revision+Analysis 재처리는 child를
staging으로 만들고 hash, DAG lineage, attempt와 deletion generation을 검증한 뒤 pointer 쌍과 함께 원자적으로
publish한다. 실패/취소는 기존 result/latest를 바꾸지 않는다.

Public command는 1~128자의 opaque `Idempotency-Key`를 사용한다. same key/same canonical payload는 최초
resource를 반환하고 different payload는 `409`다. transport replay는 최소 24시간 보관하며 Aggregate가 더
오래 남는 validation/analysis/reprocessing/deletion은 logical key와 deterministic-success uniqueness도
유지한다. Analysis logical key는 Revision content/manifest hash + Analytics VersionSet hash + config hash +
owner/generation, reprocessing key는 ADR-062 canonical identity다. Compute dispatch는 별도 persistent key와
request fingerprint를 사용한다.

Evidence API는 Metric membership, ReviewUnit과 paged allocation→record→snapshot chain을 단계별로 제공한다.
raw bytes/full row/download URL은 반환하지 않는다. raw 삭제 뒤에는 versioned allowlist snapshot,
`rawAvailability=DELETED`, masked identifier와 reparse 불가를 정직하게 표시한다. 다른 owner의 resource는
존재하지 않는 resource와 같은 `404`다.

Deletion은 target별 async public command와 request status로 제공한다. tombstone/deletion generation을 먼저
commit해 access/admission/retry를 막고 DB/object/DEK/Compute runtime은 fixed checklist와 retry로 purge한다.
분산 transaction은 가정하지 않는다. 일부 purge를 완료로 표시하지 않으며 late result는 discard한다.
Reprocessing은 source availability, exact target VersionSet/type/config와 lineage를 고정한 별도 async Run이고
raw가 없는 reparse나 unavailable/incompatible target을 대체 실행하지 않는다.

금융 Decimal은 public/internal Trading Review schema에서 JSON string으로 전달하고 source scale을 별도
보존한다. ratio/percentage point는 exact rational, duration은 integer microseconds, canonical timestamp는
UTC RFC 3339, source local time은 timezone과 분리한다. Position History의 second-precision local timestamp도
pinned source timezone을 적용한 exact instant로 표현한다. Error는 `code`, safe `message`, `traceId`, `retryable`, optional allowlisted
`details`를 사용하고 raw value/identifier/storage locator를 포함하지 않는다. malformed/auth/hidden/conflict/
size/media/semantic/temporary failure는 각각 400/401·403/404/409/413/415/422/503으로 구분하며 비동기 domain
failure는 최초 `202`와 이후 terminal status를 분리한다.

**이유**: 선행 도메인 계약만으로는 구현자가 upload termination, record membership, long-running transaction,
large payload, duplicate/stale terminal 결과와 public error를 각자 다르게 선택할 수 있다. Core 장기 소유와
Compute 제한 runtime, 명시적 polling/idempotency/publication을 schema까지 고정하면 source fidelity,
evidence와 immutable reprocessing/deletion을 서비스 경계에서 잃지 않고 Core/Compute를 독립 구현할 수 있다.

**확정된 계약**: public/internal API 분리, Option A upload와 50 MiB/media type, explicit validation, polling,
5분 artifact grant, opaque large terminal payload와 acknowledgement, Core/Compute ownership, logical transaction,
idempotency, immutable result/latest pointer, evidence/deletion/reprocessing API, Decimal/time/error semantics.

**server configuration**: polling interval, bounded retry/backoff, worker lease/heartbeat, alert threshold와 cleanup
실행 주기. 상태, hash, retention hard limit과 access 의미를 바꿀 수 없다.

**infrastructure limit**: proxy streaming/body overhead, KMS/object storage implementation, database/index type,
queue capacity. public 50 MiB 상한보다 낮은 body limit은 허용하지 않는다.

**후속 성능 검증**: 최대 upload의 Core memory/latency, terminal payload streaming, evidence pagination과 purge
latency. 변경이 필요하면 OpenAPI/ADR version을 함께 갱신한다.

**관련**: ADR-017, ADR-040~041, ADR-047, ADR-054~062,
`docs/trading-review/TRADING_REVIEW_API.md`, `docs/trading-review/TRADING_REVIEW_PERSISTENCE.md`.

---

## ADR-064 — Trading Review Normalization Grant Renewal and Attempt Retry

**상태**: 확정. ADR-063의 최대 5분 single-read grant와 polling/job 경계를 구체화한다.

**결정**: normalization 생성 POST는 하나의 Compute job을 멱등 접수한다. 생성 fingerprint는
계산 의미 입력, Core logical/import ID, `deletionGeneration`, **최초** `attemptToken`을 포함하고
signed `accessUri`와 `expiresAt`은 제외한다. 같은 key/fingerprint의 응답 유실 replay는 최초
`202/jobId`를 반환하며 저장된 grant/token을 바꾸지 않는다. 최초 grant가 이미 만료됐더라도 replay를
거절하지 않는다. 같은 생성 key와 다른 token 또는 계산 입력은 `409`다.

Core는 `POST /trading-review/normalization-jobs/{jobId}/grant-updates`에서 별도의
`Idempotency-Key`, `expectedGrantRevision`, `expectedAttemptToken`으로 조건부 갱신한다.
`REPLACE_QUEUED_GRANTS`는 worker가 아직 claim하지 않은 `PENDING` job의 같은 token과 두 새
grant를 교체한다. `START_RETRY_ATTEMPT`는 실패·lease 만료로 닫힌 `RUNNING` attempt 다음에
이전에 사용하지 않은 새 token과 두 새 grant를 등록한다. 두 경우 모두 revision을 단조 증가시키고
기존 grant/ArtifactLease를 닫는 transaction을 사용한다. live worker lease, terminal/cancelled job,
변경된 input/version/generation, 소모된 grant의 재사용, stale CAS를 거절한다. 동일 갱신 key/body는
원래 receipt만 재반환하며 이전 요청의 지연 도착이 새 revision을 덮지 못한다.
Compute의 generation 비교는 job에 pin한 값과 갱신 요청값의 비교다. Core deletion tombstone이
Compute cancel보다 먼저 commit된 짧은 구간에 이전 generation 요청이 도착할 수 있다.
그 경우 Compute 갱신이 먼저 성공해도 Core는 새 grant 발급을 중단하고 publication에서 현재
generation을 다시 검사하므로 삭제된 결과를 장기 저장하지 않는다.

Compute는 `PENDING`/lease 없는 `RUNNING` 상태를 유지하며 status에 현재 token/generation,
grant revision, 필요한 갱신 동작과 `grantRefreshDeadlineAt`을 노출한다. 첫 claim 전 만료는
`REPLACE_QUEUED_GRANTS`, claim 이후의 만료·부분 소비·worker crash는
`START_RETRY_ATTEMPT`다. 만료된/소모된 single-read grant로 자동 재claim하지 않는다.
Compute는 DB 시각으로 기한을 판정한다. admission 때 고정한 `grantRenewalCutoffAt`과
대기 동작이 처음 필요해진 시각 + bounded wait window 중 이른 시각을 현재
`grantRefreshDeadlineAt`으로 저장한다. 같은 대기 동작의 replay/중복 갱신은 기한을 연장하지
않는다. 성공한 갱신 뒤 다시 대기가 필요하면 새 window를 시작하되 admission cutoff를
넘을 수 없다. 기한을 넘기거나 bounded attempt budget을 소진하면 safe `FAILED`로 끝내고
job을 되살리지 않는다. 대기 중에도 해당 job은 active capacity를 소비한다. window,
admission cutoff와 retry budget은 bounded 운영 설정이고, 현재 deadline은 status에 반환한다.

생성 전 `jobId`가 없으므로 grant의 job binding은 Core가 이미 아는
`coreLogicalJobId + coreImportSessionId + coreArtifactId + artifactRole + rawSha256 +
attemptToken + deletionGeneration`에 서명한다. Core는 단일 read와 만료/삭제를 redemption에서
검증하고 Compute는 pinned descriptor 및 받은 bytes의 size/hash를 검증한다. Compute job ID를
grant 발급의 선행 조건으로 삼지 않는다.

`COMPLETED` descriptor/payload와 `FAILED` status는 최종 attempt token과 deletion generation을
전달한다. Core는 long-term publication 전에 current generation, expected input/version,
attempt token과 `resultHash`를 비교한다. normalization `resultHash`는 ADR-066의 공개
digest manifest hash이며 runtime token/time을 포함하지 않는다. `payloadSha256`은
응답 entity body exact bytes의 hash다. Acknowledgement는
payload의 token/generation/hash와 job 관계를 검증한다. 삭제 후 stale payload는 Core가
publication 없이 명시적 discard acknowledgement를 보내고, Compute는 그 payload만 정리한다.
`FAILED`에는 별도 terminal payload가 없고 status의 structured safe failure만 있다.

terminal `FAILED` 이후 허용되는 재시도는 **새 Compute key/job와 새 Core logical dispatch ID**를
만든다. 원래 `coreImportSessionId`와 계산 pin을 유지하고 Core durable dispatch의 `retryOf`
lineage로 연결한다. terminal job은 갱신으로 재개하지 않는다.

Backtest는 ADR-044의 20개 pool과 `BACKTEST_CAPACITY_EXCEEDED`/30초
`Retry-After`를 유지한다. Trading Review normalization/analytics는 별도의 bounded active-job
pool을 공유하며 그 수치는 배포 설정이다. `PENDING`, `RUNNING`, grant/retry 대기 중인 job은
capacity를 소비한다. 새 Trading Review job이 자기 pool에서 거절되면 job/idempotency record를
만들지 않고 `503 TRADING_REVIEW_CAPACITY_EXCEEDED`와 초 단위 `Retry-After`를 반환한다.
기존 job replay와 grant update는 신규 admission이 아니다.

**근거**: 응답 유실에는 원래 acceptance를 재사용하고, 대기열 만료와 부분 소비에는 명시적 CAS
갱신이 필요하다. 매 실패마다 새 Compute job을 만드는 방식은 single-read 문제는 해결하지만
활성 logical job의 중복 admission과 stale publication을 Core가 여러 job 사이에서 조정하게 한다.
따라서 terminal 이전에는 동일 job의 명시적 갱신, terminal 뒤에는 새 job/lineage를 사용한다.
원본 행·UID·full source ID·signed URI·거래값은 operational log/metric/error에 기록하지 않는다.
인증된 암호화 terminal payload에는 정본의 allowlisted canonical/evidence 거래 필드를 유지한다.

**관련**: ADR-044, ADR-061~063, `docs/trading-review/TRADING_REVIEW_API.md`,
`docs/trading-review/TRADING_REVIEW_PERSISTENCE.md`, `docs/trading-review/TRADING_REVIEW_ACCEPTANCE.md`,
`openapi/compute-api.yaml`.

---

## ADR-065 — Trading Import normalization orchestration and bounded failure

**상태**: 확정. ADR-058/061~064의 Import 범위와 실행·발행 의미를 구체화한다.

**LedgerRevision 범위**: Revision은 하나의 TradingBook과 명시적으로 고정한 source import set, role별 Artifact ID/SHA-256, inputSetHash, target VersionSet 및 결과 schema/hash 쌍으로 만든 불변 거래 원장이다. MVP source import set은 정확히 하나의 TradingImportSession이며 Trade/Position History artifact 각 하나다. 두 번째 Import는 첫 Revision의 record를 암묵적으로 누적하거나 기존 Revision을 덮어쓰지 않는다. Revision membership은 해당 입력 집합에 한정되며, 다른 Session의 같은 거래는 ADR-101에 따라 별도 record 행이다. 재처리는 원 입력 집합을 명시적으로 고정한 새 Revision을 만들며, 같은 logical input/VersionSet/결과 쌍의 retry는 성공 Revision 하나를 반환한다. latestRevisionId는 가장 최근에 발행한 범위 한정 Revision pointer이며 전체 계정 이력의 합집합이 아니다. 분석은 한 pinned Revision 또는 명시적 AnalysisDatasetSnapshot을 사용한다. 여러 Revision의 통합, 기간 중복과 충돌 해소는 후속 Dataset composition 계약이다. 같은 입력/VersionSet/결과 쌍의 canonical normalization result hash는 결정적으로 같다.

**입력 identity**: `inputSetHash`는 `hashSpecificationVersion=TRADING_INPUT_SET_HASH_V1`, Book ID, 정렬된 source Import Session IDs, role별 Artifact ID/원본 SHA-256, source/review timezone, 선언된 product/mode와 exact nested normalization target VersionSet으로 구성한 `NormalizationInputIdentity`만의 SHA-256이다. 정본 root/schema, RFC 8785 canonical UTF-8 byte 규칙, 정렬, 고정 vector는 `docs/trading-review/compute-protocol/TRADING_NORMALIZATION_IDENTITY.md`가 규정한다. VersionSet은 Core `TargetTradingVersionSet`의 normalizer/reconstruction component와 각 component/hash 및 합성 hash를 그대로 포함하고 analytics는 생략한다. Compute는 이 전체 identity를 받아 독립 재계산한다. content length/media type은 검증 descriptor로 pin하되 hash에서는 제외한다. logical normalization idempotency key는 owner ID + inputSetHash + 결과 schema/hash 쌍 + deletionGeneration이다. Core Run ID, 실행 attempt/token, dispatch/job ID, retry policy, signed accessUri, expiresAt, grant revision, 시각 및 결과 쌍은 inputSetHash에서 제외한다. Compute 생성 key는 ADR-064대로 별도이며 최초 attempt token과 Core Run ID 및 결과 쌍을 pin한다. 동일 artifact ID에 다른 SHA-256이 제시되면 `ARTIFACT_IDENTITY_CONFLICT`(409)이고 새 결과를 만들지 않는다.

**Artifact access**: Core Artifact Storage port가 artifact 하나만 읽는 read-only, 최대 5분 single-read ArtifactReadGrant를 발급한다. Compute에는 영구 object key나 storage credential을 전달하지 않는다. URI path/query에는 filename, Binance UID, Symbol 및 거래값을 넣지 않고 URI/query를 application log·metric·error에 기록하지 않는다. URI/만료 시각을 Revision/결과에도 저장하지 않는다. Compute는 staging 다운로드의 byte size와 SHA-256이 pinned descriptor와 일치함을 검증한 뒤에만 normalize한다. staging은 terminal/취소 시 즉시 정리 대상이고 늦어도 runtime TTL에 purge한다. 만료는 동일 원본의 새 grant로 갱신할 수 있다. claim 전에는 queued grant 교체, claim 후 실패는 새 attempt token으로 ADR-064 CAS를 사용한다. staging 완료 뒤 새 URI는 계산 입력을 바꾸지 않는다. raw TTL/삭제 후에는 grant를 발급하지 않고 reupload를 요구한다. Core↔Compute는 `REFINVEST_INTERNAL_API_KEY` 하나를 `X-Internal-Api-Key` 헤더로 사용한다.

**실행과 공개 상태**: `REJECTED`는 CSV/schema/product/mode/identity 충돌 같은 결정적인 입력·지원 정책 거부에만 사용한다. transient Compute/네트워크/storage 실패는 자동 재시도 중 `VALIDATING`을 유지한다. versioned RetryPolicy(policyVersion, maxAttempts, maxElapsedTime, initialDelay, maxDelay, jitter)를 admission에 pin하며 수치는 배포 설정이다. 소진 시 `PROCESSING_FAILED`로 끝나고 Revision은 없다. retained active raw와 같은 입력/VersionSet으로 명시적 `RetryTradingImportSession`을 실행하면 새 NormalizationRun/execution attempt와 audit event를 남기되 logical input fingerprint는 유지한다. raw TTL 만료면 `SOURCE_ARTIFACT_EXPIRED`와 `REUPLOAD_REQUIRED`를 반환한다. 삭제 요청 후 retry는 금지한다. 운영 자동 재개도 합법 상태 전이와 audit event를 남긴다.

**Publication**: Core는 validated `COMPLETED` Compute descriptor/payload의 current run/attempt, inputSetHash, target VersionSet, Run/Job 결과 쌍, deletion generation, transport bytes hash와 ADR-066의 count/section/manifest/result hash를 검증한다. Revision membership·manifest·quality·capability를 staging에서 전부 검증한 다음 LedgerRevision insert와 Session `ACCEPTED`, latest pointer 갱신을 한 publication transaction에서 commit한다. 부분 결과는 조회되지 않는다. stale generation/attempt 또는 input/version 불일치는 `OBSOLETE` 처리하고 publish하지 않는다. 결과 pin 불일치는 `RESULT_VERSION_PIN_MISMATCH`로 실패하며 publish하지 않는다. Compute payload `PERSISTED` ACK는 Core commit 뒤에만 보낸다. ACK 실패는 ACK만 멱등 재시도하며 Revision을 다시 만들지 않는다. 삭제된 결과는 ADR-064의 `DISCARDED_STALE` ACK를 사용한다.

**오류 분류**: `INPUT_SET_HASH_MISMATCH`는 expected 값과 Compute의 identity 재계산값 불일치, `INPUT_HASH_SPECIFICATION_UNSUPPORTED`는 미지원 규격이다. 둘 다 계약/배포 무결성 실패이며 CSV `REJECTED`가 아닌 `PROCESSING_FAILED`, 자동 동일 요청 retry 금지다. `SOURCE_CONTENT_HASH_MISMATCH`는 grant 다운로드 bytes와 선언된 Artifact SHA-256 불일치다. 결과 transport/count/section/manifest/overall 불일치는 ADR-066의 개별 failure code로 구분한다. `ARTIFACT_REFERENCE_EXPIRED`는 grant 만료로 자동 retry 대상, `SOURCE_ARTIFACT_EXPIRED`는 raw TTL로 재업로드 필요, `SOURCE_CONTENT_LENGTH_MISMATCH`는 bytes 길이 불일치, `ARTIFACT_IDENTITY_CONFLICT`는 같은 artifact ID에 다른 hash가 제시된 409다. 모두 publication 금지이며 상세 retry/terminal/ACK/공개·마스킹 규칙은 `docs/trading-review/TRADING_VERSIONING.md` §14를 따른다. 공개 failure는 code/retryable/userAction/occurredAt만 안전하게 노출한다.

**관련**: `docs/DOMAIN.md`, `docs/trading-review/compute-protocol/TRADING_NORMALIZATION_IDENTITY.md`, `docs/trading-review/TRADING_REVIEW_API.md`, `docs/trading-review/TRADING_REVIEW_PERSISTENCE.md`, `docs/trading-review/TRADING_REVIEW_ACCEPTANCE.md`, 두 OpenAPI.

---

## ADR-066 — Trading Normalization public result integrity

**상태**: 확정. ADR-065의 결과 무결성 의미를 구체화한다. 정본은 [`TRADING_NORMALIZATION_RESULT_INTEGRITY.md`](trading-review/compute-protocol/TRADING_NORMALIZATION_RESULT_INTEGRITY.md)다.

Compute 내부 `ReconciliationManifest`/`NormalizationResult` 전체 필드를 공개 `manifestHash`/`resultHash` 입력으로 쓰지 않는다. publication에 필요한 내부 필드는 공개 DTO에 추가하고, 필요 없는 내부 필드는 계약 hash에서 제외한다. 별도 내부 audit hash는 허용하지만 공개 계약 이름으로 보내지 않는다. Core는 Compute 계산 자체를 재실행하지 않고 수신 DTO와 staging의 완전성, count, 참조 및 공개 의미 hash를 독립 검증한다.

`payloadSha256`은 단일 resource의 정확한 응답 entity body bytes, `manifestHash`는 공개 manifest projection, `sectionHash`는 정렬된 공개 section, `resultHash`는 공개 digest manifest의 RFC 8785 JCS/SHA-256이다. 공개 결과 hash 규격 `TRADING_NORMALIZATION_RESULT_HASH_V1`은 input hash 규격과 별도다. 실행 시각/locator/attempt/deletion generation은 semantic hash에서 제외하되 publication gate에서 별도 검증한다. V1 hash 입력을 변경하지 않는다. 새 규격은 V2, 새 vector, Core/Compute 호환성 pin 및 새 LedgerRevision으로만 도입한다. 미지원 schema/spec은 발행하지 않고 `PROCESSING_FAILED`로 종료한다.

**2026-10-21 명확화 — V1 manifest `counts`**: V1 `manifestHash` 입력은 수신한 공개 `ReconciliationManifestPayload`에서 `manifestHash` 하나만 제거한 객체이며 required `counts`를 포함한다. `TRADING_NORMALIZATION_RESULT_INTEGRITY.md`의 필수 필드 목록에서 `counts`가 빠졌던 것은 문서 누락이다. 포괄 projection 규칙, Compute OpenAPI의 required schema, 고정 vector 및 기존 Core·Compute logical hash 구현은 모두 포함 규칙을 따른다. 수신 `counts`를 staging에서 재계산한 값으로 치환해 hash하지 않고, manifest hash와 실제 count를 각각 검증한다. 이번 정정은 V1 알고리즘·`TRADING_NORMALIZATION_RESULT_HASH_V1`·고정 vector·기존 결과를 변경하지 않으므로 LedgerRevision 또는 normalization result를 재처리하지 않는다. 향후 hash 입력 필드를 실제로 바꾸려면 새 specification version과 vector가 필요하다.

---

## ADR-067 — Bounded Trading Normalization Result Delivery V1

**상태**: 확정. ADR-063/065/066의 단일 terminal resource에 크기·메모리·실패 경계를 추가한다. 정본은 [`TRADING_NORMALIZATION_RESULT_DELIVERY.md`](trading-review/compute-protocol/TRADING_NORMALIZATION_RESULT_DELIVERY.md)다.

Core는 Run 시작 시 `NormalizationResultDeliveryPolicy(RESULT_DELIVERY_V1, SINGLE_RESOURCE, maxAcceptedPayloadBytes, [identity])`를 Compute create request에 고정한다. Compute는 자체 운영 상한과 Core 광고 상한 중 작은 값을 실제 직렬화된 UTF-8 JSON entity bytes에 적용하고, 초과 결과를 `COMPLETED`로 발행하지 않는다. 기존 vendor JSON media type을 유지한다. 크기와 `payloadSha256`은 같은 exact response body bytes를 대상으로 하며 header/framing은 제외한다. Policy, byteSize, encoding, locator/expiry는 inputSetHash와 semantic resultHash 밖이다.

Core는 Content-Length 사전 검사와 실제 stream count를 모두 적용하고, 보호된 임시 spool에 incremental SHA-256을 계산한다. 전체 transport hash와 길이 확인 전 parse/staging을 금지한다. 이후 전체 JSON tree 없이 streaming parser와 bounded staging batch를 사용하고 기존 ADR-066 무결성 검증을 완료한 뒤에만 발행한다. Spool은 Core restricted artifact lifecycle과 deletion generation을 따른다. V1은 전체 resource 재조회만 허용한다. Page/chunk 및 resumable delivery는 별도 V2 계약이다. 오류 code, retry와 Session 상태는 `TRADING_VERSIONING.md` §14를 따른다.

---

## ADR-068 — Rejected Import quality summary semantics

**상태**: 확정. ADR-063/065의 public rejection과 완료된 quality assessment를 구분한다.

`TradingQualityReport`는 Compute가 정규화·복원 결과에서 계산한 완료된 assessment다. Core는
검증·저장·공개만 하며 계산하거나 합성하지 않는다. `ACCEPTED`는 검증된 Compute `COMPLETED`
payload의 non-null report와 `createdLedgerRevisionId`가 필수이고, 공개 report는 발행된
LedgerRevision의 report와 같다. report가 없으면 publication하지 않는다.

`REJECTED`는 safe structured `failure`가 필수이며 `qualitySummary` 필드도 required nullable이다.
조기 source rejection은 완전한 report 없이 끝날 수 있으므로 이때 값은 `null`이다. `null`은
미계산·미완료를 뜻하며 실제 row count, capability 또는 reconciliation count 0과 다르다. Core는
빈 map/list/0으로 report를 합성하지 않는다. `QualityStatus.REJECTED`는 향후 완전한 rejection
assessment에 대비해 유지하지만 V1 placeholder report 생성 근거가 아니다. `REJECTED`는
LedgerRevision을 만들거나 Book `latestRevisionId`를 변경하지 않는다.

Compute `FAILED`는 safe structured failure만으로 유효하며 terminal success payload나 quality
report를 요구하지 않는다. Core는 source rejection code에 한해 `REJECTED`를 선택하고 integrity,
delivery 및 운영 실패는 `PROCESSING_FAILED`로 처리한다. 후자 역시 failure가 필수이며 Revision과
latest pointer를 변경하지 않는다. 행·필드 단위 rejection 진단은 향후 별도 versioned
`RejectionDiagnostics` 계약으로 확장한다.

이 명확화는 성공 payload schema, inputSetHash, section digest, manifestHash, resultHash,
result integrity 고정 vector 및 hash specification version을 변경하지 않는다. 기존
LedgerRevision과 결과 hash는 그대로이며 재처리가 필요하지 않다.

---

## ADR-069 — Trading Analytics Job Protocol and Result Integrity V1

**상태**: 확정. ADR-060의 세 Metric 계산 의미, ADR-062의 immutable 재처리와 ADR-063의 Core→Compute 위임을 유지하며 Analytics runtime의 별도 wire 계약을 고정한다.

Core는 immutable `AnalyticsLedgerInputV1`과 기존 공개 `ReconciliationManifestPayload` 두 artifact를 전달한다. `TRADING_ANALYTICS_INPUT_HASH_V1`은 artifact content identity, LedgerRevision ID/content hash, manifest hash, exact AnalysisConfig hash, Analytics VersionSet와 capability만 포함한다. Core `analysisLogicalKey` 및 job/Run/attempt/deletion runtime identity, locator와 expiry, 전달 policy는 semantic hash와 분리한다. 정확한 projection과 vector는 [`TRADING_ANALYTICS_INPUT_IDENTITY.md`](trading-review/compute-protocol/TRADING_ANALYTICS_INPUT_IDENTITY.md)에 둔다.

Compute의 durable job은 initial attempt, 갱신 가능한 grant revision, 명시적 retry budget/lease를 보유한다. queued grant replacement는 locator/expiry만 바꾸고, retry는 새 attempt token을 요구한다. 현재 Run·attempt·deletion generation을 통과하지 않은 terminal 결과는 발행하지 않는다. `PERSISTED` ACK는 Core의 원자적 AnalysisResult commit 뒤에만, `DISCARDED_STALE`은 저장하지 않은 completed payload에만 보낸다. 상태·재시작·실패 taxonomy는 [`TRADING_ANALYTICS_JOB_PROTOCOL.md`](trading-review/compute-protocol/TRADING_ANALYTICS_JOB_PROTOCOL.md)가 정본이다.

결과는 Engine 세 Metric을 손실 없이 표현하는 definition별 typed value, relation, observation, Evidence membership와 Metric별 population을 사용한다. root count는 section 구조적 count만 뜻한다. V1 Finding rule은 `TRADING_FINDING_RULES_DISABLED_V1`이며 `findings=[]`를 강제하되 Metric finding eligibility는 계산한다. Metric hash, 여섯 section digest, evidence hash 및 result digest manifest의 정확한 projection과 vector는 [`TRADING_ANALYTICS_RESULT_INTEGRITY.md`](trading-review/compute-protocol/TRADING_ANALYTICS_RESULT_INTEGRITY.md)에 둔다. Core와 Compute는 고정 vector를 각자 독립 검증한다.

V1 transport는 한 개의 bounded UTF-8 entity resource, Analytics vendor media type, identity encoding, exact byte size/SHA-256를 사용한다. limit 초과 시 잘라서 성공시키지 않는다. 24시간 이내 보존과 ACK 후 정리, Core streaming 수신은 [`TRADING_ANALYTICS_RESULT_DELIVERY.md`](trading-review/compute-protocol/TRADING_ANALYTICS_RESULT_DELIVERY.md)가 정본이다. Normalization V1 schema/hash/vector는 변경하지 않는다.

---

## ADR-070 — Normalization Analytics input supplement V2

**상태**: 확정. ADR-066의 V1 결과와 ADR-069의 Analytics 입력 계약을 유지한다.

새 단일 terminal 결과는 `TRADING_NORMALIZATION_RESULT_V2` / `TRADING_NORMALIZATION_RESULT_HASH_V2`를 사용하고 필수 `analyticsInputSupplement` singleton section을 추가한다. 이 section은 공개 ReviewUnit마다 직접 `evidenceRecordIds`와 `stableEpisodeTimeAvailable`, Allocation마다 `evidenceRecordIds`, `allocatedFee`, `allocatedReportedPnl`을 전달한다. `ReconciliationManifestPayload`와 공개 ReviewUnit/Allocation 형태, manifest V1 hash 및 `AnalyticsLedgerInputV1` 형태는 그대로 둔다. 새 section은 독립 section hash와 V2 전체 result hash로 보호하며 Core는 검증한 값을 새 LedgerRevision에 불변 저장한다. 정확한 투영과 참조 규칙 및 fixed vector는 [`TRADING_NORMALIZATION_RESULT_INTEGRITY.md`](trading-review/compute-protocol/TRADING_NORMALIZATION_RESULT_INTEGRITY.md)를 따른다.

**선택 이유**: Compute의 복원 결과에는 이 값들이 있지만 V1 공개 ReviewUnit에는 직접 근거 ID가 없고 Core의 현재 발행 경로는 이를 저장하지 않는다. Core가 canonical record를 조합해 episode/Allocation 근거를 추정하거나 누락 금액을 0으로 채우면 원래 계산 입력을 복원할 수 없다. 공개 ReviewUnit을 확장하면 중첩 `REVIEW_UNITS` section과 `ReconciliationManifestPayload`의 hash가 모두 변경되고 Analytics가 받는 manifest artifact의 root schema 및 hash 검증도 새 버전을 요구한다. 별도 section은 기존 manifest의 hash projection을 그대로 유지하면서 새 값만 V2 전체 digest에 묶는다. 두 방식 모두 terminal result hash와 새 Revision이 필요하지만 이 방식은 manifest 및 Analytics V1 adapter를 보존한다.

V1 producer/reader와 V2 producer/reader는 registry의 exact 지원 선언으로 공존한다. V1 Revision/result/hash/vector는 재해석·수정하지 않는다. 보충값이 없는 Revision의 Analytics 접수는 `ANALYTICS_INPUT_UNAVAILABLE`로 실패하며, 명시적 호환 재처리가 새 V2 Revision을 완성한 경우에만 분석한다. V1 신규 생산 종료는 별도 registry retirement/migration 결정으로 진행하며 기존 조회는 보존한다. Core·Compute·Integration 후속 구현과 검증 전에는 V2 동작을 배포 완료로 간주하지 않는다.

**2026-10-26 결과 버전 pin 명확화**: Core는 Normalization Run admission에서 `resultSchemaVersion`/`resultHashSpecificationVersion`의 정확한 V1/V1 또는 V2/V2 쌍을 선택해 불변 pin으로 저장하고 Compute create에 필수로 보낸다. Compute는 같은 쌍을 Job 생성 시 보존하고 accepted 및 모든 status에 반환한다. create 재전송, worker 재시작, attempt 재시도, grant 갱신은 pin을 변경하지 않는다. 생성 fingerprint와 Core logical normalization key에는 두 값을 포함하지만 ADR-065의 `inputIdentity`/`inputSetHash`에는 넣지 않는다. 같은 입력·VersionSet·Book이라도 결과 쌍이 다르면 별도 LedgerRevision을 발행할 수 있다. Core는 terminal descriptor/payload의 쌍을 Run pin 및 Job pin과 각각 대조한 뒤에만 발행한다. 누락된 새 create 필드를 배포 기본값으로 보충하지 않는다. 과거 저장된 V1 Run/Job은 기존 V1 결과 provenance로 V1/V1을 명시적으로 backfill하여 재개·조회하며 기존 Revision/hash는 수정하지 않는다. 정확한 오류·전환 순서는 [`TRADING_VERSIONING.md`](trading-review/TRADING_VERSIONING.md)와 Compute OpenAPI를 따른다. V1 신규 생산 종료는 별도 결정이다.

---

## ADR-071 — Analytics Attempt Deadline and Process Isolation (DRAFT)

**상태**: 검토 초안. 미승인·미구현이며 기존 ADR-069·API·실행 정책을 변경하지 않는다.
상세 제안과 미확정 항목은 [Analytics 실행 정책 초안](trading-review/compute-protocol/drafts/TRADING_ANALYTICS_EXECUTION_POLICY_DRAFT.md)에 둔다.

**배경**: 현재 Compute Analytics는 부모 프로세스에서 계산하면서 heartbeat를 갱신한다.
lease는 worker 복구를 위한 소유권 기한이므로 계산의 hard deadline이 아니다. Socket timeout과
입출력 bytes 상한도 전체 시간·RSS·부분 IPC 수신의 한도를 보장하지 않는다.

**제안**: 부모만 DB 상태를 변경하는 자식 프로세스 격리, 첫 claim에서 고정하고 같은 attempt의
reclaim에도 유지하는 deadline, 제한된 결과 수신과 별도 publication 예산을 검토한다. Timeout과
확인된 child 자원 한도 초과는 각각 `ANALYTICS_EXECUTION_TIMEOUT`과
`ANALYTICS_RESOURCE_LIMIT_EXCEEDED`, retryable=false를 제안한다. 이 이름들은 아직 enum이 아니다.
취소·lease/token/generation의 기존 CAS와 Core 삭제·completed-only publication은 유지한다.

**승인 조건**: deadline 범위·실패 taxonomy·Core 공개 mapping·runtime policy pin의 리뷰와,
대표 입력의 시간·메모리·종료·DB·disk·동시성 수치 검증을 요구한다. 수치는 Backtest에서 복사하지
않는다. 승인 뒤 별도 계약 PR과 AR-09 준비·AR-10 연결/실 DB·Core E2E·배포 gate를 통과하기
전에는 production 설정이나 실행 경로를 활성화하지 않는다.

**호환성**: Metric 정의·기존 identity/hash projection·완료 결과·벡터는 이 문서에서 바꾸지 않는다.
새 artifact의 implementationDigest를 과거 값으로 위장하지 않는다. 같은 전체 pin에서의 성공
결과 보존과, 새 VersionSet을 포함하는 hash의 배포 간 변경을 구분한다.

이번 문서 변경의 Determinism 영향 없음. Point-in-Time 영향 없음.


---

## ADR-072 — Trading Review Go service separation

**상태**: 채택(2026-11-06). 구현·데이터 인계·배포 완료를 뜻하지 않는다.

**배경**: 기존 Core의 Trading Review 구현을 독립 Go API/Worker로 분리한다.
업무 소유권과 외부 진입점이 동일 서비스에 있어야 한다는 이전 전제를 변경한다.

**결정**:
1. Go는 TradingRecord·Analysis와 교차 삭제/재처리 Workflow를 소유한다. 계산은 Python Compute에 위임한다.
2. 기존 PostgreSQL을 재사용한다. Trading Review 테이블·Artifact·key/grant·dispatch·outbox만 Go로
   인계한다. Member/Strategy/Backtest와 Compute 소유 데이터는 이전하지 않는다.
3. 초기 Web→Core→Go, 향후 Web→Gateway→Go. Core/Gateway→Go는 HTTP/JSON이다.
   Core는 브라우저 인증·CSRF·중계를 맡고 Go가 Trading Review 권한·정합성을 최종 판단한다.
4. 서비스 인증과 짧은 수명의 서명된 사용자 위임을 구분한다. raw 사용자 헤더를 신뢰하지 않는다.
5. durable 접수 이후 Worker 수명은 HTTP 연결과 독립적이다. 멱등 재전송·명시 취소·추적 전파를 적용한다.
6. 두 Go 업무 모듈은 동일 실제 DB Tx로 원자성을 보장한다. WithinTx와 Tx 전파 방식은 미확정이다.
7. Core 중단을 전제로 이관하며 기존 Core Trading Review와 Go의 동시 쓰기 운영은 요구하지 않는다.
   초기 Core 경유를 활성화할 때 기존 Trading Review 업무/Worker를 비활성화한다.

**대체 범위**: ADR-063 등의 Trading Review 업무/저장 소유자가 Core이고 기존 Core 배포 단위에서
실행된다는 전제, Compute 호출자가 Core뿐이라는 전제만 이 결정으로 대체한다.
이전 ADR은 결정 이력으로 보존한다. ADR-012의 단일 PostgreSQL 원칙과 Trading Review 제품 불변식,
계산·version/hash·상태·ACK 계약은 유지한다. ADR-071은 여전히 미승인 초안이다.

**영향과 대안**: gRPC는 신규 proto/toolchain 병행 비용과 현재 비동기 HTTP 계약을 고려해 채택하지 않는다.
서비스 분리는 DB 물리 분리나 기존 테이블 삭제·초기화를 의미하지 않는다. 장기 실행을 동기 RPC로 바꾸지 않는다.
Go 내부 패키지/Tx 방식은 Go 저장소가 결정하되 공유 원자성 등 서비스 보장을 약화시키지 않는다.

**정본과 후속 gate**: [서비스 경계](trading-review/TRADING_REVIEW_SERVICE_BOUNDARY.md)의 소유권·계약 우선순위·
이관 gate를 따른다. Core→Go OpenAPI/위임 wire, migration baseline, 기존 checkpoint 인계,
snapshot 전파와 실제 integration 검증 완료 후에만 신규 경로를 배포 완료로 기록한다.

Determinism 영향 없음. Point-in-Time 영향 없음. API·fixture·계산 의미의 변경은 별도 결정이다.

---

## ADR-073 — Compound Reprocessing Result Lifetime and ACK Window (DRAFT)

**상태**: 검토 초안. 미채택·미구현. ADR-063/069/072와 OpenAPI·기존 wire/retention은 변경하지 않는다.

**문제**: 비공개 R2/A2의 원자 공개를 기다리는 동안 Compute terminal/ACK receipt TTL이 끝날 수 있다.
staging 수신 완료를 PERSISTED로 해석할 수 없으며 ACK 실패가 공개 결과 재발행을 유발해서도 안 된다.

**추천 초안**: 기존 보존·ACK wire를 유지하는 제한된 발행 판단 창(A)을 먼저 검토한다.
최종 공개 이후 ACK delivery 실패는 업무 결과와 분리해 처리한다. 비공개 custody receipt protocol(B)은
장기 복구 요구가 입증될 경우 별도 version/lifecycle 변경으로 검토한다.

**상세/채택 조건**: [결과 수명·ACK 초안](trading-review/reprocessing/drafts/TRADING_REPROCESSING_RESULT_LIFECYCLE_DRAFT.md)의
대안·실패/취소·crash·보관·검증 gate를 따른다. 수치·오류·상태·child binding은 아직 확정하지 않았다.
ADR-071의 hard deadline을 승인하거나 신규 production 동작을 활성화하지 않는다.

Determinism 영향 없음. Point-in-Time 영향 없음. 초안 채택 전 기존 정본을 계속 적용한다.

---

## ADR-074 — Trading Review Owner Query Authentication and Metadata Contract (DRAFT)

**상태**: 원 검토 초안. **2026-11-23 ADR-086이 두 GET의 보안·authority 계약을 좁게 채택/대체했다.**
아래 후보를 전체 채택하거나 구현·운영 완료한 것은 아니다. ADR-083 Book metadata Get/List 정책은 별도 유지한다.

원 초안은 서비스 인증·사용자 위임·현재 Member 상태·소유권·archive·오류/timeout/trace를 함께 제안했다.
현재 채택 범위는 [ADR-086 정본](trading-review/access/TRADING_REVIEW_OWNER_QUERY_AUTH_POLICY.md), Book archive metadata는
[ADR-083](trading-review/account-book/TRADING_REVIEW_BOOK_METADATA_POLICY.md)을 따른다. 두 정책의 재승인을 요구하지 않는다.

[원 조회 후보](trading-review/access/drafts/TRADING_REVIEW_OWNER_QUERY_CONTRACT_DRAFT.md), [authority 후보](trading-review/access/drafts/TRADING_REVIEW_MEMBER_AUTHORITY_DRAFT.md),
[키 운영 후보](trading-review/access/drafts/TRADING_REVIEW_DELEGATION_KEY_OPERATIONS_DRAFT.md)와 두 내부 YAML은 source/상세 설계 자료다.
JWT 최대 TTL60초·leeway5초는 ADR-086에서 확정했지만 요청 timeout 수치·실제 TLS/key 운영/철회·Core issuer와
권위 DB·Go production 검증·HTTP/consumer·DB history/인계 수용은 남아 있다. 문서/CI로 route를 활성화하지 않는다.
ADR-071/073·ADR-075 이후 다른 후보는 이 결정으로 채택하지 않는다.

## ADR-075 — Trading Review Account/Book Contract Candidate (DRAFT)

**상태**: 검토 초안·미채택·runtime 미구현. ADR-072와 현재 public/Compute OpenAPI·ADR-074의
두 GET/Member authority 초안은 그대로 유지한다. 내부 모듈 호출을 RPC로 전환하지 않는다.

**문제**: Account/Book 8개 public 업무의 Go 연결과 삭제 202 뒤 기존 status 조회에 대해 schema,
read/create/delete 권한, 멱등 namespace·replay, archive/nullable/error 의미를 검토 가능한 계약으로 묶어야 한다.

**추천 후보**: [9개 operation OpenAPI draft](../openapi/drafts/trading-review-account-book.yaml)와
[P01~P04 정책 리뷰](trading-review/account-book/drafts/TRADING_REVIEW_ACCOUNT_BOOK_API_DESIGN_DRAFT.md)를 함께 검토한다.
서비스 credential AND 사용자 위임·별도 account-book audience·operation scope/registry·현재 authority/owner/Guard를
요구하는 방향이다. 기존 read-only audience를 write에 허용하지 않는다. 삭제 status는 Root ACTIVE가 아닌
검증된 request owner control 조회이며 DELETE replay도 delete 권한을 요구한다.
Book metadata GetBook/ListBooks는 후속 [ADR-083](trading-review/account-book/TRADING_REVIEW_BOOK_METADATA_POLICY.md)으로 좁게 채택했다. 생성 replay·삭제·P02~04와 ADR-075 전체는 여전히 후보이며,
Book displayName optional additive, known-none pointer null/미조회 생략, archive metadata/정당한 삭제 허용·
신규 Book 생성 차단은 초안에서만 표현한다. 정본 schema/handler를 바꾸거나 새 Archive API를 도입하지 않는다.

**검증 범위**: 정적 checker는 로컬 refs/operation·credential AND·scope/namespace·no-store/control gate와
request/response example·schema 거부·위험한 계약 변이를 검사한다. vendor extension은 verifier 구현이 아니다.
IANA membership·int64 upper bound·JWT/authority·현재 소유권/삭제·멱등/UNKNOWN·SQL 경합은 실행하지 않는다.

**채택 전**: 제품 정책/오류 중계·scope/status query, 실제 issuer/철회/키 운영, 기존 DTO/legacy/consumer,
DB baseline/Guard·삭제 control/ID 인계와 HTTP/SQL·상태 전이 증거를 확인한다. 두 GET profile의 통합/교체
순서·snapshot 전파를 확정한 뒤 별도 채택한다. 이번 draft나 CI 성공만으로 G05/G06·구현 전환을 승인하지 않는다.

Determinism 영향 없음. Point-in-Time 영향 없음. 계산·version/hash·ACK 계약과 실제 DB는 변경하지 않는다.


---

## ADR-076 — Trading Review Import Contract Consistency Candidate (DRAFT)

후속 [ADR-084](trading-review/import/TRADING_REVIEW_IMPORT_CREATE_POLICY.md)은 Create pin·A fingerprint/replay·scalar 길이·ACTIVE parent·Tx 보장만 좁게 채택했다. [ADR-091](trading-review/import/TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md)이 생성 POST의 전용 위임·Member 검증·HTTP 응답을 추가 채택했다. 단건 조회는 [ADR-092](trading-review/import/TRADING_REVIEW_IMPORT_SESSION_READ_POLICY.md), 목록 조회는 [ADR-093](trading-review/import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)의 채택 범위를 따른다. 검증 접수는 [ADR-099](trading-review/import/TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md), 재시도 접수는 [ADR-110](trading-review/import/TRADING_REVIEW_IMPORT_RETRY_POLICY.md), ImportSession 삭제는 [ADR-100](trading-review/deletion/TRADING_REVIEW_DELETE_IMPORT_SESSION_POLICY.md)을 따른다. 나머지 IC 후보는 DRAFT다.


**상태**: 검토 초안·미채택·runtime 미구현. 기존 public/Compute OpenAPI·계산/상태/hash/ACK와
ADR-072는 유지한다. ADR-071/073/074/075의 별도 초안도 승인하지 않는다.

**문제**: Import 9개 Use Case를 Go로 옮기기 전에 filename 필수성, VersionSet 선택 시점,
operation별 request identity/replay와 상태별 응답·coverage/quality/오류를 정본과 consumer에 맞춰 정리해야 한다.

**우선 후보**: [계약 리뷰](trading-review/import/drafts/TRADING_REVIEW_IMPORT_CONTRACT_DRAFT.md)의 IC-P01~P06을 검토한다.
filename optional nullable, Session 생성 exact VersionSet pin과 Validate의 동일 set 확인,
기존 NUL/colon fingerprint 보존·현재 접근 아래 known replay, 보조 role/canValidate의 additive 명시·verified coverage,
접수 commit 뒤 현재 full DTO/오류와 Retry 전용 410 shape를 권장한다. 내부 Import auth/wire는 별도 설계다.

**대조와 검증 경계**: [request/replay](trading-review/import/drafts/TRADING_REVIEW_IMPORT_REPLAY_DRAFT.md),
[response/error](trading-review/import/drafts/TRADING_REVIEW_IMPORT_RESPONSE_DRAFT.md),
[consumer/미실행 계획](trading-review/import/drafts/TRADING_REVIEW_IMPORT_CONTRACT_ACCEPTANCE_DRAFT.md)에 source 차이·대안·채택/전파를 기록한다.
현재 일부 Core 동작과 다른 후보를 포함하며 Markdown/source/기존 정적 검사 성공은 실제 HTTP/SQL·
24개 수용 계획 실행이나 정책 채택의 증거가 아니다. 새 OpenAPI·fixture·runtime은 만들지 않는다.

**채택 전**: 기존 decoder·legacy mapping/pin·consumer, 정확한 내부 operation/profile·오류 번역,
Guard/lock/UNKNOWN·read/대형 응답·단일 쓰기/DB 인계와 수용 증거를 확인한다. 이후 별도 schema PR과
snapshot 전파·구현 범위를 확정한다. Core는 중계/인증을 맡고 기존 TR writer/Worker를 중단하는 방향을 유지한다.

Determinism 영향 없음. Point-in-Time 영향 없음. 기존 OpenAPI/vector·실제 DB·운영 설정 변경 없음.


**ADR-076 HTTP 후보 보완**: [Import 내부 HTTP 초안](trading-review/import/drafts/TRADING_REVIEW_IMPORT_HTTP_DRAFT.md)과
[9개 operation OpenAPI](../openapi/drafts/trading-review-import.yaml)를 연결한다. 별도 Import audience와
read/create/upload/admit/delete·service AND 서명 위임·현재 authority/owner/Guard를 제안한다.
공통 deletion status는 ADR-075 별도 profile/control 조회를 재사용하며 token을 자동 승격하지 않는다.
Member 차단과 쓰기 commit 선형화는 미확정이다. 정적 checker의 예제/schema·위험 변이 검증과
24개 미실행 semantic 계획을 구분하며 runtime 인증/HTTP·multipart/SQL·정책 채택은 여전히 별도다.


---

## ADR-077 — Trading Review Ledger Read and Evidence Contract Candidate (DRAFT)

**후속 채택**: LedgerRevision 목록·단건 조회는 [ADR-103](trading-review/ledger/TRADING_REVIEW_LEDGER_READ_POLICY.md)이 채택했다. evidence와
나머지 후보는 DRAFT다.

**상태**: 검토 초안·미채택·runtime 미구현. ADR-072와 현재 public/Compute OpenAPI·계산/hash/ACK를 유지한다.
문서 merge·CI 성공은 정책 채택이나 Go 업무 구현 전환이 아니다. ADR-071/073~076의 별도 초안도 승인하지 않는다.

**문제**: Ledger 조회/발행의 Go 설계에서 public 필수 시각·legacy UUID/신규 Snowflake·parent lineage,
완전한 응답/정렬/한도, allocation evidence의 페이지 단위와 metric별 문맥을 현재 저장·consumer와 정합화해야 한다.

**우선 후보**: [계약 리뷰](trading-review/ledger/drafts/TRADING_REVIEW_LEDGER_CONTRACT_DRAFT.md)의 LP01~04와
[evidence 리뷰](trading-review/ledger/drafts/TRADING_REVIEW_LEDGER_EVIDENCE_DRAFT.md)의 LP05를 검토한다.
첫 성공 publication Tx에 저장된 시각을 createdAt/publishedAt으로 해석하는 후보, 기존 identity를 유지하는 mixed ID,
증거 있는 known-none parent와 immutable DAG, full DTO 유지와 명시 정렬, versioned allocation bundle·selection 문맥을 제안한다.
TEXT/dual-column은 Go 소유 물리 이관 대안이며 이 ADR이 DDL을 채택하지 않는다. evidence의 endpoint/version/hash도 미확정이다.

**채택 전**: [consumer·수용/전파](trading-review/ledger/drafts/TRADING_REVIEW_LEDGER_CONTRACT_ACCEPTANCE_DRAFT.md)의 LR-G01~08을 충족한다.
응답 이력/legacy 값·참조/체크포인트·실제 catalog, issuer/profile·현재 authority/Guard, schema/decoder·hash oracle,
동시 조회/삭제/발행·대형 응답·복구 검증과 별도 adoption/activation 범위를 기록한다. 새 계획 14개는 미실행이다.
Core 중계와 기존 TR writer/Worker 중단·같은 PostgreSQL의 TR 데이터만 인계하는 방향은 유지한다.

Determinism 영향 없음. Point-in-Time 영향 없음. 현재 OpenAPI/vector·업무 코드·DB·운영 설정 변경 없음.


---

## ADR-078 — Trading Review Analysis Admission and Read Contract Candidate (DRAFT)

**상태**: 검토 초안·미채택·runtime 미구현. ADR-072와 현재 public/Compute OpenAPI·계산/hash/vector·상태/ACK를 유지한다.
문서 merge/CI는 정책 채택·Go 업무 구현 전환이 아니다. ADR-071/073~077 및 LP 후보도 승인하지 않는다.

**문제**: Analysis AUC-01~10을 연결하기 전에 request/logical/source binding·public Review 전역 통계와 typed Metric,
selection/미분류 Unit·direct evidence·취소/ingress/오류를 현재 producer/consumer와 정합화해야 한다.

**우선 후보**: [접수·운영 AP01/05/06](trading-review/analysis/drafts/TRADING_REVIEW_ANALYSIS_CONTRACT_DRAFT.md),
[Review·typed Metric AP02/03](trading-review/analysis/drafts/TRADING_REVIEW_ANALYSIS_RESPONSE_DRAFT.md),
[selection AP04](trading-review/analysis/drafts/TRADING_REVIEW_ANALYSIS_SELECTION_DRAFT.md)를 검토한다.
원 resolved pin replay·full source/publish binding, versioned per-Metric 통계/typed wrapper·hash 분리,
classification absent·7role/명시 selection·allocation/direct page 구분을 제안한다. 기존 hash/schema를 변경하지 않는다.
현재 public 8개를 유지하는 취소 범위와 별도 ingress/권위·오류 중계를 검토하며 input 준비 예산·취소 terminal mapping은 미확정이다.

**채택 전**: [consumer·수용/전파](trading-review/analysis/drafts/TRADING_REVIEW_ANALYSIS_CONTRACT_ACCEPTANCE_DRAFT.md)의 AR-G01~08을 충족한다.
logical source 충돌/legacy receipt·실패 재접수, read version/decoder/cache·hash/근거/대형 응답,
authority/commit·scope/SQL/UNKNOWN/ACK·운영 인계와 실제 HTTP/SQL/부하 증적이 필요하다. 새 계획 16개는 미실행이다.
Core 기존 TR writer/Worker 중단·같은 PostgreSQL의 TR만 Go에 인계하는 방향은 유지한다.

Determinism 영향 없음. Point-in-Time 영향 없음. 이번 변경은 Markdown이며 active wire/계산·DB·운영 설정은 변경하지 않는다.


**후속 채택**: 접수·실행 상태·실행 목록은 [ADR-102](trading-review/analysis/TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md)가, Review·Metric·ReviewUnit 조회는
[ADR-106](trading-review/analysis/TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md)이 채택했다. ADR-106은 `/trading-review/v2` 대신 기존 공개 schema를 고친다.
evidence 조회는 [ADR-108](trading-review/analysis/TRADING_REVIEW_UNIT_EVIDENCE_POLICY.md)이 이 초안과 다른 형태로 채택했다. 나머지 후보와 read view V2는 DRAFT다.

**ADR-078 HTTP/read 후보 보완**: [계약 설명](trading-review/analysis/drafts/TRADING_REVIEW_ANALYSIS_HTTP_DRAFT.md),
[public versioned read](../openapi/drafts/trading-review-analysis-read.yaml)와
[내부 HTTP](../openapi/drafts/trading-review-analysis.yaml)를 추가했다. 기존 public 8개는 유지하고
review-only read GET 9개·내부 admit 1+read 9개·별도 Analysis audience/read-admit scope·service AND 서명 위임을 제안한다.
typed wrapper/nullable classification·7role·membership/allocation/direct page·오류 literal도 미채택이다.
정적 checker의 schema/example·변이 거부는 JWT/권위/SQL·수명/부하·업무 수용·운영 활성화를 구현하거나 검증한 것이 아니다.
신규 pair 분류 integration #59·Core snapshot #129와 후속 새 snapshot 전파는 별도 선행 gate다.

---

## ADR-079 — Trading Review Workflow Reprocessing Contract Candidate (DRAFT)

**후속 채택 범위(2026-11-15)**: ①~④ 동작 원칙은 ADR-080·[채택 정책](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_POLICY.md)이 우선한다.
아래는 그 전의 후보/검토 경과 및 아직 미확정인 상세다. ADR-079 전체·다른 DRAFT를 일괄 채택한 것은 아니다.

**상태**: 검토 초안·미채택·runtime 미구현. ADR-072와 현재 public/Compute OpenAPI·hash/vector·상태/ACK를 유지한다.
문서 merge/CI는 정책 채택·Go 업무 구현 전환이 아니다. ADR-071/073~078·삭제 control/private 수명도 승인하지 않는다.

**문제**: Go Workflow WF-G01/02의 요청 산출물·접수 실패 기록/동기 HTTP·replay와 명시 retry·
accepted Session과 분리된 child 실행 binding이 현재 제품/consumer·Compute 계약에서 충분히 정해지지 않았다.

**우선 후보**: [WP01/02 접수·산출물](trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_CONTRACT_DRAFT.md)과
[WP03/04 identity·child](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_IDENTITY_DRAFT.md)를 검토한다.
명시 outputs·full binding, 현재 동기 410/422와 durable FAILED/오류 receipt의 원자 기록,
같은 key의 원 receipt replay·새 key와 명시 실패 parent의 retry, 원 Session을 변경하지 않는 child profile을 제안한다.
ownerId/ownerScope projection·새 schema/legacy default·unsupported Compute surface는 미확정이다.
Workflow 자체 Aggregate/진행 상태/engine을 만들지 않고 Record/Analysis 소유 상태를 조율한다.

**채택 전**: [consumer·수용·전파](trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_CONTRACT_ACCEPTANCE_DRAFT.md)의 WR-G01~08을 충족한다.
14개 후보 수용 assertion은 미실행이다. stable private ID/FK·Ledger-only latest/공통 graph·결과 수명·Analytics 실제 부재·
authority·단일 writer/DB 인계와 명시 구현 범위 전환은 별도 조건이다. 현재 OpenAPI/계산/업무 코드·DB/환경 설정 변경은 없다.


**HTTP/DTO 문서 후보 보완**: [registry/중계](trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_HTTP_DRAFT.md)·
[request/response](trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_DTO_DRAFT.md)에 기존 삭제 5개 operation 재사용·재처리 4개 registry 후보,
명시 outputs/retry parent·recorded failure Run 연결·원 receipt/current trace·별도 reprocessing 위임을 구체화했다.
이는 여전히 미채택이며 새 OpenAPI YAML·fixture/schema 검사·runtime은 추가하지 않았다. exact literal/legacy/consumer·
issuer/authority 및 기존 WR gate를 검토한 뒤 다음 machine contract 단계로 옮긴다.


**OpenAPI 정적 후보 보완**: [Reprocessing public/internal 후보](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_OPENAPI_DRAFT.md)에
기존 삭제 registry를 재사용한 8개 operation·별도 위임/CSRF·필수 outputs/config/target component·명시 nullable Run·
확정 410/422 실패 receipt의 Run 참조·UNKNOWN 미노출을 표현했다. 현재 logical SHA root·namespace·Compute/vector는 유지한다.
새 YAML의 schema/예제/변이 검사는 static synthetic 자료이며 WP01~04·ADR-079/073/AP/LP 채택이나
실제 decoder/client·권위/Member 선형화·SQL/UNKNOWN·child/private/actual absence·단일 writer/운영 수용 증거가 아니다.
[Integration #61](https://github.com/refinvest-dev/integration/pull/61)의 exact mapping/gate가 선행 병합됐다.
후속 schema 소비자/legacy/receipt/profile·기존 WR gate를 리뷰하며 업무 구현 전환은 별도로 확정한다.


**Consumer/legacy 통합 리뷰 보완**: [WCR-R01~08](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_CONSUMER_REVIEW_DRAFT.md)에
선언된 재처리 API와 조사한 Core/Web/Go 소스의 구현 부재 관측, 기존 idempotency row의 한계·원 receipt/pin,
Web 오류 필드/401/abort와 child별 Target/strict extra/지원 surface 차이를 고정 source로 연결했다.
운영 데이터 부재나 legacy history를 추정하지 않으며 source pin 불명 요청을 fake Run/미기록 business422로 처리하지 않는다.
부모 full binding과 child별 projection/hash 동등성·ownerId/ownerScope·원 receipt와 불명 source profile을 다음 검토 단위로 권장한다.
이번은 Markdown/source 검토이며 schema/hash/vector·runtime·DB를 바꾸거나 WP/WR gate·정책을 채택하지 않는다.


**순차 정책 논의 ①**: [Identity/hash 논의안](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_IDENTITY_POLICY_DRAFT.md)에
검증 Member를 ownerId로 표현하고 ownerScope는 내부 개념으로 두는 우선안, 신규 profile의 ID 10진 문자열·명시 null·
일곱 업무 필드/canonical bytes·profile을 root 밖 metadata로 식별하는 안을 구체화했다.
명시 동의/byte 호환성 증거가 없는 미채택 후보이며 기존 Versioning/Persistence·key/hash/vector를 수정하지 않는다.
새 profile이 기존 성공/active·public namespace 충돌을 우회하지 못하게 하고 검증된 alias/이관 전 활성화하지 않는다.
② request/execution binding·③ 원 receipt·④ source pin 불명은 별도 순차 논의다. Run 없는 거절/새422나 첫 구현 범위도 채택하지 않는다.


**순차 논의 ① 범위 보완·② 후보**: [①](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_IDENTITY_POLICY_DRAFT.md)의 채택 권고/활성화 조건을
분리했다. Config 적용 시 resolved hash·실제 재처리 key 이력 유무와 기존 Compute/Revision hash 보존을 구분한다.
[② binding](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_BINDING_POLICY_DRAFT.md)은 same-key request 의미와 cross-key execution 수렴을 나누고,
reason/명시 retry parent는 요청/audit에 보존하되 실행 equality와 별도 권한/parent chain 검증을 제안한다.
아직 미채택이며 ADR-079·기존 정본 식/schema/hash/vector/namespace·runtime은 유지한다. ③ receipt·④ source pin·구현은 후속이다.


**순차 논의 ③ 후보**: [원 admission receipt](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_RECEIPT_POLICY_DRAFT.md)는 최초 접수 decision·현재 Run·
HTTP projection을 구분한다. 원202 뒤 실행FAILED를422로 바꾸지 않고, 기록410/422는 원 의미/Run을 유지하며 현재 Guard가 우선한다.
다른 key의 수렴은 request별 binding/reason/시각·receipt를 구분하고 동일FAILED의 검증된 원 admission 종류 계승을 제안한다.
원 Tx/commit 확인·UNKNOWN 원 fence 복구·최소24h와 logical mapping/삭제 보존 경계를 명시한다. 무기한 body/새TTL 보관은 채택하지 않는다.
①~③·ADR-079는 미채택이다. schema/hash/vector/namespace·Compute/runtime을 수정하거나 No-Run/새422·구현 전환을 승인하지 않는다.


**순차 논의 ④ 후보**: [정상 legacy source pin 부족](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_SOURCE_PIN_POLICY_DRAFT.md)을
일시 장애·저장 손상·원 receipt/commit UNKNOWN과 구분했다. 지원 source 제한과 별도 versioned No-Run 영속 거절을 우선 제안한다.
현재422의 recorded FAILED Run 참조를 생략하거나 fake pin/logical key·최신 default·불변 source rewrite·영구503으로 우회하지 않는다.
Run 없는 원 request/거절 evidence·현재 Guard·같은 key 원 decision/UNKNOWN 복구·복구 후 새 key와 receipt 수명/삭제 조건을 정리했다.
정확 variant/code/schema·consumer/retention·복구/운영 수용은 미정이다. ①~④·ADR-079는 미채택이며 YAML/hash/vector/SQL/runtime을 변경하지 않는다.
후속은 채택/보류/수정 범위의 통합 결정표와 versioned 계약/전파 계획이며 업무 구현 전환은 별도다.


**순차 정책 통합 권고**: [①~④ 결정표](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_POLICY_DECISIONS_DRAFT.md)에서 설계 채택 권고·조건부 보완·보류를 나눴다.
owner/업무 필드·비교 목적·원 admission/요청별 audit·원인 분류는 설계 채택을 권고하되 아직 실제 채택으로 기록하지 않는다.
신규 hash bytes/legacy 적용·reason 차이 수렴·동일FAILED 원 종류 계승·versioned No-Run은 각각 evidence/consumer·retention 조건이 필요하다.
request intent와 검증 facts를 나눠 No-Run에 불명 실행 pin/logical key를 요구하지 않도록 보완한다. 정확 schema/비교 규칙은 후속이다.
①~④·ADR-079는 미채택이며 canonical wire/hash/vector·SQL/runtime은 유지한다. 결정→계약/예제→consumer/legacy→snapshot/sync→명시 구현/수용의 순서를 따른다.


## ADR-080 — Trading Review Reprocessing Policy Adoption

**상태**: 설계 정책 채택(2026-11-15). 사용자의 명시적인 권고안 채택 승인에 근거한다.
정본은 [채택 정책](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_POLICY.md), 범위/시점 요약은 [결정표](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_POLICY_DECISIONS_DRAFT.md)다.

- ① ownerId Member·일곱 field·신규 문자열/null/canonical bytes를 채택하되 원 legacy key/ID/hash·중복 방지는 보존한다.
- ② same-key 원 요청/intent/facts와 cross-key execution·reason 감사/권한·명시 FAILED parent/chain/effect 검증을 구분한다.
- ③ 원 admission 종류·현재 View/trace/Guard·key별 audit를 구분하고 동일FAILED 수렴은 검증된 원 접수 종류를 계승한다.
- ④ 정상 legacy pin 부족은 versioned422·Run 없는 영속 거절로 설계한다. 현재422 Run ID 생략 fallback·fake pin·No-Run retry parent는 금지한다.

정확 variant/code·request/receipt 비교·수명/삭제/key 재사용·profile/legacy 적용은 관련 업무 구현 전 문서 설계로 확정한다.
업무 경계/Tx·잠금·오류/복구 의미를 먼저 정하고 물리 SQL/제약·Port·내부 함수/파일은 상세 설계와 구현 검증으로 구체화한다.
ADR-079 전체·child/수명/다른 DRAFT·schema/code/TTL 수치·기존 bytes rewrite·업무 구현/활성화·운영 인계를 승인하지 않는다.
현재 OpenAPI/hash 식/vector·SQL/runtime은 변경하지 않는다. 소유 계약 정합화·consumer/legacy·snapshot/sync·실제 수용은 별도다.


**ADR-080 구현 전 계약 후속(2026-11-15)**: [admission 상세안](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_ADMISSION_CONTRACT_DRAFT.md)은
원 request descriptor/검증 facts·known-key replay 우선·source 분류 순서와 admit422의 No-Run 전용 code/schema를 구체화했다.
public/internal DRAFT에 REPROCESSING_SOURCE_PIN_UNAVAILABLE/UnpinnedSourceRejectionV2Draft를 추가하며 RecordedFailure code/Run 참조는 유지한다.
이는 새 원칙 채택이 아닌 후속 wire 설계/정적 검사다. active wire·hash/vector·SQL/runtime을 변경하지 않는다.
[Receipt 수명안](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_RECEIPT_RETENTION_DRAFT.md)의 상세30일/최소 매핑 Book 수명은 선택 대기이며 답변 부재를 승인으로 취급하지 않는다.


## ADR-081 — Trading Review Reprocessing Receipt Retention

**상태**: 정책 확정(2026-11-15). 사용자의 명시 승인에 근거한다. [수명·삭제 정본](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_RECEIPT_RETENTION.md)이 우선한다.
재처리 정상 admission·기록 실패·No-Run receipt의 최소 원장은 Book 수명, 추가 진단은 최초decision+P30D, 삭제 후 최소 차단 정보는 기존 삭제 control 완료/복구+P180D로 보존한다.
관련 source/Book/Account/Member 명시 삭제가 우선한다. raw-only는 retained Ledger/Analysis/Book 원장을 일괄 무효화하지 않는다.
차단 정보는 namespace/key 재사용 방지·삭제/restore control만을 위한 최소 자료이며 원 receipt/금융 payload·진단의180일 추가 보관이 아니다.
원장 purge와 차단 사이에 예약 공백을 만들지 않는다. owner+operation namespace를 유지하며 유효한 기존 key의 다른 Book 재사용도 막는다.
현재 target 접근 거절은 기존 비노출/삭제 의미가 우선하고 허용된 target의 retired key는 기존 conflict다. 표식으로 정상 replay를 제공하지 않는다.
삭제 미완료/FAILED는 완료/복구 전 차단을 만료시키지 않는다. 정당한180일 만료 뒤는 과거 key 보장 밖이며 클라이언트는 새 요청마다 새 key를 쓴다.
단순 replay/조회/일반retry로 clock을 연장하거나 miss/expiry만으로 live/UNKNOWN을 해제하지 않는다. 기존 삭제/backup restore control을 따른다.
기간/역할/삭제/key 차단은 확정이므로 재승인하지 않는다. 최소 자료/보안 표현·physical Store/전환/CAS·실제 cleanup/부재/경합/restore·운영 활성화는 별도 검증한다.
API schema/hash/vector·SQL/TTL/cleanup·업무 서버는 이번에 변경하지 않았다. ADR-080과 타 미결 정책/업무 구현 범위는 별도다.

## ADR-082 — Reprocessing Request Validation Profile

**상태: 채택(2026-11-16), 신규 재처리 profile 전용·실제 적용 전 검증 조건 있음.** 사용자의 재검토 후 진행 승인에 따라
[요청 검증 정본](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_REQUEST_PROFILE.md)을 확정한다. 문서 merge/CI를 채택 근거로 삼은 것이 아니다.

- 새 versioned profile의 closed nested·명시 동적 map·strict/무손실/presence·자동 보정 금지를 채택한다.
- Config 입력은 UTC 대문자 T/Z, 소수초0 생략/비영6자리다. 동일 instant의 다른 문자열을 서버가 자동 동등화하지 않는다.
- 초기 상한은 body1,048,576bytes·container depth16·resource/version/digest/동적 key256UTF8 bytes·zone128bytes·terms4096개다.
  VersionIdentifier 기존200자·각 ID/hash/key 형식과 함께 교집합으로 적용하며 모든 최대값 조합을 보장하지 않는다.
- 저장 타입만을 이유로 int32 제품 상한을 추가하지 않는다. 기존 양수·JSON/hash 안전 정수 범위는 유지한다.
- Content-Encoding은 생략/identity만 허용하고 미지원 encoding415·본문 초과413·형식/필드/깊이/개수 오류400을 구분한다.
  이 거절로 새 Run/admission receipt를 만들지 않으며 기존 business410/422·RecordedFailure/No-Run 의미를 유지한다.
- ADR-080/081·shared/legacy/원 key/receipt·기존 ID/hash/vector는 유지한다. profile은 namespace 분할이나 저장/인증 profile의 대체가 아니다.

정확 wire profile/closed schema·safe code/trace/cache/오류 우선순위·caller inventory/consumer·DTO/hash 왕복·bounded ingress/HTTP 수용을 구현/활성화 전에 닫는다.
상한은 신규 계약 정책이며 성능/운영 수용 실측 결과가 아니다. 현재 OpenAPI/runtime/SQL·migration·업무 구현/운영 활성화는 바꾸지 않았다.
채택 원칙/수치의 재승인을 요구하지 않는다. 다른 ADR 후보·child/private/삭제 control·DB/운영 인계는 별도다.

### ADR-082 채택 범위 검토 후속(2026-11-16)

[hash/DTO 리뷰](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_REQUEST_PROFILE_REVIEW_DRAFT.md)는 채택 전 관측 기록이다.
원 동일 instant 자동 동등화 대신 신규 canonical 입력을 채택했다. 과거 미채택/수치 보류 표기는 현재 채택 결정을 취소하지 않는다.

### ADR-082 요청 예산 검토 후속(2026-11-16)

[조합/경계 검토](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_REQUEST_BUDGET_REVIEW_DRAFT.md)는 synthetic 구조/byte 측정이다.
기존200자·UTF8 bytes·terms/body/depth 교집합을 정책에 반영했다. caller/HTTP/메모리·semantic 수용을 실행한 증거는 아니다.

### ADR-082 후속 wire·consumer 상세 설계(2026-11-16)

[wire 상세 계약](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_WIRE_CONTRACT.md)에 endpoint 고정 `trading-reprocessing-admission-v1`·오류 registry·Core bounded 원문 중계를 확정했다.
별도 client profile selector·새 namespace/hash field는 없다. 신규 closed/byte/시각 schema는 접수 전용이며 과거 read/receipt에는 소급하지 않는다.
400/413/415는 신규 형식/자원 거절,502/504는 public relay 오류다. retryable은 동일 요청 자동 재시도 권고이며 접수/rollback·새 key 허가가 아니다.
기존 public/internal DRAFT YAML·정적 checker와 [consumer 수용 계획](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_CONSUMER_ACCEPTANCE.md)에 연결했다.
정확 request-wire 설계는 더 이상 선택 대기가 아니지만 실제 사용/legacy inventory·route/consumer·HTTP/decoder/메모리·hash/Compute/SQL·운영 수용은 남아 있다.
현재 shared/active API·업무 코드/SQL은 변경하지 않았고 ADR-079 전체·위임/Member 선형화·child/private/삭제 control 후보를 채택하지 않았다.


## ADR-083 — Trading Review Book Metadata Reads for Archived Scopes

**상태: 채택(2026-11-17), GetBook·ListBooks metadata 한정.** 사용자와 좁은 권고안을 논의한 뒤 진행 지시에 따라
[Book metadata 정본](trading-review/account-book/TRADING_REVIEW_BOOK_METADATA_POLICY.md)을 확정한다. 문서 merge/CI를 채택 근거로 삼지 않는다.

검증된 owner·유효 Account→Book 관계와 현재 삭제 Guard 아래 ACTIVE/ARCHIVED parent/Book의 metadata Get/List를 허용한다.
삭제 parent는 거절하고 삭제 Book은 단건 차단·목록/total 제외다. parent 오류와 정상 빈 page를 구분하며 가시성/count의 snapshot 일관성을 검증한다.
ARCHIVED metadata 허용을 grant·결과/Artifact 접근·Import/Compute/재처리 권한으로 재사용하지 않는다.

신규 CreateBook·생성 replay는 현재 ACTIVE 요구를 유지한다. metadata 조회는 가능해도 같은 Book의 과거 생성 replay는 거절될 수 있으며 후속 consumer 검토에 명시한다.
삭제/control/status·Archive API·P02~04·ADR-074/075 전체는 채택하지 않는다. 기존 key/ID/hash/vector·공개 필드/nullable·서비스 경계를 유지한다.

Core GetBook/ListBooks·Go archive 보류의 기존 차이를 정본에 기록했다. 후속 metadata Guard/목록 구현·생성 회귀·실제 authority/HTTP/consumer·DB/운영 수용은 별도다.
이번에는 runtime·OpenAPI/schema·SQL/migration·운영 경로를 변경하지 않았다. 결정한 metadata 범위를 과거 DRAFT 문구 때문에 다시 승인받지 않는다.


## ADR-084 — Trading Review ImportSession Creation and Replay

**상태: 채택(2026-11-17), CreateImportSession 한정.** 사용자와 권고안을 논의하고 재검토 후 반영 요청에 따라
[Create 정책 정본](trading-review/import/TRADING_REVIEW_IMPORT_CREATE_POLICY.md)을 확정했다. PR merge·CI가 채택 근거는 아니다.

신규는 승인된 immutable policy/exact VersionSet을 일관된 snapshot에서 선택해 Session에 고정한다.
같은 key replay는 현재 권위/owner/parent·삭제 Guard와 원 policy/mapping으로 비교하며 새 current·신규 실행 지원 때문에 재접수하지 않는다.
기존 owner+operation+key namespace와 A fingerprint·null/empty reference 동등성·원 bytes를 유지한다.
reference는 유효한 Unicode scalar 최대 100개이며 잘못된 UTF-8/단독 surrogate를 대체해 수용하지 않는다.
기존 UTF-16 길이와의 허용 범위 차이·실제 decoder/중계/consumer 수용을 명시했다.

신규·replay 모두 ACTIVE Account/Book 요구를 유지한다. terminal/진행 상태의 원 Session replay와 raw-only를 신규 실행/전체 삭제로 해석하지 않는다.
Archive 거절은 기존 Create 오류 호환을 유지하고 실제 삭제 상태/부작용을 만들지 않는다. ADR-083 metadata 허용을 확장하지 않는다.
pin provider는 작게 시작하되 외부 I/O는 Tx 밖, Insert+Complete는 같은 실제 Tx, namespace fence/현재 Guard/UNKNOWN 복구를 보장한다.
구체 carrier/Store/SQL·전체 writer·legacy/운영 증적은 Go 상세 구현/검증 대상이다.

2026-11-19 후속 보완은 승인 근거의 구조/identity/지원 조합을 구분하고, 신규 선택 snapshot·실행 시 지원 확인·운영 차단을 분리했다.
현재 decoder 미지원과 실제 legacy 손상을 구분하며 명시 decoder/원 identity 보존·근거 없는 자동 보정 금지를 확정했다.
manifest 공급/조립의 물리 방법은 Go 기술 결정이며 파일 형식·실제 registry/DB/consumer 수용 완료를 뜻하지 않는다.

**대체 범위:** ADR-076 IC-P02의 Create pin·IC-P03의 Create A/replay 부분과 source의 UTF-16 길이 검사에 대한 좁은 정책이다.
Validate/Retry/Upload·내부 인증/HTTP·응답 후보·ADR-076 전체는 채택하지 않는다. 공개 필드/namespace/hash 입력을 추가하지 않는다.
현재 schema에는 정책/reference의 설명만 보완하며 runtime·DDL·consumer/운영 인계·업무 수용은 별도다.

## ADR-085 — Import Pin Hash, Terms Snapshot and Approval Provenance

**상태: 채택(2026-11-20), 신규 Import 승인 profile 한정.** 사용자와 다섯 항목을 논의하고 규칙을 확정해 달라는 명시 요청에 따라
[Versioning §2.2](trading-review/TRADING_VERSIONING.md#22-신규-import-normalization-pin-hash-규칙)와 [Create 적용 범위](trading-review/import/TRADING_REVIEW_IMPORT_CREATE_POLICY.md#신규-승인-profile의-확정-범위)를 확정했다.

TRADING_IMPORT_NORMALIZATION_PIN_HASH_V1은 component의 자기 hash 하나만 제외하고, composite는 child hash를 포함한 nested Normalizer/Reconstruction 전체를 JCS/SHA-256으로 계산한다.
초기 신규 profile은 Analytics를 생략하며 지원 catalog와 실제 terms snapshot을 Create 이전에 고정한다. 실제 실행은 원 snapshot과 exact 지원을 확인한다.
원 Session·mapping과 같은 Tx에 hash 규칙·manifest/profile·승인 evidence·terms snapshot 출처를 식별 가능하게 확정한다.
원 receipt 복구와 실행 가능성을 구분하며 입증된 legacy 읽기를 유지한다. 추측 규칙 선택·current 보정·자동 backfill·원 hash/JSON/ID 재작성은 금지한다.

신뢰된 승인 근거의 구조/identity/지원 검증·조립 실패와 기존 operation별 오류 경계를 확정했다.
이 결정은 ADR-084의 새 승인 profile을 구체화하며 기존 wire/input/result/flat hash·정상 legacy/기존 vector·Normalization V2/Analysis 계약을 바꾸지 않는다.
Analytics bundle·업로드 후 terms subset·Validate/Retry의 나머지 후보·ADR-076 전체를 채택하지 않는다.
고정 vector·실제 배포/Compute·legacy DB·출처 carrier/SQL·HTTP/운영 수용은 미실행/미구현이며 문서 채택/CI로 완료 처리하지 않는다.


## ADR-086 — Trading Review Owner Query Service Authentication and Member Authority

**상태: 채택(2026-11-23), Account·Book metadata 단건 GET 두 개 한정.** 사용자와 권고안을 재검토하고
정책 확정 요청에 따라 [보안 정본](trading-review/access/TRADING_REVIEW_OWNER_QUERY_AUTH_POLICY.md)을 채택했다.
ADR-074의 서비스 인증/위임 profile·authority·오류 중계·키 운영 원칙을 좁게 대체하며 전체 초안을 채택하지 않는다.

TLS + caller별 opaque service Bearer credential과 별도 RS256 위임 JWT를 모두 요구한다. 두 방향 credential과
브라우저/Compute/signing key를 분리하고 인증된 Member·caller로만 위임한다. issuer/audience/type/actor/read scope,
JWT 최대 TTL60초·leeway5초·4096bytes를 고정한다. jti는 일회용 admission/업무 멱등성 key가 아니다.

Go는 매 요청 Core authority의 현재 Member/caller/kid/jti 상태를 확인하고 allow를 캐시하지 않는다.
primary의 일관된 권위 snapshot을 철회 기준으로 삼고 Go owner/parent/삭제 Guard를 별도 검사한다.
Core 소유 POST의 request/response binding·상한·오류 registry를 고정하고 내부 인증 거절은 public502로 변환한다.
사용자 거절403과 authority 장애503을 구분하며 기존 logout의 refresh-family 의미/브라우저 CSRF를 유지한다.

목록/쓰기·Import·삭제·재처리·Worker 권한은 별도이며 read proof를 재사용하지 않는다. ADR-083·기존 공개 schema,
legacy key/hash/ID와 재처리 원문 중계는 유지한다. 두 내부 YAML의 draft/runtime false는 활성화 미완료를 나타낸다.
timeout 수치·library/물리 state/운영 도구는 후속 설계/측정으로 정하고 실제 issuer/authority/키 교체·부하/HTTP/DB
검증과 기존 인계 gate를 통과하기 전 활성화하지 않는다. 문서 merge/CI는 보안 운영 수용 증거가 아니다.


## ADR-087 — Account List HTTP and Delegation Contract

**상태: 채택(2026-11-28), Account 목록 GET 하나 한정.** 사용자가 권고안을 논의한 뒤 다시 검토하고 정책을 확정해 달라고 요청해
[AL-P01~04 정본](trading-review/account-book/TRADING_REVIEW_ACCOUNT_LIST_POLICY.md)을 채택했다. 문서 merge/CI는 채택 근거가 아니다.

기존 `refinvest:trading-review:owner-query:v1` audience와 key/credential 공급을 유지하고,
목록 scope `trading-review:owner:accounts:list`·별도 caller operation 허용으로 격리한다.
단건 scope/readAllowed를 상속하지 않으며 초안의 별도 account-list audience는 alias로도 허용하지 않는다.

page0~2,147,483,647·size1~100·미지정0/20과 엄격한 query 문법을 확정한다. 빈/중복/unknown·비정규 숫자는400이며
기존 framework 수용 입력을 좁힐 수 있는 명시 호환성 변경이다. 같은 owner의 ACTIVE/ARCHIVED·Account tombstone 제외를
items/total의 같은 READ COMMITTED statement snapshot에 적용한다. Raw-only/Book 삭제와 Account 삭제를 구분한다.

기존 page envelope·ID string/total int64·선택 오류 mapping/no-store/trace와 단건16 KiB·목록2 MiB 상한을 확정한다.
선택된 proxy 실패는 legacy fallback하지 않는다. 새 code·Book 목록/쓰기/Import/Worker·ADR-074/075 전체는 채택하지 않는다.
public/internal OpenAPI·authority scope·consumer 계약은 정적으로 반영했다. consumer/Go/Core 구현·AL-A01~12 실제 수용/운영 인계는 후속이다.
과거 DRAFT나 runtime 미지원으로 이 좁은 정책 채택을 재승인하지 않는다.

### ADR-087 wire·consumer 상세 후속(2026-11-28)

[목록 상세](trading-review/account-book/TRADING_REVIEW_ACCOUNT_LIST_WIRE_CONTRACT.md)에 public operation 전용 query/page·오류와 internal 목록 GET, authority의 두 scope를 반영했다. 단건/공유 pagination·기존 fixture를 유지하고 정적 참조 검사를 추가했다. 정책 재채택이나 runtime/AL-A01~12 수용 완료가 아니다.

## ADR-088 — Book List HTTP and Delegation Contract

**상태: 채택(2026-11-29), Book 목록 GET 하나 한정.** 네 권고안 논의 후 사용자 진행 요청에 따라 [BL-P01~04 정본](trading-review/account-book/TRADING_REVIEW_BOOK_LIST_POLICY.md)을 확정했다. 문서 merge/CI가 채택 근거는 아니다.
기존 owner-query audience 아래 Book 목록 전용 scope·별도 caller operation, canonical parent path·strict page/size,
9필드 projection·ID string/total int64·16 KiB/2 MiB 상한과 parent404/410·오류/요청 수명을 확정한다.
ADR-083 metadata 의미를 유지하고 단건/Account 목록 scope·flag를 상속하지 않는다. 생성·결과/grant·Worker·ADR-074/075 전체는 확대 채택하지 않는다.
[wire/consumer 상세](trading-review/account-book/TRADING_REVIEW_BOOK_LIST_WIRE_CONTRACT.md)에 public/internal operation 전용 schema·authority의 세 exact scope·오류·decoder depth3/token4096을 반영했다.
기존 공유 schema/fixture·hash/key/ID·단건/Account 동작은 유지한다. 정적 검사는 issuer/authority·HTTP/Main·실제 Book BL-A/consumer·운영 활성화 완료가 아니다.
과거 DRAFT나 현재 runtime 미지원으로 이 채택 범위의 재승인을 요구하지 않는다.

## ADR-089 — CreateAccount Write Admission and Same-Key Recovery

**상태: 채택(2026-11-30), CreateAccount POST 하나 한정.** 사용자가 재논의 후 확정을 요청해
[CA-P01~04](trading-review/account-book/TRADING_REVIEW_CREATE_ACCOUNT_POLICY.md)를 채택했다.

쓰기용 account-book:v1 audience·Account 생성 전용 scope·별도 기본 거부 caller operation을 적용한다.
Core의 현재 권위 응답 뒤 같은 primary의 Go 업무 Tx에서 Auth Member 정책 행의 상태/revision을 잠금으로 검증한다.
CA-P02의 순서 보장은 생성과 재호출에 적용한다. Core의 권한 갱신과 Go의 TR 업무 쓰기 소유권을 유지한다.

동기 201·기존 key namespace/fingerprint·같은 ID의 현재 허용 metadata를 보존한다. 삭제가 확인되면 입력 불일치보다 410을 우선한다.
미확정 commit은 503 CREATE_ACCOUNT_OUTCOME_UNKNOWN으로 표현하고 같은 키 경합을 통해 복구한다.
기존 Core의 UTF-16 길이 호환, 내부 인증/중계 오류와 사용자 거절 분리를 이 route에 고정한다.

공개/내부 OpenAPI 및 Member authority 계약에 이 범위만 반영했다. ADR-074/075의 나머지 후보와 runtime/운영 인계는 별도다.
실제 같은 DB 권한·잠금, commit 장애·HTTP 검증, 기존 DB와 단일 writer 인계를 확인한 뒤 실행한다.

## ADR-090 — CreateBook Write Admission and Same-Key Recovery

**상태 채택.** [CB-P01~04](trading-review/account-book/TRADING_REVIEW_CREATE_BOOK_POLICY.md)는 CreateBook POST의 전용 위임, 동일 primary에서의 Member 차단과 commit 순서, 상위 Account Guard와 멱등 판정을 확정한다.
기존 Core의 ACTIVE 상위 Account·Book 요구와 공개 201의 9개 필드, 멱등 namespace·fingerprint를 유지한다. 상위 Account의 410을 먼저 판단하며 유효 parent에서 다른 입력의 키는 409로 반환한다.
신규 Book의 timezone은 고정 catalog로 검증한다. 기존 키·입력·상태에 일치하는 Book의 레거시 timezone은 저장 원문으로 재호출하고 실제 이관 전 재고와 호환성을 검증한다.
commit 결과를 확인할 수 없을 때는 503과 같은 키 복구를 사용한다. 공개·내부 OpenAPI와 Member authority에 반영하며 CB-A01~06 실제 검증과 운영 활성화는 후속이다.

## ADR-091 — CreateImportSession HTTP Admission and Member Authority

**상태 채택.** [CreateImportSession HTTP 정책](trading-review/import/TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md)에서 생성 POST 전용 위임·호출자 권한, 동일 primary의 Member 잠금과 revision, 현재 전체 Session의 `201` 응답, 원 키 복구를 확정한다.

ADR-084·085의 pin, fingerprint, 재호출 의미를 적용한다. ADR-076의 나머지 operation은 초안 상태를 유지한다. 양쪽 runtime 조립과 수용 검증은 후속이다.

## ADR-092 — GetTradingImportSession Delegation and Read Scope

**상태 채택.** [ImportSession 단건 조회 이관 정책](trading-review/import/TRADING_REVIEW_IMPORT_SESSION_READ_POLICY.md)은
공개 단건 GET의 전용 위임, 요청별 Member 확인, Go owner/Guard 스냅샷과 Core 원문 보존 중계를 확정한다.
내부 scope는 `trading-review:import:session:read`다. 읽기의 권위 시점은 각 요청의 확인 응답이며 조회의 Guard는
PostgreSQL 스냅샷에서 판단한다. 공개·내부 OpenAPI와 Member authority 계약에 반영했다.
운영 활성화와 legacy 데이터/DTO 수용은 각각 별도 검증한다. ADR-091은 생성 POST에, ADR-076의 나머지 후보는 각 초안에 적용한다.


## ADR-093 — ListTradingImports Delegation and Page Consistency

**상태 채택.** [ImportSession 목록 이관 정책](trading-review/import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)은 공개 Book의
ImportSession 목록 GET 하나에 적용한다. scope `trading-review:import:sessions:list`와 요청별 현재 Member 확인,
canonical 페이지 입력, 기존 Session page DTO와 정렬, 동일 PostgreSQL 스냅샷의 Guard/items/total을 확정한다.
소유한 비활성·삭제 parent의 410과 부재·타인의 404를 구분한다. 원문 중계 및 전체 페이지 응답을 적용한다.
공개·내부 OpenAPI와 Member authority에 반영했다. 목록 전용 byte/decoder/시간 예산 측정과
Go·Core 구현 및 E2E는 후속이다.

## ADR-094 — Book Deletion Admission and Same-Key Recovery

**상태 채택.** [Book 삭제 접수 정책](trading-review/deletion/TRADING_REVIEW_DELETE_BOOK_POLICY.md)은 Go 전환 시
`DELETE /trading-books/{tradingBookId}` 한 경로에 적용한다. 검증된 owner의 ACTIVE·ARCHIVED Account와 Book을 허용하고,
삭제로 차단된 대상의 새 키는 410으로 응답한다. 전용 위임 `trading-review:owner:books:delete`와 동일 primary의
Member 권위 잠금을 사용한다. 과거 Book/Account row가 없어도 확인된 같은 키의 원 요청을 현재 상태와 함께 202로 반환한다.
Book 차단·세대·tombstone·요청 시점 inventory·원 매핑과 Analysis 정리 의도를 하나의 Tx로 저장한다.
공개·내부 OpenAPI와 Member authority 계약에 정적으로 반영했다. 실제 접수·Worker·상태 GET 호환과 단일 writer 전환 검증은 후속이다.

## ADR-095 — Import Artifact Upload Authority and Same-Key Recovery

**상태 채택.** [Import Artifact 업로드 정책](trading-review/import/TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md)은 공개 multipart POST
하나에 적용한다. 전용 위임 `trading-review:import:upload`, 본문 전 현재 권위 확인, 등록 Tx의 Member·owner·Guard
재검증을 사용한다. 두 part 순서, 현재 filename 필수, 검증 원본 fingerprint, 신규 `201`과 기존 `200`을 유지한다.
커밋 미확정은 `503 UPLOAD_IMPORT_ARTIFACT_OUTCOME_UNKNOWN`과 같은 키·입력으로 복구한다.
공개·내부 OpenAPI와 Member Authority에 반영했다. 실제 스트리밍·등록 경합·소비자 수용과 운영 전환은 후속이다.

## ADR-096 — Account Deletion Admission and Book Coverage

**상태 채택.** [Account 삭제 정책](trading-review/deletion/TRADING_REVIEW_DELETE_ACCOUNT_POLICY.md)이 Go Account DELETE 접수와
하위 Book의 정리 범위를 정한다. 차단·요청 시점 count·복구 가능한 범위·원 요청 매핑을 같은 Tx에 확정하고,
기존 Book 정리는 자기 generation과 lease로 진행한다. Account는 Session 0개와 Root 제거 뒤 남은 Book 정리,
모든 live 부재 증거를 확인한 뒤 완료한다.
기존 public API와 SLA를 적용한다. Member cascade, 내부 위임·wire, 물리 carrier·SQL과 실제 수용은 후속이다.
[Account DELETE 내부 위임·wire 후보](trading-review/deletion/drafts/TRADING_REVIEW_DELETE_ACCOUNT_WIRE_DRAFT.md)는 전용 profile,
같은 Tx의 현재 Member 검증과 원 키 복구 응답을 제안한다.

## ADR-097 — Raw-only and ImportSession Deletion Cutover

**상태 채택.** [Raw-only·ImportSession 삭제 이관 정책](trading-review/deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)은 두 삭제 기능을
운영 전환 후에도 제공하고, Raw-only부터 구현·검증하도록 결정한다. 두 scope의 Go 접수·실행·상태 경로가 준비된 뒤
공유 Core 삭제 Worker를 종료하고 단일 Trading Review Writer를 Go로 전환한다.

기존 공개 `202`, 상태 GET, owner·operation·key namespace와 원 요청 ID를 유지한다.
Raw-only와 ImportSession의 새 키·동일 원 대상은 기존 요청에 연결한다. 실패 원 요청의 기록은 별도 remediation에서도
보존한다. Raw-only의 retained 결과와 ImportSession의 종속 provenance 범위는 기존 데이터 수명주기를 따른다.

운영 전환은 Core 잔여 요청의 완료·검증된 복구 배정, Writer·Worker 중단, DB·파일·lease 인계와 네 삭제 경로의 수용 증거를
요구한다. 내부 wire, 물리 스키마와 런타임 활성화는 후속 구현 및 검증 범위다.

## ADR-098 — Raw-only Deletion Delegation and Completion

**상태 채택.** [Raw-only 삭제 정책](trading-review/deletion/TRADING_REVIEW_RAW_DELETION_POLICY.md)은 Go의 원본 artifact DELETE 하나에
적용한다. 전용 Import 위임과 내부 경로, 현재 Member와 소유권 검증, 기존 ACTIVE 부모 조건, 원 키 재호출과
새 키의 원 요청 결속을 확정한다. 접수와 차단·요청 시점 범위를 한 Tx에 저장하고 결과를 확인하지 못하면
`503 DELETE_SOURCE_ARTIFACT_OUTCOME_UNKNOWN`으로 같은 키 복구를 안내한다.

실제 원본·키·사본·영향받는 Normalization 실행의 부재를 확인한 후 완료한다. 겹치는 삭제는 원 요청과 자원
identity에 결속된 증거를 확인하며 이미 공개한 Ledger·Analysis를 보존한다. 공개·내부 OpenAPI와 Member Authority에
반영했다. 물리 저장 설계·중계/Worker 구현과 실제 수용은 후속이다. 운영 전환과 ImportSession 삭제는 ADR-097을 따른다.
[Member 잠금·caller 권한 후보](trading-review/deletion/drafts/TRADING_REVIEW_RAW_DELETION_WIRE_DRAFT.md)는 Core Auth의 함수와 권한 이름을 리뷰 후보로 제안한다.

## ADR-099 — ImportSession Validation Admission

**상태 채택.** [ImportSession 검증 접수 정책](trading-review/import/TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md)은 공개 검증 접수
POST 하나에 적용한다. 전용 위임 `trading-review:import:validate`, Session에 고정한 VersionSet·terms 사용, key claim이
앞서는 replay, 접수 Tx의 Member·owner·Guard 재검증, Run·Dispatch·Session·mapping의 원자 접수와 `202` 현재 Session
응답을 정한다. Retry는 [ADR-110](trading-review/import/TRADING_REVIEW_IMPORT_RETRY_POLICY.md)이 채택했고 ADR-076의 나머지 후보는 초안으로 남는다. 공개·내부 OpenAPI와 Member Authority에 반영했으며 Normalization
Worker·발행과 실제 수용, 운영 전환은 후속이다.
[Member 잠금·caller 권한·설정 key 후보](trading-review/import/drafts/TRADING_REVIEW_IMPORT_VALIDATE_WIRE_DRAFT.md)는 Core Auth의 함수·권한 이름과 Go 설정 key 대응을 리뷰 후보로 제안한다.

[Go 업로드 저장소와 Core Normalization Worker의 Raw 저장소·키 관계](trading-review/import/drafts/TRADING_REVIEW_RAW_STORAGE_SHARING_DRAFT.md) 초안에 Go Worker 뒤 중계 활성화 결정(2026-12-18)을 기록했다. ADR 채택과 나머지 질문은 남아 있다.

## ADR-100 — ImportSession Deletion Delegation and Completion

**상태 채택.** [ImportSession 삭제 정책](trading-review/deletion/TRADING_REVIEW_DELETE_IMPORT_SESSION_POLICY.md)은 Go의 ImportSession
DELETE 하나에 적용한다. 전용 위임 `trading-review:import:session:delete`, ACTIVE 부모 조건, 모든 Session 상태의 접수,
원 키 재호출과 새 키 결속, 종속 Revision 범위와 최신 포인터 갱신, 겹치는 삭제와 여섯 항목의 완료 기준을 확정한다.
다른 Session의 Revision이 대상 기록에 의존하면 접수를 커밋하지 않고 `500 INTERNAL_ERROR`로 처리한다.
삭제 범위와 운영 전환은 데이터 수명주기와 ADR-097을 바꾸지 않는다. 공개·내부 OpenAPI와 Member Authority에 반영했다.
물리 저장 설계와 구현, 실제 수용은 후속이다.

## ADR-101 — Canonical Record Rows per Source Evidence

**상태 채택(2026-12-19).** Book에 저장하는 `TradingRecord` 행은 대표 source evidence마다 하나다. Key는
`(bookId, recordId, sourceEvidenceSnapshotId)`이고 `LedgerRevisionRecord`는 evidence ID까지 고정한다. 같은 Session 안의
중복 행을 record 하나로 합치고 근거를 모두 보존하는 `TR-ACC-IMPORT-019`는 유지한다.

**배경**: `recordId`는 거래 내용의 hash라 같은 Book의 두 Session에서 같을 수 있다. 공개 record의
`sourceEvidenceSnapshotId`는 원본 artifact ID와 행 번호에서 만들어져 Session마다 다르다. 구현은 `recordId`만
key로 쓰고 record 전체를 비교해, 거래가 겹치는 두 번째 Session을 `RESULT_ITEM_CONFLICT`로 끝냈다. 이는
`TR-ACC-IMPORT-018`과 `TR-ACC-IMPORT-020`에 어긋난다.

**대안과 선택 이유**:

- 비교에서 evidence 참조만 빼면 발행은 되지만 두 번째 Revision이 첫 Session의 evidence를 가리킨다. 저장된
  record로 `ledgerContentHash`를 다시 계산할 수 없고 Session 삭제가 서로 얽힌다.
- 행을 공유하고 evidence를 별도 relation에 두면 조회마다 record를 다시 조립해야 하고 삭제가 공유 행을 다뤄야 한다.
- `recordId`에 artifact를 넣으면 내용 identity의 의미, 파생 ID, 고정 vector와 `normalizerVersion`이 바뀐다.
- evidence별 행은 겹친 거래만큼 저장량이 늘지만 공개·내부 wire, hash 규격과 Compute를 바꾸지 않는다.

**적용 규칙**: 같은 key에 다른 content가 오면 `RESULT_ITEM_CONFLICT`다. 다른 evidence의 같은 `recordId`는 충돌이
아니다. Revision의 record와 evidence를 읽거나 Session 종속 범위를 판정하고 정리할 때 `recordId`만으로 행을 찾지
않고 evidence ID를 함께 비교한다. Session 사이의 기간 병합과 중복 제거는 하지 않는다.

**이관 조건**: 기존 행은 evidence를 하나씩 가지므로 membership의 evidence ID를 그 값으로 채울 수 있다. Membership에
evidence ID를 쓰지 않는 Writer와 `recordId`만으로 join하는 Reader는 새 key와 함께 동작할 수 없다. 겹치는 Session이
발행되기 전에 migration, 모든 발행 Writer, Analytics 입력 Reader와 Session 삭제를 함께 전환한다. 물리 migration과
구현, 실제 수용은 후속이다.

ADR-063과 ADR-065의 Session 사이 record 재사용 허용을 대체한다. Determinism 영향 없음. Point-in-Time 영향 없음.

**관련**: ADR-063, ADR-065, ADR-066, `docs/trading-review/TRADING_REVIEW_PERSISTENCE.md` §2.2, `docs/trading-review/TRADING_REVIEW_ACCEPTANCE.md`.

## ADR-102 — Trading Analysis Admission and Run Status

**상태 채택(2026-12-22).** [Analysis 접수와 실행 상태 조회 정책](trading-review/analysis/TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md)은 `runTradingAnalysis`,
`pollTradingAnalysisStatus`, `listTradingAnalysisRuns` 세 operation에 적용한다. 전용 audience와 operation별 scope,
VersionSet·config의 고정과 원 키 재호출, 실패한 분석의 재실행, 최신 분석 포인터, Compute 접수 전 준비 기한과 공개 실패
코드를 정한다. 결과 조회 1차는 ADR-106이 정하며 ADR-078의 나머지 후보와 ADR-071은 DRAFT로 남는다.

**배경**: 이전 `analysisLogicalKey`에는 Revision ID가 없어 내용이 같은 다른 Revision의 Run과 합쳐질 수 있었다.
ADR-100의 Session 삭제도 종속 Run을 Revision으로 찾아야 한다. 이 key를 계산하거나 저장하는 구현은 아직 없다.

**선택**: 논리적 동일성은 owner, `ledgerRevisionId`, `analyticsVersionSetHash`, `analysisConfigHash`다. 이전 정의에 별도 source
검사를 덧붙이면 서로 다른 Revision의 유효한 요청이 충돌하므로 정의 자체를 교체했다. Compute의 semantic input hash, 결과
hash와 job 규약은 바꾸지 않는다. `ownerScope`는 Member ID의 10진 문자열이고, `analyticsVersionSetHash`는 분석 VersionSet에서
자기 `versionSetHash`만 제외한 객체의 JCS SHA-256 lowercase hex다(ADR-085 component hash와 같은 방식).
[고정 vector](../fixtures/trading-analysis-admission/README.md)를 따로 두며 ADR-069 vector의 합성 `versionSetHash`는 바꾸지 않는다.

**보충(2026-12-23)**: `analysisPeriod` 입력은 오프셋이 있는 RFC 3339를 받아 접수가 UTC canonical로 정규화하며 hash·logical key·요청 비교는
정규화한 값 기준이다. 6자리를 넘는 소수부와 start가 end보다 작지 않은 구간은 거절하고, Compute 입력 hash 규격은 바뀌지 않는다.
[규칙](trading-review/analysis/TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md#분석-기간-표기와-정규화)은 정책 문서가 정본이다.

**활성화 조건**: 결과 조회를 채택하기 전에는 접수를 사용자에게 열지 않는다는 조건은 ADR-106의 1차 범위 채택으로 좁혔고 충족했다.
ADR-106의 네 조회를 구현·수용하기 전에는 접수를 열지 않는다. ADR-107이 pair 조회와 거래 수 한도를 이 조건에 더했다.
접수·상태·목록의 구현을 먼저 시작하는 것은 막지 않는다. 분석에는 정규화 결과 V2가 필요하지만 ADR-104의 켜기 조건을 확인하기 전까지
신규 접수는 V1/V1이다. ADR-104에 따른 V2 설정 전환, 분석 Worker와 발행, 삭제 연동, 실제 경로 수용을 마치기 전에는 접수를
활성화하지 않는다. 공개·내부 OpenAPI와 Member Authority에 반영했으며 구현은 후속이다.

**보충(2026-12-24)**:

- 삭제한 Run의 `Idempotency-Key`는 삭제 control의 완료·복구 뒤 `P180D` 동안 차단한다(재처리 ADR-081과 같은 기간).
- `analysisConfig`의 property 누락·초과, JSON 타입 불일치와 `null`은 `400 REQUEST_INVALID`다. 값의 의미 오류는
  `422 INVALID_ANALYSIS_CONFIG` 그대로다.
- 삭제가 Run 행을 지운 뒤의 단건 조회는 `404`다. 행이 있고 tombstone인 동안은 `410` 그대로다.
- 기존 V1 Revision은 자동 변환하지 않고 원본을 다시 올리도록 안내한다.

Determinism 영향 없음. Point-in-Time 영향 없음.

**관련**: ADR-069, ADR-070, ADR-078, ADR-100, ADR-104, `docs/trading-review/TRADING_REVIEW_API.md` §6, `docs/trading-review/TRADING_REVIEW_PERSISTENCE.md` §5~6.

## ADR-103 — Trading LedgerRevision Reads

**상태 채택(2026-12-21).** [LedgerRevision 조회 정책](trading-review/ledger/TRADING_REVIEW_LEDGER_READ_POLICY.md)은 공개 `listLedgerRevisions`와
`getLedgerRevision` 두 operation에 적용한다. 전용 audience와 operation별 scope, 발행 때 고정한 자료만 쓰는 응답,
`createdAt`·`coverage`의 의미, 가시성과 정렬을 정한다. ADR-077의 evidence와 나머지 후보는 DRAFT로 남는다.

**배경**: 발행한 장부를 읽는 공개 조회가 Core와 Go 어디에도 없었다. 공개 `InstrumentDescriptor`가 요구하던
`baseAsset`·`quoteAsset`·`quantityUnit`·`priceUnit`은 고정 terms와 Compute 결과에 없어 응답을 만들 수 없었다.

**선택**: 네 항목을 필수에서 뺀다. symbol에서 추론하지 않고 pin hash도 확장하지 않는다. `createdAt`은 저장한 발행
시각, Revision ID는 저장한 UUID를 쓴다. `coverage`는 두 원본의 관측 시각을 덮는 half-open 구간이다.

공개·내부 OpenAPI와 Member Authority에 반영했다. Core·Go 구현과 실제 수용, 활성화는 후속이다.

Determinism 영향 없음. Point-in-Time 영향 없음. 저장 형식, hash와 Compute 계약은 바꾸지 않는다.

**관련**: ADR-062, ADR-077, ADR-092, ADR-093, ADR-101, `docs/trading-review/TRADING_REVIEW_API.md` §5.

## ADR-104 — Trading Normalization Result V2 Admission

**상태 채택(2026-12-22).** [V2 신규 접수 정책](trading-review/import/TRADING_REVIEW_NORMALIZATION_V2_ADMISSION_POLICY.md)은 신규 접수의 결과
쌍을 접수 서비스의 명시 설정(V1/V1 또는 V2/V2, 기본값 없음)으로 고르고, 접수 때 Run에 고정한 쌍을 선택 기록으로 삼는다.
켜기 조건을 확인하기 전 값은 V1/V1이다. 채택은 V2 활성화가 아니며 설정 변경·운영 수용은 후속이다.

**선택 이유와 대안**:

- 선택 정책 버전을 Run에 따로 저장하는 안은 결과 쌍과 같은 정보를 중복해 두므로 택하지 않는다.
- 보충 입력의 `allocationId` 1:1은 DB 제약 대신 발행 전 전체 검증, 검증한 행의 원자 발행, UPDATE 금지로도 충족한다.
  `reviewUnitId`는 Revision 안에서 유일한 저장 key다. DB 제약만 인정하는 안은 저장 형태 변경과 migration이 먼저 필요하다.
- V2의 ReviewUnit 상한이 V1보다 작은 상태로 켜지 않는다. Context는 수치를 정하지 않고, V1에서 처리하던 규모를 V2에서
  거절하지 않는 것을 켜기 조건으로 둔다.

ADR-099의 "초기 신규 접수 V1/V1" 적용과 Persistence의 `reviewUnitId`/`allocationId` 1:1 unique constraint 문장을
바꾼다. 결과 wire·hash·오류 code·vector와 ADR-064~067·070의 의미는 바꾸지 않는다. Determinism 영향 없음.
Point-in-Time 영향 없음.

**관련**: ADR-070, ADR-099, `docs/trading-review/TRADING_VERSIONING.md`, `docs/trading-review/TRADING_REVIEW_PERSISTENCE.md`.

## ADR-105 — Trading Analysis Preparation Contract

**상태 채택(2026-12-23).** [Analysis 준비 Worker의 제품·공개 계약 결정](trading-review/analysis/TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md)은
Go의 입력 artifact·준비 기한 설계(D8·D9)가 Context에 넘긴 여섯 질문에 답한다. 여섯 항목 모두 채택하며 C2는 사용자가 권장안 O1을 선택했다.
ADR-103은 다른 작업(LedgerRevision 조회 정책)이 점유해 건너뛴다.

**채택**:

- C1: Compute job의 `deletionGeneration`은 Session·Book generation이 아니라 Run의 실행 fence다. 접수 때 `0`, Run을 막는 삭제가 무효화하면 `1`이며
  Raw-only 삭제는 올리지 않는다. Compute는 값을 불투명하게 저장·echo할 뿐 비교하지 않으므로 Compute 변경은 없다.
- C2: Analytics에는 Run ID 기반 삭제 계약이 없었다. Compute에 정규화와 같은 형태의 `PUT /trading-review/analytics-runs/{coreAnalysisRunId}/deletion`을 추가한다(`ledgerRevisionId`·`deletionRequestId`·`deletionGeneration`, `PENDING`/`ABSENT`).
  Compute 구현·Go 호출·실제 수용은 후속이고 그 전에는 접수를 활성화하지 않는다.
- C3: 입력 파일이 Go의 한도를 넘으면 Run은 `FAILED`·`ANALYTICS_INPUT_TOO_LARGE`·`retryable=false`다. 공개 `TradingReviewFailureCode`에 한 값을 더한다.
- C4: 분석 입력 파일은 `PSEUDONYMIZED_FINANCIAL`이고 보관 상한은 Revision 수명이다. Go가 더 일찍 지울 수 있고 Raw-only 삭제는 지우지 않는다.
- C5: Revision 저장 hash·count의 불일치는 새 code 없이 `INTERNAL_ERROR`, 참조 오류는 `EVIDENCE_REFERENCE_INVALID`, 입력 파일 불일치는 `INPUT_CONTENT_*`다.
- C6: 기한 뒤의 재전송이 job 생성을 확인하면 Run은 `RUNNING`으로 진행하고 job을 취소하지 않는다.

ADR-102의 "해당 무결성 코드"를 C5의 표로 구체화하고 실패 code 목록에 하나를 더한다. 결과 wire·hash·vector, ADR-069의 job 규약, 기존 code의 의미는 바꾸지 않는다.
공개 OpenAPI와 Compute OpenAPI(설명, C2 operation)에 반영했으며 Go 구현과 활성화는 후속이다. Determinism 영향 없음. Point-in-Time 영향 없음.

**보충(2026-12-24)**: C2·C6이 남긴 [운영 처리](trading-review/analysis/TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md#사람이-확인하는-두-경우)를 정한다.

- 삭제 중 `409 DELETION_IDENTITY_CONFLICT`는 자동으로 완료 처리하지 않고 보류하며 운영 경보를 낸다. 사람이 확인한다.
- 제출 결과를 끝내 알 수 없는 Run(`CREATE_HELD`)은 사람이 확인한다. Run 삭제 operation의 `ABSENT`를 확인한 뒤에만 `FAILED`·`retryable: true`로
  바꾸며 새 공개 code를 만들지 않고 `TEMPORARY_DEPENDENCY_FAILURE`를 쓴다. 자동 전환은 job이 남아 있는데 새 Run을 허용할 수 있어 택하지 않았다.

**관련**: ADR-069, ADR-098, ADR-100, ADR-102, ADR-104, `docs/trading-review/TRADING_DATA_LIFECYCLE.md`, `docs/trading-review/compute-protocol/TRADING_RUNTIME_DELETION.md`.

## ADR-106 — Trading Analysis Result Read, First Stage

**상태 채택(2026-12-24).** [결과 조회 1차 정책](trading-review/analysis/TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md)은 `getTradingReview`,
`getBehaviorMetric`, `listReviewUnits`, `getReviewUnit`에 적용한다. operation마다 전용 위임 scope를 두고 `COMPLETED` Run의 발행된
결과만 읽는다. `getReviewUnitEvidence`는 다음 차수이며 ADR-108이 정했다. ADR-102의 접수 조건인 "결과 조회 채택"은 이 범위로 좁힌다.

**채택**:

- `/trading-review/v2`를 만들지 않고 기존 `core-api.yaml`의 공개 schema를 직접 고친다. 구현도 소비자도 없어 호환 부담이 없다.
- 검증한 원본 결과를 보존한다. 상한은 Revision 수명이고 Book·Session·Account 삭제 때 지우며 Raw-only 삭제 때는 남긴다.
- `TradingReview`의 전역 `populationCount`·`eligibleCount`·`excludedCount`·`exclusionReasonCounts`를 제거한다. Metric마다 모집단이 달라
  합치는 정의가 없다(ADR-069). 통계는 Metric별 값이 정본이다.
- `BehaviorMetric`은 `definitionId`별 typed `values`를 담는다. 단일 scalar `value`는 분모·분포·pair를 버리므로 제거한다.
- membership role은 결과의 일곱 값을 그대로 노출한다. ReviewUnit은 분석한 Revision의 값을 투영하며 새로 계산하지 않는다.
- ReviewUnit 목록은 `reviewUnitId`의 UTF-16 code unit 오름차순, ADR-093의 page 규칙이다. 시간순 정렬은 별도 결정이다.
- filter 없는 목록은 결과의 `outcomeClassifications`가 가리키는 ReviewUnit(분석 기간에 종료한 거래)이다. membership까지 합치면 기간 밖
  거래가 섞이고, Revision 전체는 분석 결과와 무관한 거래를 포함해 택하지 않았다.
- 분석 접수를 사용자에게 열기 전에 네 조회의 구현과 실제 수용을 요구한다.

결과 wire·hash·vector와 ADR-069의 job 규약, 계산 정의는 바꾸지 않는다. 공개·내부 OpenAPI와 Member Authority에 반영했으며 구현과
활성화는 후속이다. Determinism 영향 없음. Point-in-Time 영향 없음.

**관련**: ADR-060, ADR-069, ADR-078, ADR-102, ADR-105, `docs/trading-review/compute-protocol/TRADING_ANALYTICS_RESULT_INTEGRITY.md`, `docs/trading-review/TRADING_REVIEW_API.md` §6.

## ADR-107 — Trading Analysis Result Size and Exposure Pair Read

**상태 채택(2026-12-26).** [결과 크기와 pair 조회 정책](trading-review/analysis/TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md)은 분석 결과 V2, 접수의 거래 수 한도,
`listExposureChangePairs`를 정한다.

**배경**: V1 결과는 손실마다 이후의 모든 진입을, pair마다 이전 거래 ID를 전부 적어 거래 수의 제곱으로 는다. 합성 입력에서 거래
약 630~890건이면 100 MiB를 넘고, 공개 Metric 응답은 약 230건에서 중계 한도 2 MiB를 넘는다.

**채택**:

- `TRADING_ANALYTICS_RESULT_SCHEMA_V2`/`TRADING_ANALYTICS_RESULT_HASH_V2`를 쓴다. 관계 후보는 손실 종료부터 30분 안의 진입만 담고, 이전 거래 목록은
  종목·방향·통화별로 한 번만 적는다. 30분이 지난 진입은 `SELECTION_BOUNDARY` membership에 그대로 남는다. 결과와 hash에서 근거를 생략하지 않는다(ADR-060).
- V2만 지원한다. 발행된 분석 결과가 없어 V1을 함께 지원할 이유가 없다. V1 규칙과 vector는 기록으로 남긴다.
- 분석 기간에 열거나 닫은 거래가 한도를 넘으면 새 Run을 만들지 않고 `422 ANALYSIS_TRADE_COUNT_EXCEEDED`로 거절한다. 한도 값은 V2 구현 뒤 측정해
  Go 배포 설정으로 정한다.
- 공개 Metric 응답에서 `pairs`를 빼고 전용 scope를 쓰는 페이지 조회로 옮긴다. pair는 이전 거래의 ID 목록 대신 수를 보낸다.
- 접수를 열기 전에 구현·수용할 결과 조회는 ADR-106의 넷에 pair 조회를 더해 다섯이다.

Metric의 모집단·공식·값과 입력 hash V1, job 규약은 바꾸지 않는다. OpenAPI, Member Authority와 V2 vector에 반영했으며 구현과 활성화는 후속이다.
Determinism 영향 있음: 결과의 schema·hash version과 `resultHash`가 달라진다. 같은 입력과 version이면 같은 결과라는 성질은 유지한다.
Point-in-Time 영향 없음.

**관련**: ADR-060, ADR-069, ADR-093, ADR-102, ADR-106, `docs/trading-review/compute-protocol/TRADING_ANALYTICS_RESULT_INTEGRITY.md`.

## ADR-108 — Trading Review Unit Evidence Read

**상태 채택(2026-12-27).** [거래의 근거 조회 정책](trading-review/analysis/TRADING_REVIEW_UNIT_EVIDENCE_POLICY.md)은 ADR-106이 다음 차수로 미룬 `getReviewUnitEvidence`를 정한다.

**배경**: 이전 공개 schema는 할당에 속하지 않는 근거를 담을 자리가 없고, 한 거래의 여러 역할 가운데 하나만 적으며, 할당을 page 경계에서 나눈다. 공개 계약의
가린 거래·주문 번호 형식도 실제로 저장되는 값과 달랐다.

**채택**:

- 거래 하나의 근거를 Metric과 상관없이 할당 단위 page로 읽는다. Metric별 역할(`memberships`)과 할당 밖 근거(`directEvidence`)는 모든 page의 상단에 싣는다.
- 전용 위임 scope를 쓰고 판정·오류·중계 한도는 ADR-106·107의 결과 조회와 같다. 같은 경로에서 schema를 교체한다. 구현도 소비자도 없어 호환 부담이 없다.
- `items`는 `allocationId` 순서이며 체결 순서가 아니다. 같은 초의 체결 순서는 발행된 결과로 되살릴 수 없다.
- 별칭은 계약을 실제 값(`tra_…`, `ord_…`)에 맞춘다. 결과 hash와 발행된 snapshot을 바꾸지 않기 위해서다.
- 무결성 규칙 둘을 더한다. 각 membership은 그 거래의 근거 전체를 가리키고, 할당 밖 근거는 Position Summary record 하나 이하다. 어기면 발행하지 않는다.
- `scalarInputs`·`observations`·`relations`는 계속 공개하지 않고 membership 전용 목록 조회도 만들지 않는다. 분석 접수를 여는 조건에 이 조회를 더하지 않는다.

계산 정의와 결과의 wire·hash·vector는 바꾸지 않는다. OpenAPI와 Member Authority에 반영했으며 구현과 활성화는 후속이다.
Determinism 영향 없음. Point-in-Time 영향 없음.

**관련**: ADR-060, ADR-070, ADR-078, ADR-093, ADR-106, ADR-107, `docs/trading-review/TRADING_DATA_LIFECYCLE.md` §5.1.

## ADR-109 — Source Row Hash Definition

**상태 채택(2026-12-28).** 근거 행의 `sourceRowHash`를 CSV 줄의 byte로 정의한다. 정본은 `docs/trading-review/TRADING_DATA_LIFECYCLE.md` §5.2다.

**배경**: §5.2는 해석한 셀의 canonical JSON을 hash한다고 정했지만 Compute는 처음부터 줄바꿈을 포함한 CSV 줄을 hash했다. ADR-108의 근거 조회를 실제
서비스로 연결해 시험하면서 드러났다. 셀 기준 정의에는 고정 vector가 없었고 Go와 Core는 형식만 확인해 그때까지 드러나지 않았다.

**채택**:

- 계약을 실제로 저장되는 값에 맞춘다. 행이 차지하는 원본 byte를 줄바꿈까지 그대로 SHA-256한다.
- 이미 저장한 행은 고치지 않는다. 앞으로 정의를 바꾸면 `evidenceSchemaVersion`을 함께 올린다.

**이유**: 발행한 근거 행은 수정할 수 없고 결과 hash에도 들어 있다. 거래 행은 UID와 번호 원문을 남기지 않으므로 원본을 지운 뒤에는 다시 계산할 수도 없다.
셀 기준 정의의 이점은 표기만 다른 행이 같은 값을 갖는 것인데, 이 값을 그렇게 비교하는 곳이 없다.

**택하지 않은 안**: Compute를 셀 기준으로 바꾸기, 줄바꿈을 뺀 줄로 통일하기. 둘 다 저장한 행을 계약에서 벗어나게 하고 새 Compute 구현의 승인이 필요하다.
비교는 Go의 [결정 자료](https://github.com/refinvest-dev/trading-review-api/blob/2036a6e813a055505128467649946a692ae4a8cb/docs/design/analysis-worker/source-row-hash.md)에 있다.

hash 입력에 UID와 거래·주문 번호가 비밀 key 없이 들어가는 점이 §5.1의 masking에 충분한지는 여기서 정하지 않는다. OpenAPI의 형식, 결과의 wire·hash·vector와
Compute 구현은 바꾸지 않는다. integration의 `binance-usds-v1-raw-v3` fixture는 줄바꿈을 뺀 값을 쓰므로 후속으로 맞춘다.
Determinism 영향 없음. Point-in-Time 영향 없음.

**관련**: ADR-061, ADR-062, ADR-108.

## ADR-110 — Trading Review Import Session Retry Delegation and Replay

**상태 채택(2026-12-29).** [재시도 접수 정책](trading-review/import/TRADING_REVIEW_IMPORT_RETRY_POLICY.md)이 ADR-099가 남긴
`retryTradingImportSession`의 위임, 대상, 재호출과 응답을 정한다.

**배경**: Retry가 없으면 Go로 쓰기를 넘긴 뒤 `PROCESSING_FAILED` Session을 다시 실행할 수 없다. 정본과 기존 Core 동작은 진행 중에 온 새 key,
raw 만료로 이미 실패한 Session, 무결성 실패의 "새 Run"을 서로 다르게 다뤘다.

**채택**:

- 전용 scope `trading-review:import:retry`를 쓴다. Validate의 권한을 상속하지 않는다.
- 사용자는 저장된 `failure.retryable=true`인 실패만 재시도한다. 무결성 실패의 복구는 별도 운영 절차로 남기며 아직 정하지 않았다.
- 같은 key는 언제나 원 접수의 현재 Session을 반환한다. 진행 중에 온 새 key도 새 Run 없이 현재 Session을 반환한다.
- raw 만료·삭제를 `failure.retryable`보다 먼저 판단해 `410`과 재업로드 안내를 준다. 만료는 정리 작업과 무관하게 `SOURCE_ARTIFACT_EXPIRED`다.
- 새 Run은 입력·terms·결과 쌍을 이전 Run에서 유지하고, RetryPolicy와 결과 전달 정책은 접수 시점의 설정으로 고정한다.
- 조회의 `failure.retryable`은 실패 시점의 값이다. 값은 바꾸지 않고 공개 schema의 설명을 고친다.

공개·내부 OpenAPI와 Member Authority에 반영했으며 구현과 활성화는 후속이다. 입력·결과 hash와 vector는 바꾸지 않는다.
Determinism 영향 없음. Point-in-Time 영향 없음.

**관련**: ADR-064, ADR-065, ADR-076, ADR-095, ADR-099, ADR-104.
