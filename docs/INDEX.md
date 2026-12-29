# 문서 색인

`docs/`의 모든 문서를 폴더별로 나열한다. 채택된 Trading Review 정책의 범위와 확대 금지 경계는 저장소 루트의 `AGENTS.md` 색인을,
결정의 배경은 [DECISIONS.md](DECISIONS.md)를 따른다. 이 색인은 위치만 안내하며 채택·구현 상태를 정하지 않는다.

## 폴더 규칙

- `docs/` 바로 아래에는 서비스 전체에 적용되는 문서만 둔다.
- `trading-review/` 바로 아래에는 여러 기능이 함께 쓰는 정본을, 하위 폴더에는 기능별 정책과 계약을 둔다.
- `drafts/`에는 후보와 검토 기록을 둔다. 일부는 이후 정책으로 채택됐으므로 현재 규칙은 상위 폴더의 정본에서 확인한다.
- 파일 이름은 `docs/` 전체에서 중복하지 않는다. `README.md`와 `GIT_WORKFLOW.md`는 Core가 `docs/`에 소유한 이름이라 `docs/` 바로 아래에 쓰지 않는다.
- 문서를 추가·이동·삭제하면 이 색인을 함께 고친다.

## 서비스 공통

- [Architecture & Domain Decision Records](DECISIONS.md)
- [도메인 모델](DOMAIN.md)
- [시스템 아키텍처](ARCHITECTURE.md)
- [Command / Query 목록](USECASES.md)
- [도메인 용어 ↔ 코드 네이밍](GLOSSARY.md)
- [Phase별 범위](ROADMAP.md)

## 운영·측정 (`operations/`)

- [성능 측정 및 관측 원칙](operations/PERFORMANCE_OBSERVABILITY.md)
- [TTFB 사용자 측정 프로토콜](operations/TTFB_MEASUREMENT.md)

## Trading Review 공통 정본 (`trading-review/`)

- [실제 거래 행동 분석 도메인](trading-review/TRADING_REVIEW.md)
- [Trading Review Go service boundary](trading-review/TRADING_REVIEW_SERVICE_BOUNDARY.md)
- [Trading Review API Contract](trading-review/TRADING_REVIEW_API.md)
- [Trading Review Logical Persistence Contract](trading-review/TRADING_REVIEW_PERSISTENCE.md)
- [Trading Review Acceptance Contract](trading-review/TRADING_REVIEW_ACCEPTANCE.md)
- [Binance Futures Trade Reconstruction Specification](trading-review/TRADING_RECONSTRUCTION.md)
- [Trading Behavior Analytics 계산 계약](trading-review/TRADING_ANALYTICS.md)
- [Trading Review Data Lifecycle Contract](trading-review/TRADING_DATA_LIFECYCLE.md)
- [Trading Review Versioning & Reprocessing Contract](trading-review/TRADING_VERSIONING.md)

## 서비스 인증, 위임과 Member 권위 (`trading-review/access/`)

- [Trading Review Owner Query Authentication Policy](trading-review/access/TRADING_REVIEW_OWNER_QUERY_AUTH_POLICY.md) — ADR-086

후보·검토 기록:

- [위임 키 발급·교체·철회 (DRAFT)](trading-review/access/drafts/TRADING_REVIEW_DELEGATION_KEY_OPERATIONS_DRAFT.md)
- [Member Authority Protocol (DRAFT)](trading-review/access/drafts/TRADING_REVIEW_MEMBER_AUTHORITY_DRAFT.md)
- [Trading Review Owner Query Contract (DRAFT)](trading-review/access/drafts/TRADING_REVIEW_OWNER_QUERY_CONTRACT_DRAFT.md)

## 거래 계정과 Book의 조회·생성 (`trading-review/account-book/`)

- [Account 목록 HTTP·위임 정책](trading-review/account-book/TRADING_REVIEW_ACCOUNT_LIST_POLICY.md) — ADR-087
- [Account 목록 wire·consumer 계약](trading-review/account-book/TRADING_REVIEW_ACCOUNT_LIST_WIRE_CONTRACT.md) — ADR-087
- [Book 목록 HTTP·위임 정책](trading-review/account-book/TRADING_REVIEW_BOOK_LIST_POLICY.md) — ADR-088
- [Book 목록 wire·consumer 계약](trading-review/account-book/TRADING_REVIEW_BOOK_LIST_WIRE_CONTRACT.md) — ADR-088
- [Trading Review Book Metadata Read Policy](trading-review/account-book/TRADING_REVIEW_BOOK_METADATA_POLICY.md) — ADR-083
- [CreateAccount 쓰기 및 재호출 정책](trading-review/account-book/TRADING_REVIEW_CREATE_ACCOUNT_POLICY.md) — ADR-089
- [CreateBook 쓰기 및 재호출 정책](trading-review/account-book/TRADING_REVIEW_CREATE_BOOK_POLICY.md) — ADR-090

후보·검토 기록:

- [Account·Book API 필드·중계 설계 (DRAFT)](trading-review/account-book/drafts/TRADING_REVIEW_ACCOUNT_BOOK_API_DESIGN_DRAFT.md)
- [Account/Book ID·metadata·Unicode·timezone 호환성 검토 (DRAFT)](trading-review/account-book/drafts/TRADING_REVIEW_ACCOUNT_BOOK_VALUE_REVIEW_DRAFT.md)
- [Account 목록 HTTP 초안의 대체 경로](trading-review/account-book/drafts/TRADING_REVIEW_ACCOUNT_LIST_HTTP_DRAFT.md)
- [Book 목록 HTTP 초안의 대체 경로](trading-review/account-book/drafts/TRADING_REVIEW_BOOK_LIST_HTTP_DRAFT.md)

## 거래 기록 가져오기, 업로드, 검증 접수와 정규화 접수 (`trading-review/import/`)

- [CreateImportSession HTTP와 Member 권위 정책](trading-review/import/TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md) — ADR-091
- [Import Artifact 업로드 위임과 등록 정책](trading-review/import/TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md) — ADR-095
- [Trading Review ImportSession Creation Policy](trading-review/import/TRADING_REVIEW_IMPORT_CREATE_POLICY.md) — ADR-084·085
- [Book의 ImportSession 목록 이관 정책](trading-review/import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md) — ADR-093
- [ImportSession 단건 조회 이관 정책](trading-review/import/TRADING_REVIEW_IMPORT_SESSION_READ_POLICY.md) — ADR-092
- [ImportSession 검증 접수 위임과 재호출 정책](trading-review/import/TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md) — ADR-099
- [ImportSession 재시도 접수 정책](trading-review/import/TRADING_REVIEW_IMPORT_RETRY_POLICY.md) — ADR-110
- [정규화 결과 V2 신규 접수 정책](trading-review/import/TRADING_REVIEW_NORMALIZATION_V2_ADMISSION_POLICY.md) — ADR-104

후보·검토 기록:

- [Import 계약 후보 consumer·수용·전파 계획 (DRAFT)](trading-review/import/drafts/TRADING_REVIEW_IMPORT_CONTRACT_ACCEPTANCE_DRAFT.md)
- [Import 공개 계약 정합성 리뷰 (DRAFT)](trading-review/import/drafts/TRADING_REVIEW_IMPORT_CONTRACT_DRAFT.md)
- [Import 내부 HTTP 계약 (DRAFT)](trading-review/import/drafts/TRADING_REVIEW_IMPORT_HTTP_DRAFT.md)
- [Import request identity·replay 정합성 (DRAFT)](trading-review/import/drafts/TRADING_REVIEW_IMPORT_REPLAY_DRAFT.md)
- [Import 응답 projection·오류 정합성 (DRAFT)](trading-review/import/drafts/TRADING_REVIEW_IMPORT_RESPONSE_DRAFT.md)
- [Import validate Member 잠금·caller 권한·설정 key 후보](trading-review/import/drafts/TRADING_REVIEW_IMPORT_VALIDATE_WIRE_DRAFT.md)
- [Go 업로드 저장소와 Core Normalization Worker의 Raw 저장소·키 관계 (DRAFT)](trading-review/import/drafts/TRADING_REVIEW_RAW_STORAGE_SHARING_DRAFT.md)

## 발행한 장부(LedgerRevision) 조회 (`trading-review/ledger/`)

- [LedgerRevision 조회 정책](trading-review/ledger/TRADING_REVIEW_LEDGER_READ_POLICY.md) — ADR-103

후보·검토 기록:

- [Ledger 계약 consumer·수용·전파 리뷰 (DRAFT)](trading-review/ledger/drafts/TRADING_REVIEW_LEDGER_CONTRACT_ACCEPTANCE_DRAFT.md)
- [Ledger 조회·발행 계약 정합성 리뷰 (DRAFT)](trading-review/ledger/drafts/TRADING_REVIEW_LEDGER_CONTRACT_DRAFT.md)
- [Ledger evidence page·selection 계약 리뷰 (DRAFT)](trading-review/ledger/drafts/TRADING_REVIEW_LEDGER_EVIDENCE_DRAFT.md)

## 분석 접수·준비와 결과·근거 조회 (`trading-review/analysis/`)

- [Analysis 접수와 실행 상태 조회 정책](trading-review/analysis/TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md) — ADR-102
- [Analysis 준비 Worker의 제품·공개 계약 결정](trading-review/analysis/TRADING_REVIEW_ANALYSIS_PREPARATION_POLICY.md) — ADR-105
- [Analysis 결과 조회 1차 정책](trading-review/analysis/TRADING_REVIEW_ANALYSIS_RESULT_READ_POLICY.md) — ADR-106
- [Analysis 결과 크기와 pair 조회 정책](trading-review/analysis/TRADING_REVIEW_ANALYSIS_RESULT_SIZE_POLICY.md) — ADR-107
- [거래의 근거 조회 정책](trading-review/analysis/TRADING_REVIEW_UNIT_EVIDENCE_POLICY.md) — ADR-108

후보·검토 기록:

- [Analysis 계약 consumer·수용·전파 리뷰 (DRAFT)](trading-review/analysis/drafts/TRADING_REVIEW_ANALYSIS_CONTRACT_ACCEPTANCE_DRAFT.md)
- [Analysis 접수·운영 계약 리뷰 (DRAFT)](trading-review/analysis/drafts/TRADING_REVIEW_ANALYSIS_CONTRACT_DRAFT.md)
- [Analysis versioned read·내부 HTTP 초안](trading-review/analysis/drafts/TRADING_REVIEW_ANALYSIS_HTTP_DRAFT.md)
- [Analysis Review·Metric 응답 리뷰 (DRAFT)](trading-review/analysis/drafts/TRADING_REVIEW_ANALYSIS_RESPONSE_DRAFT.md)
- [Analysis selection·Unit·근거 리뷰 (DRAFT)](trading-review/analysis/drafts/TRADING_REVIEW_ANALYSIS_SELECTION_DRAFT.md)

## Account·Book·ImportSession·원본 삭제 (`trading-review/deletion/`)

- [Account 삭제의 접수와 하위 Book 정리 정책](trading-review/deletion/TRADING_REVIEW_DELETE_ACCOUNT_POLICY.md) — ADR-096
- [Book 삭제 접수 및 재호출 정책](trading-review/deletion/TRADING_REVIEW_DELETE_BOOK_POLICY.md) — ADR-094
- [ImportSession 삭제의 위임·접수·완료 정책](trading-review/deletion/TRADING_REVIEW_DELETE_IMPORT_SESSION_POLICY.md) — ADR-100
- [Raw-only·ImportSession 삭제 이관 정책](trading-review/deletion/TRADING_REVIEW_DELETION_HANDOFF_POLICY.md) — ADR-097
- [Raw-only 삭제의 위임·접수·완료 정책](trading-review/deletion/TRADING_REVIEW_RAW_DELETION_POLICY.md) — ADR-098

후보·검토 기록:

- [Account DELETE 내부 위임과 wire 후보](trading-review/deletion/drafts/TRADING_REVIEW_DELETE_ACCOUNT_WIRE_DRAFT.md)
- [Trading Review 삭제 control·중첩 scope 검토 (DRAFT)](trading-review/deletion/drafts/TRADING_REVIEW_DELETION_CONTROL_REVIEW_DRAFT.md)
- [Raw-only DELETE Member 잠금·caller 권한 후보](trading-review/deletion/drafts/TRADING_REVIEW_RAW_DELETION_WIRE_DRAFT.md)

## 재처리 접수, receipt, 요청 규칙 (`trading-review/reprocessing/`)

- [재처리 wire·consumer 수용 계획](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_CONSUMER_ACCEPTANCE.md)
- [Trading Review 재처리 채택 정책](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_POLICY.md) — ADR-080
- [Trading Review 재처리 receipt 수명·삭제 정책](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_RECEIPT_RETENTION.md) — ADR-081
- [Trading Review 재처리 요청 검증 정책](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_REQUEST_PROFILE.md) — ADR-082
- [Trading Review 재처리 wire·오류·중계 상세 계약](trading-review/reprocessing/TRADING_REVIEW_REPROCESSING_WIRE_CONTRACT.md)

후보·검토 기록:

- [복합 재처리 결과 수명·ACK 정책 초안](trading-review/reprocessing/drafts/TRADING_REPROCESSING_RESULT_LIFECYCLE_DRAFT.md)
- [Reprocessing request/receipt·No-Run 응답 계약 상세안](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_ADMISSION_CONTRACT_DRAFT.md)
- [Reprocessing request/execution binding 논의안 (DRAFT)](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_BINDING_POLICY_DRAFT.md)
- [Reprocessing consumer·legacy·receipt/profile 통합 리뷰 (DRAFT)](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_CONSUMER_REVIEW_DRAFT.md)
- [재처리 replay·retry·child 실행 identity 후보 (DRAFT)](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_IDENTITY_DRAFT.md)
- [Reprocessing identity/hash 정책 논의안 (DRAFT)](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_IDENTITY_POLICY_DRAFT.md)
- [Reprocessing public/internal OpenAPI 후보](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_OPENAPI_DRAFT.md)
- [Reprocessing 정책 채택 결정표](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_POLICY_DECISIONS_DRAFT.md)
- [Reprocessing 원 admission receipt 논의안 (DRAFT)](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_RECEIPT_POLICY_DRAFT.md)
- [Reprocessing receipt 수명 정책 — 확정 안내](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_RECEIPT_RETENTION_DRAFT.md)
- [ADR-082 요청 예산 조합·경계 검토](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_REQUEST_BUDGET_REVIEW_DRAFT.md)
- [Reprocessing request 검증·동등성·크기 profile 후보](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_REQUEST_PROFILE_DRAFT.md)
- [ADR-082 채택 범위 검토·수정 권고](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_REQUEST_PROFILE_REVIEW_DRAFT.md)
- [Reprocessing 불명 source pin 처리 논의안 (DRAFT)](trading-review/reprocessing/drafts/TRADING_REVIEW_REPROCESSING_SOURCE_PIN_POLICY_DRAFT.md)
- [Workflow 계약 후보 consumer·수용·전파 (DRAFT)](trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_CONTRACT_ACCEPTANCE_DRAFT.md)
- [Workflow 재처리 접수·산출물 계약 후보 (DRAFT)](trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_CONTRACT_DRAFT.md)
- [Workflow request/response·receipt DTO 권장 후보](trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_DTO_DRAFT.md)
- [Workflow HTTP 경계·operation registry 후보](trading-review/reprocessing/drafts/TRADING_REVIEW_WORKFLOW_HTTP_DRAFT.md)

## Compute와 주고받는 입력·결과의 identity, 전달, 무결성과 runtime 삭제 (`trading-review/compute-protocol/`)

- [Trading Analytics Input Identity V1](trading-review/compute-protocol/TRADING_ANALYTICS_INPUT_IDENTITY.md)
- [Trading Analytics Job Protocol V1](trading-review/compute-protocol/TRADING_ANALYTICS_JOB_PROTOCOL.md)
- [Trading Analytics Result Delivery V1](trading-review/compute-protocol/TRADING_ANALYTICS_RESULT_DELIVERY.md)
- [Trading Analytics Result Integrity V1](trading-review/compute-protocol/TRADING_ANALYTICS_RESULT_INTEGRITY.md)
- [Trading Normalization Input Identity V1](trading-review/compute-protocol/TRADING_NORMALIZATION_IDENTITY.md)
- [Trading Normalization Result Delivery V1](trading-review/compute-protocol/TRADING_NORMALIZATION_RESULT_DELIVERY.md)
- [Trading Normalization Result Integrity V1](trading-review/compute-protocol/TRADING_NORMALIZATION_RESULT_INTEGRITY.md)
- [Trading Normalization runtime deletion](trading-review/compute-protocol/TRADING_RUNTIME_DELETION.md)

후보·검토 기록:

- [Analytics 실행 제한과 프로세스 격리 — ADR-071 검토 초안](trading-review/compute-protocol/drafts/TRADING_ANALYTICS_EXECUTION_POLICY_DRAFT.md)
