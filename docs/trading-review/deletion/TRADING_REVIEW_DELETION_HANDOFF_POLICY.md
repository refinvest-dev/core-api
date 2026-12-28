# Raw-only·ImportSession 삭제 이관 정책

[ADR-097](../../DECISIONS.md#adr-097--raw-only-and-importsession-deletion-cutover)에서 삭제 기능의 제공 범위,
기존 요청 재호출과 단일 Writer 전환 조건을 확정한다. 삭제 범위·보관·부재 판정은
[데이터 수명주기 §7~8](../TRADING_DATA_LIFECYCLE.md), 공개 요청·상태는 [API §9](../TRADING_REVIEW_API.md)를 따른다.

## 제공 범위와 구현 순서

운영 전환 뒤에도 Account·Book에 더해 Raw-only와 ImportSession 삭제를 계속 제공한다.
구현·격리 검증 순서는 **Raw-only → ImportSession**이다. 두 공개 DELETE의 Go 접수·실행·상태 조회를 각각 검증한 뒤
공유 Core 삭제 Worker를 종료한다. Account·Book의 완료 범위와 검증 증적은 각 정책에 연결하고, 실제 운영 활성화는
[서비스 경계의 이관 조건](../TRADING_REVIEW_SERVICE_BOUNDARY.md#이관과-완료-gate)을 함께 적용한다.

현재 Core 삭제 Worker는 scope나 접수 Writer 조건 없이 미완료 요청을 선점한다. 전환 전 Core를 Trading Review의
유일한 쓰기 주체로 사용하고 전환 후 Go가 Trading Review 쓰기를 소유한다. Core는 브라우저 인증·CSRF·Member 권위와
Go 중계를 담당한다. 두 DELETE의 권한을 각각 부여하고 신규 접수·재호출의 현재 Member와 소유권을 확인한다.
내부 위임 scope 값, 호출자 설정 키, 오류 registry·요청 예산 등은 해당 operation의 구현 전에 별도 계약으로 확정한다.
[Core 공유 Worker 선점](https://github.com/refinvest-dev/core-api/blob/f31ac20d05bf97acbb03c0a987327d9ae63b407f/tradingreview/adapter/persistence/src/main/kotlin/com/refinvest/core/tradingreview/adapter/persistence/JdbcTradingDeletionWorkStore.kt#L21)

| 공개 경로 | 접수·실행 범위 |
|---|---|
| `DELETE /trading-source-artifacts/{artifactId}` | 대상 artifact 하나의 원본 접근·재파싱과 해당 입력을 사용하는 새 작업을 차단한다. 영향을 받는 진행 중 작업·늦은 결과와 원본·키·임시 사본을 추적해 정리한다. 이미 발행된 Ledger Revision·Analysis와 기존 계약이 허용하는 조회·canonical 입력 사용을 보존한다. |
| `DELETE /trading-import-sessions/{importSessionId}` | 대상 Session과 종속 scope의 접근·작업을 차단한다. Session에 기여한 기록과 provenance가 남은 Revision·descendant 및 종속 Analysis·재처리의 논리적 범위를 고정한다. 영향을 받는 불변 Revision 전체를 정리하고, Book의 최신 포인터를 최신 unaffected Revision 또는 null로 갱신한다. 독립 Session·Revision은 보존한다. |

최초 접수는 현재 삭제 Guard·차단·generation, 요청 시점 count와 정리 범위, 원 요청과 멱등 매핑을 동일 Tx에서 확정한다.
필요한 분석 차단도 같은 Tx에 참여한다. 원본·키·외부 실행은 commit 후 정리하고 필요한 부재 증거를 확인한 뒤
`COMPLETED`로 확정한다. Raw-only는 artifact 한 개만 집계하고, ImportSession은 원 요청에 고정한 논리적 범위를 집계한다.
멱등 재호출·후속 정리·복구 때 원 count와 snapshot provenance를 보존한다.
Raw-only 접수로 영향을 받는 `VALIDATING` Session은 기존 규칙에 따라 `SOURCE_ARTIFACT_DELETED`와 함께
`PROCESSING_FAILED`로 전이하며 늦게 도착한 해당 실행의 결과를 폐기한다.

## 멱등성과 상태 호환성

공개 DELETE는 현재 `202` 응답과 `GET /trading-deletion-requests/{deletionRequestId}`의 상태 조회 의미를 유지한다.
기존 `deleteTradingSourceArtifact`, `deleteTradingImportSession`의 owner·operation·key namespace와
target ID fingerprint를 재사용한다. ImportSession의 과거 `IMPORT_SUBTREE`와 현재 `IMPORT_SESSION_SUBTREE`는
같은 논리적 범위로 대조하고 원 요청에 저장된 scope 표기는 보존한다. 대상이 정리된 뒤에도 현재 권위와 보존된 범위로 원 요청을 확인할 수 있어야 한다.
[Core Raw-only 접수](https://github.com/refinvest-dev/core-api/blob/f31ac20d05bf97acbb03c0a987327d9ae63b407f/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/importsession/deleteartifact/DeleteTradingSourceArtifactService.kt) ·
[Core ImportSession 접수](https://github.com/refinvest-dev/core-api/blob/f31ac20d05bf97acbb03c0a987327d9ae63b407f/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/importsession/delete/DeleteTradingImportSessionService.kt)

- **같은 키·같은 대상**은 원 요청 ID와 현재 상태를 반환한다. 같은 owner·operation의 **같은 키·다른 대상**은
  기존 `409 IDEMPOTENCY_PAYLOAD_CONFLICT`를 반환한다.
- **새 키·같은 대상**에 같은 owner·operation·scope의 원 요청이 확인되면 새 키를 그 요청에 결속하고 같은
  영수증을 반환한다. 동시 접수에서도 원 요청은 하나다. 기존 원 요청이 `FAILED`인 경우에도 원 실패 상태를 반환하고,
  별도 remediation은 승인된 복구 흐름으로 처리한다.
- **새 키·새 대상**은 현재 owner·부모·삭제 Guard와 해당 scope의 최초 접수 규칙을 따르며, 요청이 저장된 뒤에 `202`를 반환한다.
  접수 결과가 불명확하면 같은 키로 원 상태를 확인한다. 중계 장애에 대한 기존 Kotlin 쓰기 fallback은 사용하지 않는다.

## 운영 인계 순서

1. Core가 유일한 Writer인 동안 스코프별 신규 접수 경로와 미완료 요청을 확인한다. Core가 접수한 미완료
   Account·Book·Raw-only·ImportSession은 Core에서 완료하거나 검증된 복구 경로와 담당 주체에 배정한다.
   원 ID·멱등 매핑·count·checkpoint와 복구 연결을 보존한다. 근거가 없는 요청의 Go workset을 현재 행에서 추정하지 않는다.
2. Go 활성화 전에 신규 Trading Review 쓰기를 잠시 차단하고 기존 Writer·공유 삭제 Worker 종료, 실행 중 처리 종료 및
   DB 연결 반환을 확인한다. 동일 DB의 요청·lease를 다시 점검하고 전환 대상 데이터·파일·권한을 대조한다.
   점검에서 보류 행이 없어도 두 신규 DELETE의 처리 경로 준비와 단일 Writer를 별도로 확인한다.
3. 네 scope의 처리 경로와 기존 GET을 준비한 다음 Go 쓰기를 활성화한다. Go 업무 쓰기가 시작된 뒤 되돌릴 때는
   현재 요청·lease와 데이터 소유권을 정리한 복구 절차를 적용한다. 공유 Core Worker 재기동은 Go 요청에 대한
   별도 인수·복구 검증 이후에만 검토한다.

[Account·Book 전환 리허설](https://github.com/refinvest-dev/integration/pull/88)은 Core 미완료 요청의 조회·재호출과
Go 요청의 완료를 분리해 검증했다. [읽기 전용 인계 점검](https://github.com/refinvest-dev/integration/pull/89)은 기존
잔여 요청을 식별하는 증거로 사용한다.

## 구현 이후 수용 기준

- Raw-only 완료 후 대상 raw·키·사본·해당 실행의 부재, 늦은 발행 차단, 다른 artifact 및 기존 Ledger·Analysis의 정상 조회를 확인한다.
- ImportSession 삭제로 영향받는 불변 Revision·descendant·분석·재처리가 정리되고, 독립 결과와 올바른 latest pointer가
  유지되는지 확인한다. 공유 자원, 중첩 삭제, 누락된 모듈 근거는 접근 차단·정리 진행·완료의 각 단계에서 검증한다.
- 두 경로 모두 원 키 replay, 다른 키의 동일 대상 replay, 동일 키의 다른 대상 충돌, Worker 재시작과 부분 실패,
  실제 Core 중계·Go 접수·기존 상태 GET·단일 Writer 인계를 확인한다. Account·Book 증적을 이 두 스코프에 대입하지 않는다.

이번 채택 범위는 구현 순서, 공개 동작 호환 및 운영 전환 조건이다.
[ADR-098 Raw-only 삭제 정책](TRADING_REVIEW_RAW_DELETION_POLICY.md)에서 첫 경로의 내부 위임·HTTP·오류와 완료 조건을
확정했다. ImportSession의 같은 항목은 [ADR-100](TRADING_REVIEW_DELETE_IMPORT_SESSION_POLICY.md)에서 확정했다. 두 경로의 물리 스키마·실제 수용과 운영 전환 증거는 후속이다.
