# LedgerRevision 조회 정책

**ADR-103 채택.** 공개 조회 두 개에 적용한다. 공개·내부 OpenAPI와 Member Authority에 반영했으며 구현, 실제 수용,
활성화는 후속이다.

| 공개 operation | 공개 경로 | 내부 operation과 경로 |
|---|---|---|
| `listLedgerRevisions` | `GET /trading-books/{tradingBookId}/ledger-revisions` | `listOwnerTradingLedgerRevisions`<br>`GET /internal/trading-review/v1/books/{bookId}/ledger-revisions` |
| `getLedgerRevision` | `GET /ledger-revisions/{ledgerRevisionId}` | `getOwnerTradingLedgerRevision`<br>`GET /internal/trading-review/v1/ledger-revisions/{ledgerRevisionId}` |

Canonical record와 manifest 본문, Review Unit, evidence, quality report 전용 조회, 재처리와 lineage 기록은 포함하지
않는다. [ADR-077](../../DECISIONS.md#adr-077--trading-review-ledger-read-and-evidence-contract-candidate-draft) 후보 가운데 두
조회에 필요한 LP01~04의 일부만 정하고 LP05와 나머지는 초안으로 남긴다. 저장 형식, hash 규격, Compute 계약과 발행
흐름은 바꾸지 않는다.

## 채택한 선택

| # | 항목 | 결정 | 근거 | 선택하지 않은 대안 |
|---|---|---|---|---|
| 1 | 채택 범위 | 목록·단건 두 GET | 발행한 장부를 조회하는 최소 범위다. evidence는 별도 wire가 필요하다. | evidence까지 함께 채택 |
| 2 | Instrument 정보 | 공개 `InstrumentDescriptor`의 필수 항목에서 `baseAsset`·`quoteAsset`·`quantityUnit`·`priceUnit`을 뺀다 | 고정 terms와 Compute 결과에 이 네 값이 없다. | terms snapshot과 pin hash를 확장한다. 이미 발행한 Revision에는 여전히 값이 없다. |
| 3 | `createdAt` | 최초 발행 Tx에 저장한 `publishedAt`과 같은 값 | 저장된 다른 생성 시각이 없다. | 준비 시각을 새로 저장한다. 기존 행은 채울 수 없다. |
| 4 | Revision ID | 저장된 UUID를 그대로 사용 | Core와 Go가 모두 UUID로 발행하고 FK가 UUID다. | 새 Revision부터 Snowflake. 전체 참조의 migration이 필요하다. |
| 5 | parent와 lineage | `parentLedgerRevisionIds=[]`, `lineage=null` | parent를 만드는 writer가 없고 두 값을 저장하지 않는다. | 저장 관계를 먼저 추가한다. |
| 6 | `coverage` | 두 원본의 관측 시각 전체를 덮는 half-open 구간 | Revision 단위 구간은 저장돼 있지 않고 원본별 관측만 있다. | 두 원본이 겹치는 구간 |
| 7 | 상위 상태 | ACTIVE Account·Book만 조회 | ImportSession 조회([ADR-092](../import/TRADING_REVIEW_IMPORT_SESSION_READ_POLICY.md)·[093](../import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md))와 같다. | [ADR-083](../account-book/TRADING_REVIEW_BOOK_METADATA_POLICY.md)처럼 ARCHIVED 열람 허용 |
| 8 | 목록 | 전체 DTO, `revisionNumber DESC` | 기존 schema를 유지하고 최신 장부를 먼저 보여준다. | 요약 DTO와 상세 조회 분리 |

`baseAsset`·`quoteAsset`·단위는 symbol 문자열에서 추론하지 않는다
([지원 상품 판정](../TRADING_REVIEW.md#binance-csv-dialect-v1)). 2번은 공개 응답의 필수 항목을 줄이는 변경이다. 두 조회는
Core와 Go 어디에도 공개 구현이 없다. 저장소 밖의 소비자는 확인하지 않았으므로 활성화 전에 확인한다.

## 위임과 현재 권한

- 위임 audience는 `refinvest:trading-review:ledger:v1`이다. scope는 단건
  `trading-review:ledger:revision:read`, 목록 `trading-review:ledger:revisions:list`를 분리한다. Import·Analysis·metadata
  조회 scope는 이 권한을 부여하지 않는다.
- Go ingress와 Core Member Authority에 두 operation의 호출자를 각각 등록하고 기본 거부한다. 초기 호출자는
  `core-api`이며 서비스 인증의 주체와 `act.sub`가 일치해야 한다.
- `typ`, `sub`, `act.sub`, issuer/kid, JWT 4,096 bytes, TTL 60초, skew 5초, 현재 Member 확인과 취소·시간 예산은
  [ADR-092](../import/TRADING_REVIEW_IMPORT_SESSION_READ_POLICY.md#core-위임과-현재-member)를 따른다. 권위 확인은 업무 DB Tx
  밖에서 매 요청 수행하며 그 전에는 resource를 조회하지 않는다.

## 입력과 가시성

- `ledgerRevisionId`는 소문자 8-4-4-4-12 형식의 UUID다. 다른 표기는 `400 REQUEST_INVALID`다. 공개 schema의 ID는
  계속 opaque string이며 client는 값을 해석하거나 정렬하지 않는다.
- Book ID, `page`, `size`와 거절할 query·body 규칙은
  [ADR-093의 페이지 입력](../import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md#페이지-입력과-호환성)을 따른다. 단건은 query와
  body를 받지 않는다.
- 현재 사용자가 소유한 ACTIVE Account·Book의 발행된 Revision만 반환한다. 부재와 타인 소유는 같은
  `404 RESOURCE_NOT_FOUND`다. 소유한 상위가 비활성이거나 tombstone이 있으면 `410 RESOURCE_DELETED`다.
- [ImportSession 삭제](../deletion/TRADING_REVIEW_DELETE_IMPORT_SESSION_POLICY.md)가 접수된 Session의 Revision은 접수 시점부터 목록과
  `total`에서 빠지고 단건은 `410`이다. 정리 뒤 행이 없고 삭제 범위를 판정할 근거가 없으면 `404`다.
- 원본 삭제와 원본 TTL 만료는 Revision 조회를 막지 않는다. `sourceArtifacts`는 발행 때 고정한 ID·role·hash이며 원본
  접근 가능 여부를 뜻하지 않는다.
- 결과 V1과 V2 Revision을 모두 반환한다. 이 응답은 분석 가능 여부를 알려 주지 않는다.

## 응답의 출처

모든 값은 발행 때 고정한 자료에서 만든다. 현재 pin, 현재 terms, 현재 시각이나 다른 Revision으로 채우지 않는다.

| 공개 필드 | 출처 |
|---|---|
| `id`, `tradingBookId`, `revisionNumber`, `inputSetHash` | Revision 행 |
| `hashSpecificationVersion` | Revision 행의 input hash 규격 버전 |
| `sourceImportSessionIds`, `sourceArtifacts`, timezone 둘 | Revision의 input identity. 원본은 `TRADE_HISTORY`, `POSITION_HISTORY` 순서 |
| `declaredPositionMode`, `productDeclaration` | 같은 input identity의 `declaredProduct`와 `declaredPositionMode` |
| `normalizerVersionSet`, `reconstructionVersionSet` | Revision의 target version set |
| `dataPolicyVersion` | 발행한 ImportSession이 고정한 값 |
| `contentHash`, `reconciliationManifestHash` | Revision의 ledger content hash와 manifest hash |
| `canonicalRecordCount`, `episodeCount` | 저장 count의 canonical record 수와 Review Unit 수 |
| `capability`, `qualitySummary` | 저장된 capability와 quality report. `validationIssues`를 포함한다. |
| `createdAt`, `publishedAt` | 저장된 발행 시각 |
| `parentLedgerRevisionIds`, `lineage` | `[]`, `null` |

[Versioning](../TRADING_VERSIONING.md)의 선택적 reupload lineage 연결은 저장 관계와 writer가 없어 이 결정에 포함하지 않는다.
parent를 저장하는 기능을 활성화하기 전에 이 두 값의 출처를 다시 정한다.

`instrumentDescriptors`는 Revision의 record가 참조하는 instrument마다 하나이며 `instrumentId` 오름차순이다.
`instrumentId`·`venueSymbol`·`settlementAsset`·`contractMultiplier`·`instrumentTermsVersion`은 발행한 정규화 Run이 고정한
terms, `venue`·`productFamily`는 input identity에서 가져온다.

`coverage.startInclusive`는 두 원본의 `earliestObservedAt` 중 가장 이른 값이다. `coverage.endExclusive`는
`latestObservedAt` 중 가장 늦은 값에 1초를 더한 값이다. 원본 시각의 정밀도가 초이기 때문이다. 값이 없는 원본은
제외한다. 이 구간은 관측 범위일 뿐 계정 이력의 완전성을 뜻하지 않는다.

`coverageCompleteness`는 [Revision 완전성 정의](../TRADING_REVIEW.md#7-ledgerrevision과-데이터-capability)를 저장된 Review
Unit의 `reconstructionStatus`로 판정한다. 위에서부터 처음 맞는 규칙을 적용한다.

| 조건 | 값 |
|---|---|
| Unit이 없거나 `INCONSISTENT`·`UNSUPPORTED` Unit이 있음 | `INDETERMINATE` |
| `LEFT_CENSORED`와 `RIGHT_CENSORED`가 모두 있음 | `BOTH_CENSORED` |
| `LEFT_CENSORED`가 있음 | `LEFT_CENSORED` |
| `RIGHT_CENSORED`가 있음 | `RIGHT_CENSORED` |
| 모두 `COMPLETE` | `COMPLETE` |

필요한 값을 만들 수 없는 행은 `500 INTERNAL_ERROR`다. 두 원본에 관측 시각이 모두 없는 경우, record의 instrument가
고정 terms에 없는 경우가 여기에 해당한다. 목록에서 해당 행을 건너뛰거나 0·빈 값으로 채우지 않는다.

## 목록, 응답 크기와 오류

- 정렬은 `revisionNumber DESC`다. Book 안에서 현재 행의 번호는 유일하다. 삭제 뒤의 번호 재사용 여부는 정하지
  않았으므로 client는 번호를 identity로 사용하지 않는다.
- owner·상위 Guard·Session 삭제 상태·페이지·정확한 `total`은 PostgreSQL `READ COMMITTED`의 한 statement snapshot에서
  읽는다. 페이지 사이의 발행·삭제로 항목이 건너뛰거나 다시 나타날 수 있다. 빈 Book과 끝을 넘은 페이지는 `200`,
  `items: []`다.
- 목록 항목은 단건과 같은 전체 `LedgerRevision`이다. `validationIssues`의 크기에 계약상 상한이 없으므로 최대 요청
  페이지를 측정해 Go와 Core의 응답 바이트 상한과 timeout을 활성화 전에 정한다. 상한을 넘는 응답을 잘라 성공으로
  보내지 않는다. Go는 `503 TRADING_REVIEW_UNAVAILABLE`, Core는 `502 UPSTREAM_SERVICE_ERROR`를 사용한다.

| 상태 | 공개 코드 |
|---|---|
| 400 | `REQUEST_INVALID` |
| 401 / 403 | `AUTHENTICATION_REQUIRED` / `MEMBER_ACCESS_DENIED` |
| 404 / 410 | `RESOURCE_NOT_FOUND` / `RESOURCE_DELETED` |
| 500 / 502 | `INTERNAL_ERROR` / `UPSTREAM_SERVICE_ERROR` |
| 503 / 504 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE` / `REQUEST_DEADLINE_EXCEEDED` |

공개 오류는 `code`, `message`, `traceId`, `retryable`을 사용한다. `retryable`은 502·503·504에서 true다. 응답은
`Cache-Control: no-store`다. Core의 오류 변환, 성공 응답의 요청 ID·page 대조와 원문 전달은 ADR-092·093을 따른다. Core와
Go의 route는 각각 기본 비활성이며 Core에는 fallback할 기존 구현이 없다.

## 구현과 활성화 순서

1. **Context wire(반영).** [공개 OpenAPI](../../../openapi/core-api.yaml)의 `InstrumentDescriptor` 필수 항목과 두 operation의
   오류 선언, [Ledger 내부 OpenAPI](../../../openapi/drafts/trading-review-ledger.yaml),
   [Member Authority](../../../openapi/drafts/trading-review-member-authority.yaml)의 audience·scope를 반영했다. 새 OpenAPI
   파일은 integration의 파일 분류에 등록돼 있다.
2. **Go.** 두 Query와 PostgreSQL Reader, 내부 GET, 기본 비활성 Main 선택을 구현한다.
3. **Core.** 위임 발급·authority와 공개 route 중계를 추가한다.
4. **수용.** 실제 PostgreSQL에서 owner·타인·상위 삭제·Session 삭제·원본 삭제, V1·V2, Core가 발행한 기존 행,
   `coverage`와 완전성 판정, 최대 페이지를 확인한 뒤 Core→Go HTTP로 연결한다.

활성화 전에 운영 DB의 기존 Revision이 위 출처에서 모두 만들어지는지 확인한다. 확인하지 않은 행의 값을 보정하지 않는다.

## 확인한 범위

2026-12-21에 context `020f6d6`, Core `5e1fa9c`, Go `60ac825`, Compute `a1c3e52`를 정적으로 대조했다. 테스트나 서비스
실행, 운영 DB 조회는 하지 않았다.

- 저장 table은 Core `V5__trading_normalization_publication.sql`이며 Core와 Go의 발행 SQL이 같은 column을 채운다.
- 고정 terms의 항목은 `instrumentId`, `venueSymbol`, `settlementAsset`, `quantityStep`, `priceTick`,
  `contractMultiplier`, `settlementPrecision`, `instrumentTermsVersion`이다.
- Core의 controller에는 두 공개 조회가 없고 Go에도 route가 없다.
