# Core 엔지니어링 기록 지도

Core가 소유하는 설계·검증·전환 기록의 진입점이다. 제품 정책은 context 정본(`docs/` snapshot)이 우선하며,
여기의 기록은 Core 구현 범위·실행한 검사·미실행과 운영 잔여 조건을 구분한다. 작업 규칙은 [AGENTS.md](../AGENTS.md)를 따른다.
새 기록을 추가하면 해당 묶음에 한 줄을 추가한다. `AGENTS.md`에는 기능별 진행 상황을 누적하지 않는다.

## Trading Review 중계(Core → Go)

### Owner Query(ADR-086, metadata 단건 GET 두 개)

[설계](OWNER_QUERY_PROXY_IMPLEMENTATION.md)와 [실행·미실행 기록](OWNER_QUERY_PROXY_VERIFICATION.md)을 먼저 확인한다.
[전용 서비스 fixture](OWNER_QUERY_SERVICE_FIXTURE.md)는 실제 컴포넌트 검증용이며 key/회원/DB/TR writer 인계·운영 활성화와 구분한다.

- [production 조립 계획](OWNER_QUERY_PRODUCTION_COMPOSITION.md), [loader/명시 preparation 검증](OWNER_QUERY_PREPARATION_VERIFICATION.md): strict snapshot·명시 capability/소유 cleanup 격리 구현
- [위임 발급기 설계](OWNER_QUERY_DELEGATION_ISSUER.md)·[구현·검증](OWNER_QUERY_DELEGATION_VERIFICATION.md)
- [Boot opt-in 조립/lifecycle 검증](OWNER_QUERY_BOOT_VERIFICATION.md)
- [일반 Main 서비스 수용](OWNER_QUERY_MAIN_VERIFICATION.md): 실제 primary pool/SQL·callback drain
- [격리 snapshot 교체/fleet 수용](OWNER_QUERY_ROTATION_VERIFICATION.md)
- [실제 Main body/취소 수용](OWNER_QUERY_TRANSPORT_VERIFICATION.md)
- [운영/후속 구현 분리](OWNER_QUERY_ACTIVATION_READINESS.md): 실제 key/회원/DB/운영 인계는 미완료

### Account·Book 목록(ADR-087·088)

- [Account 목록 capability 검증](ACCOUNT_LIST_PROXY_VERIFICATION.md): 목록 전용 issuer/profile·strict query·bounded decoder/transport·선택적 Controller·명시 preparation 격리 구현
- [Account 목록 Boot/Main 선택·security/headers·공통 drain](ACCOUNT_LIST_RUNTIME_VERIFICATION.md)
- [Account 목록 실제 Main16개·snapshot8개 수용](BOOK_LIST_HTTP_REVIEW.md#account-목록의-최신-실제-증거). Web UI·전체 AL-A/운영은 남아 있다.
- [Book 목록 HTTP 검토](BOOK_LIST_HTTP_REVIEW.md): 정책/wire는 ADR-088로 확정
- [Core Book capability 검증](BOOK_LIST_PROXY_VERIFICATION.md): 전용 issuer·current operation 권한·strict 중계·명시 preparation·기본 거부 SQL/CAS
- [Book Boot/Main의 독립 선택·공통 수명](BOOK_LIST_RUNTIME_VERIFICATION.md). 전체 BL-A와 운영 인계는 남아 있다.

### 생성·삭제

- CreateAccount: [Member 권한 잠금](ACCOUNT_CREATE_MEMBER_FENCE.md)·[중계 capability](ACCOUNT_CREATE_PROXY_VERIFICATION.md)·[Boot 선택과 종료](ACCOUNT_CREATE_RUNTIME_VERIFICATION.md)
- CreateBook: [위임·권위·Member 잠금](BOOK_CREATE_MEMBER_AUTHORITY.md)·[중계 capability](BOOK_CREATE_PROXY_VERIFICATION.md)·[Boot 선택과 종료](BOOK_CREATE_RUNTIME_VERIFICATION.md)
- Account 삭제: [Member 권위](ACCOUNT_DELETE_MEMBER_AUTHORITY.md)·[DELETE 중계와 상태 호환](ACCOUNT_DELETE_RELAY.md)
- Book 삭제: [Member 권위](BOOK_DELETE_MEMBER_AUTHORITY.md)·[DELETE 중계와 상태 호환](BOOK_DELETE_RELAY.md)
- Raw-only artifact 삭제(ADR-098): [Member 권위](RAW_DELETE_MEMBER_AUTHORITY.md)·[DELETE 중계와 상태 호환](RAW_DELETE_RELAY.md). 서비스 E2E와 운영 인계는 남아 있다.

### Import

- 생성(ADR-091): [Auth 위임과 Member 잠금](IMPORT_CREATE_MEMBER_AUTHORITY.md)·[공개 POST 중계](IMPORT_CREATE_RELAY_VERIFICATION.md)
- 단건 GET(ADR-092): [Core 중계](IMPORT_SESSION_GET_RELAY.md)
- 목록(ADR-093): [응답 크기·heap·활성화 조건](IMPORT_SESSION_LIST_RELAY_SIZING.md)·[decoder 검증](IMPORT_SESSION_LIST_DECODER_VERIFICATION.md)·[보호된 임시 저장·본문 검증·취소](IMPORT_SESSION_LIST_STAGED_TRANSPORT_VERIFICATION.md)·[목록 전용 위임과 공개 경로](IMPORT_SESSION_LIST_CORE_RELAY.md)
- 업로드(ADR-095): [Member 권위](IMPORT_ARTIFACT_UPLOAD_MEMBER_AUTHORITY.md)·[독립 선택·스트리밍·보안 검증](IMPORT_ARTIFACT_UPLOAD_CORE_RELAY.md)
- 검증 접수(ADR-099): [Member 권위](IMPORT_VALIDATE_MEMBER_AUTHORITY.md)·[독립 선택·단일 POST 중계·응답/오류 변환](IMPORT_VALIDATE_RELAY.md). Worker 조건 확정·Go fixture 정렬·운영 DDL 적용은 남아 있다.
- 재시도 접수(ADR-110): [독립 선택·Member 권위·응답 변환](IMPORT_RETRY_RELAY.md). 기본 꺼짐이며 운영 DDL 적용은 남아 있다.
- ImportSession 삭제(ADR-100): [Member 권위](IMPORT_SESSION_DELETE_MEMBER_AUTHORITY.md)·[DELETE 중계와 상태 호환](IMPORT_SESSION_DELETE_RELAY.md). 서비스 E2E는 integration에서 연결했고([integration#94](https://github.com/refinvest-dev/integration/pull/94)) 운영 인계는 남아 있다.

### 분석

- 접수와 조회 9개(ADR-102·106·107·108): [독립 선택·Member 권위·요청/응답 검사](TRADING_ANALYSIS_RELAY.md). 기본 꺼짐이다. 9개 모두 [서비스 연결 시험](https://github.com/refinvest-dev/integration/blob/29f6aef/docs/analysis-main-e2e.md)을 통과했고 운영 DDL 적용은 남아 있다.

### 장부

- Revision 단건·목록 조회(ADR-103): [독립 선택·Member 권위·응답 검사·크기](TRADING_LEDGER_RELAY.md). 기본 꺼짐이며 운영 DDL 적용과 한도 확정은 남아 있다.

### Member Authority

[구현 경계](MEMBER_AUTHORITY_IMPLEMENTATION.md)·[상태·판정·HTTP 검증](MEMBER_AUTHORITY_VERIFICATION.md)

## 전환(rollout)·운영

- [운영 설정](OPERATIONS_CONFIGURATION.md)
- [Schema migration](SCHEMA_MIGRATION_ROLLOUT.md)·[Backtest capacity](BACKTEST_CAPACITY_ROLLOUT.md)·[Deletion count snapshot](DELETION_COUNT_SNAPSHOT_ROLLOUT.md)
- Trading: [삭제](TRADING_DELETION_ROLLOUT.md)·[Raw policy clocks](TRADING_RAW_POLICY_CLOCKS_ROLLOUT.md)·[Raw retention](TRADING_RAW_RETENTION_ROLLOUT.md)·[Evidence별 record 행(ADR-101)](TRADING_EVIDENCE_RECORD_ROWS_ROLLOUT.md)

## 아키텍처·리팩토링

- [리팩토링 실행 계획](REFACTORING_PLAN.md)·[인계](REFACTORING_HANDOFF.md)·[Architecture Audit](ARCHITECTURE_AUDIT.md)
- [Trading Review 구조 정렬](TRADING_REVIEW_ALIGNMENT_PLAN.md)
