# Raw-only DELETE Member 잠금·caller 권한 후보

상태: **리뷰 후보**. [ADR-098](../TRADING_REVIEW_RAW_DELETION_POLICY.md)의 채택 범위인 원본 artifact DELETE 하나에 연결한다.
이 문서는 Core Auth가 소유할 Member 잠금 함수와 caller 권한의 **이름과 계약**만 후보로 정의한다. 정책, 접수·오류·Worker
의미는 채택 정본이 정하며 여기서 다시 승인하거나 바꾸지 않는다. Core 발급·Auth 구현과 Main 활성화는 별도로 검증한다.
[Account 선례](TRADING_REVIEW_DELETE_ACCOUNT_WIRE_DRAFT.md)와 같은 형식이며 그 Account 후보를 이 operation에 상속하지 않는다.

## 요청과 권한

| 항목 | 값 |
|---|---|
| 기존 공개 operation | `deleteTradingSourceArtifact` · `DELETE /trading-source-artifacts/{artifactId}` |
| 내부 operation | `deleteOwnerTradingSourceArtifact` · `DELETE /internal/trading-review/v1/source-artifacts/{artifactId}` |
| 서비스·위임 | TLS, Core 서비스 credential과 RS256 사용자 위임 모두 필요 |
| audience·scope | `refinvest:trading-review:import:v1` · `trading-review:import:artifact:delete` |
| caller 권한(후보) | `core-api`의 별도 Raw-only 삭제 권한. Core Auth의 설정 컬럼은 `artifact_delete_allowed`, 기본값은 거부 |
| Member 잠금 함수(후보) | `lock_trading_source_artifact_delete_member(target_member_id bigint, approved_revision bigint) → boolean` |
| 대상과 멱등 키 | canonical 양수 int64 경로 ID, 단일 `Idempotency-Key`, body·query 없음 |

서명·issuer·시간·actor·scope 검증과 요청·오류 의미는 [ADR-098 정책](../TRADING_REVIEW_RAW_DELETION_POLICY.md)과
[위임 프로필](../../access/TRADING_REVIEW_OWNER_QUERY_AUTH_POLICY.md)을 따른다. 이 후보는 그 목록에 항목을 더하지 않는다.

## caller 권한

`artifact_delete_allowed`는 `core-api` caller가 이 operation 하나를 호출해도 되는지만 나타낸다. 기본값은 거부이며
명시 부여 전에는 위임 발급과 Member 잠금이 모두 거절한다. 다음 권한으로 대체하거나 겸용할 수 없다.

- 같은 Import audience의 업로드(`import_artifact_upload_allowed`)·생성·단건/목록 read·검증 접수 권한.
- Account·Book 삭제 권한(`account_delete_allowed`, `book_delete_allowed`).
- 후속 ImportSession 삭제 권한. [ADR-097](../TRADING_REVIEW_DELETION_HANDOFF_POLICY.md)의 ImportSession 경로는 별도 operation과
  권한으로 정의하며 이 컬럼을 재사용하지 않는다.

위임 scope `trading-review:import:artifact:delete`와 caller 권한은 각각 검증한다. 하나가 맞아도 다른 하나를 대신하지 않는다.
Go ingress와 Core Member Authority는 같은 operation을 각각 등록하며, 한쪽의 허용이 다른 쪽의 허용이 아니다.

## Member 잠금 함수

Core Auth는 Go가 쓰는 동일 PostgreSQL primary에 `lock_trading_source_artifact_delete_member`를 제공하는 안이다.

| 반환 | 의미 |
|---|---|
| `true` | 현재 Member가 허용 상태이고 `core-api`의 `artifact_delete_allowed`가 켜져 있으며 권위 revision이 `approved_revision`과 같다. 행을 호출 Tx 끝까지 공유 잠근다. |
| `false` | Member 차단, caller 비활성·미허용(`artifact_delete_allowed` 포함)으로 현재 상태가 명시 거절이다. Go는 `403 MEMBER_ACCESS_DENIED`로 거절한다. |
| `NULL` | 정책 미준비, revision 불일치, Member·caller 정보 누락처럼 권위를 확정할 수 없다. Go는 `503 AUTHORITY_UNAVAILABLE`로 거절하며 허용으로 대체하지 않는다. |

함수는 정책 행과 필요한 caller 행, Member 행을 공유 잠금으로 읽으며 수정하지 않는다. 복구 중인 standby에서는 NULL이다.
Auth가 함수와 권한을 소유하고 Go는 실행 권한만 사용한다. 함수를 호출하는 Tx의 책임과 거절 매핑은 [ADR-098](../TRADING_REVIEW_RAW_DELETION_POLICY.md#내부-http와-member-권위)이 정한다.

Go는 **신규 접수·원 키 재호출·새 키 결속 모두**에서 현재 권한을 먼저 잠근다. 순서는 Member → 원 namespace
`(owner, deleteTradingSourceArtifact, key)`의 키 결속 판단 → 대상 저장 관계 확인이다. 키 결속이 대상 조회에 앞서는 규칙과
`Artifact → Session → Book → Account`의 실제 SQL 잠금 순서는 정책과 Go 저장 설계의 검증 대상이며, 이 문서가 새로 정하지 않는다.
Member 차단이 먼저 커밋하면 접수와 재호출 모두 거절하고, 허용 상태라도 승인 revision이 바뀌었으면 NULL이다.
[PostgreSQL 행 잠금](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS)

## 이름 결정과 규칙 대조

Go 저장소의 격리 fixture는 이미 `lock_trading_source_artifact_delete_member(bigint, bigint) → boolean`과
`auth_authority_callers.artifact_delete_allowed`를 후보로 쓴다. 이 문서는 **그 두 이름을 유지**한다. 기존 Core 이름과의
대조는 다음과 같다.

| operation | 함수 | caller 컬럼 |
|---|---|---|
| Account 삭제 | `lock_trading_account_delete_member` | `account_delete_allowed` |
| Book 삭제 | `lock_trading_book_delete_member` | `book_delete_allowed` |
| Book 생성 | `lock_trading_book_create_member` | — |
| Import 업로드 | `lock_trading_import_upload_member` | `import_artifact_upload_allowed` |
| **Raw-only 삭제(후보)** | `lock_trading_source_artifact_delete_member` | `artifact_delete_allowed` |

- 함수: 삭제 함수는 `lock_trading_<대상 자원>_delete_member` 형태이고, 자원은 DeletionRequest의 대상 형식과 맞는다
  (`TRADING_ACCOUNT`→`account`, `TRADING_SOURCE_ARTIFACT`→`source_artifact`). 후보는 이 규칙과 일치한다.
  업로드 함수는 `import_upload`를 쓰지만 이는 ImportSession 하위 작업의 이름이며 삭제 대상 자원 규칙과 다르다.
- 컬럼: 대응하는 자원 이름을 쓰는 `account_delete_allowed`·`book_delete_allowed`와 달리 `artifact_delete_allowed`에는
  `source_`도, 업로드 컬럼의 `import_` 접두어도 없다. **이 불일치를 숨기지 않는다.** 그대로 두는 이유는 (1) 컬럼은 Core Auth
  내부 설정이며 wire·OpenAPI·scope에 노출되지 않고 (2) 동사 `delete`가 `import_artifact_upload_allowed`와의 혼동을 막으며
  (3) 현재 Core 쪽에 구현이 없어 Go fixture와 문서의 이름을 그대로 쓰면 Go·Core·Context가 한 이름으로 맞기 때문이다.
- 이 대조는 이름의 가독성 판단일 뿐 계약 의미를 바꾸지 않는다. 이후 Core Auth가 `import_artifact_delete_allowed`처럼 다른
  이름이 낫다고 판단하면 구현 전에 이 문서를 먼저 바꾸고, Go fixture
  (`internal/modules/tradingrecord/tests/integration/bookdeletion/testdata/raw-artifact-delete-authority-candidate.sql`)와
  Go 문서의 후보 이름을 같은 변경으로 맞춘다. 이름이 어긋난 채 Go의 `SELECT`가 운영 DB에서 실패하는 것을 허용하지 않는다.

## 활성화 조건

[내부 Import OpenAPI](../../../../openapi/drafts/trading-review-import.yaml)의 `deleteOwnerTradingSourceArtifact`와
[Member authority](../../../../openapi/drafts/trading-review-member-authority.yaml)의 exact scope는 이미 반영되어 있으며 함수·컬럼 이름은 wire에 노출되지 않아
OpenAPI에 옮기지 않는다. 공개 계약과 기존 삭제 상태 GET `GET /trading-deletion-requests/{deletionRequestId}`는 유지한다.
다음을 모두 확인한 뒤에야 Main 연결을 검토한다.

1. Core의 `trading-review:import:artifact:delete` 위임 발급과 Auth의 함수·`artifact_delete_allowed` 권한 구현.
2. 검증된 오류 중계. 내부 서비스 인증·위임 실패와 `403 CALLER_NOT_ALLOWED`는 공개 `502`, `403 MEMBER_ACCESS_DENIED`는 보존.
3. Core의 read-only 기존 상태 GET이 동일 primary에 접수된 Go 요청의 진행·완료·실패와 legacy 상태를 읽는 호환.
4. Core 삭제 Worker 중단과 단일 쓰기 주체 전환. [ADR-097](../TRADING_REVIEW_DELETION_HANDOFF_POLICY.md) 조건을 따른다.

이 후보는 ImportSession 삭제, 다른 operation의 위임, Upload·Book·Account 삭제 권한의 부여나 확대, ARCHIVED 부모 아래의
신규 Raw-only 접수를 정하지 않는다. 정적 후보 문서는 구현·실제 Core 중계·Member Tx 동시성·운영 수용의 증거가 아니다.
