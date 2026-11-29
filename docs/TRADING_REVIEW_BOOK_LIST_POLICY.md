# Book 목록 HTTP·위임 정책

상태: **ADR-088 채택(2026-11-29), Book 목록 GET 하나 한정**. 사용자가 네 권고안 논의 후 다음 작업 진행을 요청해 BL-P01~04를 확정했다.
[ADR-083 metadata 정책](TRADING_REVIEW_BOOK_METADATA_POLICY.md)은 이미 채택된 범위다. ADR-086/087의 단건·Account 목록 권한을 확대하지 않는다.
[wire/consumer 상세](TRADING_REVIEW_BOOK_LIST_WIRE_CONTRACT.md)에 public/internal OpenAPI·정확 scope·오류·decoder 한도를 반영했다.
정책/schema 채택과 issuer/authority·HTTP·Main·실제 수용/운영 활성화는 별개다. 문서 merge·정적 CI를 runtime 활성화나 E2E 완료로 해석하지 않는다.

## 범위와 기존 사실

| 구분 | 현재 사실 | 이번 채택의 경계 |
|---|---|---|
| metadata 의미 | ADR-083의 ACTIVE/ARCHIVED parent×Book 허용·동일 owner/관계·삭제 우선권 | 유지. 생성/replay·grant·결과 조회 권한으로 확대하지 않음 |
| Go 내부 조회 | ListBooks Query/Result·Tx-bound Reader·parent/items/count 단일 statement·격리 PostgreSQL 검증 있음 | 새 HTTP/auth 수용 증거가 아님 |
| Core public | `GET /trading-accounts/{tradingAccountId}/books`, 기존 page envelope·9필드 DTO | Spring 입력 수용·ACTIVE child 필터·별도 parent/items/count와 목표 의미의 차이를 명시 |
| 내부 초안 | 넓은 Account/Book YAML에는 `listOwnerTradingBooks`와 read scope 후보가 있음 | 미채택. 새 Book 목록을 단건 read나 Account 목록 권한에 연결하지 않음 |
| 증거 재사용 | Account 목록 Main16개·snapshot8개는 별도 실행 | 설계 선례만 재사용. Book 목록 실행 성공으로 기록하지 않음 |

## BL-P01: 목록 전용 권한

기존 `refinvest:trading-review:owner-query:v1` audience를 유지하고 **`trading-review:owner:books:list` 단일 scope**와
caller의 **`listOwnerTradingBooks` 별도 operation 허용**으로 분리한다. schema의 scope 목록은 반영했으며 실제 caller state/issuer/authority 지원·운영 등록은 후속이다.
권한 미지정/명시 거절은 deny이며 단건 read·Account 목록 허용을 상속하지 않는다. 공백 목록/배열/wildcard도 허용하지 않는다.

public 위 경로를 유지하고 내부 경로는 `GET /internal/trading-review/v1/accounts/{accountId}/books`로 둔다.
새 audience·token claim·브라우저 identity header·계산 권한은 추가하지 않는다. 기존 9개 claim/RS256·typ/issuer/actor·TTL60초/leeway5초·JWT4096bytes 규칙을 선택 적용한다.
Core 인증 principal에서만 sub를 발급하고 Go는 매 요청 현재 Member/caller/kid/jti authority를 확인한다. allow cache는 두지 않는다.
Core authority는 새 scope/operation을 별도 판정하고 reply binding을 그대로 검증해야 한다. 그 뒤 Go가 path parent·owner·삭제 Guard를 판정한다.
현재 authority와 resource snapshot 사이의 선형화 한계는 ADR-086과 같으며, Member 철회와 resource SQL의 전역 단일 Tx를 주장하지 않는다.

## BL-P02: 입력과 parent 판정

- page 미지정0·size 미지정20, page0~2,147,483,647·size1~100으로 확정한다. Go in-process int64 page 계약은 유지한다.
- page/size 두 query만 허용하고 각 값은 한 번 strict UTF-8 decode한 canonical ASCII decimal이다. 빈/중복/unknown·부호/공백/선행0·잘못된 percent/UTF-8·범위 초과는400이다. 정상 encoded ASCII/key 순서는 허용한다.
- path Account ID는 canonical positive decimal int64 문자열로 확정한다. Core는 raw 검증을 Spring 숫자 변환 전에 수행하고 Go에 정규 path/query를 재구성한다. alias/extra path·body·압축·trailer·암묵 HEAD는 허용하지 않는다.
- offset은 곱셈 전에 int64/Long으로 확장한다. 최대214,748,364,700이다. 큰 offset/count의 DB 비용은 별도 검증한다.
- ADR-083대로 parent absent/foreign는404, owned 삭제 상태/Account tombstone은410이다. 삭제 증거 없이 물리 부재만 있으면404이며 다른 owner/type tombstone으로410을 만들지 않는다.
- 허용 parent의 Book0개/범위 밖 page만200 `items: []`·실제 total이다. owned 삭제 Book은 items/total에서 함께 제외한다. Raw-only는 기존 metadata 가시성을 없애지 않는다.
- parent Guard·parent tombstone·child visibility·count/page는 같은 READ COMMITTED statement snapshot에서 판정한다. `created_at DESC, id DESC`를 유지한다. 삭제 commit 전 시작한 snapshot/전송을 소급 철회하거나 여러 page를 동결하지 않는다.

Core 기존 framework 입력을 좁히는 명시 호환성 변경이다. 단건/다른 public operation의 공통 pagination까지 바꾸지 않는다.

## BL-P03: 응답 projection·상한

기존 `items/page/size/total`을 유지한다. 항목은 **id·tradingAccountId·venue·productFamily·positionMode·settlementAsset·reviewTimezone·status·createdAt**의9필드로 확정한다.
현재 Core DTO와 Go GetBook DTO가 이9필드를 제공한다. 내부 `displayName`을 public 필드로 추가하지 않는다.
공유 TradingBook schema의 optional `latestRevisionId/latestAnalysisRunId`는 이 목록 profile에서 **미제공**한다.
조회하지 않은 pointer를 null/빈 ID로 만들거나 결과 접근/동적 join을 추가하지 않는다. 후속 operation 전용 item schema로 이 경계를 고정하며 공유 단건 schema를 축소하지 않는다.

ID는 canonical positive decimal int64 문자열, parent ID는 요청 path와 일치해야 한다. total은0~9,223,372,036,854,775,807의 JSON integer다.
Go/Core는 float64/Double을 경유하지 않는다. null/누락/중복/unknown 필드·잘못된 enum/UTF-8/시각·items 수/total/page/size·중복 ID/정렬·parent 불일치는 실패 처리한다.
legacy metadata를 새 생성 validation으로 조용히 탈락시키지 않으며 무결성 오류는503 계열이다.

**항목 encoded JSON16 KiB, 전체2 MiB**로 확정한다. 기존 GetBook16 KiB×최대100개+envelope를 수용하는 산술 근거다.
Book9필드 decoder는 별도 계산을 거쳐 depth3·token4096·array100·문자열 최대16384 code points로 상세화했다. 단건/다른 operation의 공통 decoder를 변경하지 않는다. token 계산/적용 의미는 wire 문서를 따른다.
Go는 값/항목/전체를 제한하고 성공 header 전 조립을 완료한다. Core는 선언 길이와 streaming 실제 길이를 각각 제한하고 초과 body subscription을 취소한다.
전체 heap·대량 count/offset·동시성/성능·운영 SLO를 이 byte 상한으로 입증하지 않는다.

실제 Web 목록 consumer는 후속 inventory가 필요하다. Account 목록 조사에서 관련 UI가 없고 일반 `Response.json()`의 int64 정밀도 한계를 확인했지만 Book UI 검증은 아니다.
향후 decoder·boundary type·page 계산/표시/직렬화·브라우저 테스트를 확보하며 total을 임의 string으로 바꾸거나 JS safe integer로 자르지 않는다.

## BL-P04: 오류·수명·전환

새 code 없이 기존 code/message/traceId/retryable envelope와 안전 message·모든 응답 no-store를 선택 적용한다.

| Go status/code | Core public | retryable |
|---|---|---|
| 400 INVALID_REQUEST | 동일 | false |
| 404 RESOURCE_NOT_FOUND | 동일 | false |
| 410 RESOURCE_DELETED | 동일 | false |
| 401 SERVICE_AUTHENTICATION_FAILED / USER_DELEGATION_INVALID·403 CALLER_NOT_ALLOWED | 502 UPSTREAM_SERVICE_ERROR | false |
| 403 MEMBER_ACCESS_DENIED | 동일 | false |
| 503 AUTHORITY_UNAVAILABLE / OWNER_QUERY_UNAVAILABLE | 동일 | true |
| 504 REQUEST_DEADLINE_EXCEEDED | 동일 | true |
| malformed/unknown/oversized upstream | 502 UPSTREAM_SERVICE_ERROR | false |

Account 목록의404/410 거절은 그 operation 전용이다. Book 목록은 parent 오류가 있으므로 같은 금지를 상속하지 않는다.
Core 자체 admission/drain은503, 전체 budget 만료는504다. 브라우저 로그인401/CSRF는 기존 Core 규칙을 유지한다.
서비스/위임 오류를 사용자 로그인401로 노출하거나 임의 upstream 상태/본문을 그대로 반환하지 않는다.

검증한 traceparent의 child를 Core→Go→authority로 전달하며 baggage/raw token/사용자 정보를 전달하지 않는다.
요청 전체(body decode 포함) deadline·bounded in-flight·취소 전파·정상/강제 drain은 기존 명시 runtime 원칙을 따른다.
브라우저 취소는 진행 조회/HTTP/SQL의 취소다. 이 GET은 Run/receipt/job/ACK/업무 멱등 row나 장기 작업 취소를 만들지 않는다.
외부 authority I/O는 resource DB Tx 밖이며 Core outbound 대기 중 DB Tx/lock·authority slot을 보유하지 않는다.
독립 opt-in·기본 비활성·준비 실패 시 미공개로 확정한다. metadata/Account 목록 flag로 Book 목록을 켜지 않는다.
선택된 proxy 실패는 legacy DB fallback하지 않는다. 미선택 legacy 경로와 rollback·Core TR writer 중단/Go 인계는 별도 운영 gate다.

## 고정 source와 실제 증거

| source | 확인한 경계 |
|---|---|
| [Context public OpenAPI](https://github.com/refinvest-dev/context/blob/41d68dc735e3912932f56f098dd3dbad48034181/openapi/core-api.yaml) | 기존 listTradingBooks·공유 Book/Page. 아래 source는 반영 전 기준. 현재 상세는 wire 문서를 따름 |
| [Go Query](https://github.com/refinvest-dev/trading-review-api/blob/fc836c7ee9bbdb6e60f362a4597d03db5ed0f7e8/internal/modules/tradingrecord/contract/ownerquery/list_books.go)·[Reader](https://github.com/refinvest-dev/trading-review-api/blob/fc836c7ee9bbdb6e60f362a4597d03db5ed0f7e8/internal/modules/tradingrecord/internal/adapter/outbound/postgres/ownerquery/list_books.go) | in-process/단일 statement 구현, HTTP/auth 미연결 |
| [Go GetBook DTO](https://github.com/refinvest-dev/trading-review-api/blob/fc836c7ee9bbdb6e60f362a4597d03db5ed0f7e8/internal/modules/tradingrecord/internal/adapter/inbound/http/ownerquery/response.go) |9필드·16 KiB 선례, Book 목록 응답 수용 증거는 아님 |
| [Core Controller](https://github.com/refinvest-dev/core-api/blob/674b82e66087719f57f45d76a264cfd7b3e9eb1c/tradingreview/adapter/web/src/main/kotlin/com/refinvest/core/tradingreview/adapter/web/book/TradingAccountBookController.kt)·[Service](https://github.com/refinvest-dev/core-api/blob/674b82e66087719f57f45d76a264cfd7b3e9eb1c/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/book/list/ListTradingBooksService.kt)·[DTO](https://github.com/refinvest-dev/core-api/blob/674b82e66087719f57f45d76a264cfd7b3e9eb1c/tradingreview/adapter/web/src/main/kotlin/com/refinvest/core/tradingreview/adapter/web/book/TradingBookResponse.kt) | legacy route/Int 입력·별도 parent read·9필드 응답 |
| [Account Main16개](https://github.com/refinvest-dev/integration/blob/a86ac04b28e64fa4b6c304642778b4c85a54ccc2/docs/account-list-service-e2e.md)·[snapshot8개](https://github.com/refinvest-dev/integration/blob/48f072e05b2d44f65a98ae0aa229fd0ddf321400/docs/account-list-snapshot-e2e.md) | 각각 별도 실행·실패 이력/제약 포함. Book 목록/운영 수용 아님 |

## 적용 순서와 미실행 수용 계획

1. **BL-P01~04는 이 문서로 확정됐다.** 과거 DRAFT·현재 runtime 미지원으로 재승인을 요구하지 않는다. ADR-083·기존 단건/Account 목록 정책도 유지한다.
2. [wire/consumer 상세](TRADING_REVIEW_BOOK_LIST_WIRE_CONTRACT.md)의 operation 전용 query/item/page/error·internal GET·authority scope와 정적 검사/전파 범위를 따른다. snapshot 적용과 실제 consumer 구현은 별도다.
3. Go profile/Handler→Core issuer/authority/proxy→독립 Main 조립 순으로 구현한 뒤 실제 E2E를 수행한다. 새 interface/registry를 문서 단계에서 미리 생성하지 않는다.

| 계획 ID | 필요한 assertion — 전부 미실행 |
|---|---|
| BL-A01 | 실제 Kotlin issuer→Go verifier→Core authority exact scope/operation/actor/binding; 단건·Account 목록·Book 목록 교차 거절·deny/revoke·allow cache 부재 |
| BL-A02 | public/internal path·page/size lexical/경계·int64 offset·body/HEAD·parent404/410 대 정상200[] |
| BL-A03 | parent×Book ACTIVE/ARCHIVED·foreign·삭제 상태/tombstone/실제 parent proof·raw-only·관계/무결성 |
| BL-A04 | parent/child/count/page 같은 snapshot, insert/삭제 commit 경합·안정 정렬·삭제 뒤 새 요청 차단; 실제 삭제 Use Case/전체 writer와 fixture SQL 증거 분리 |
| BL-A05 | 최대100항목·9필드·ID/total 정밀도·pointer 미제공·16 KiB/2 MiB 및 stream/decode 오류·일관 오류/trace/no-store |
| BL-A06 | metadata-only/Account-only/Book-only/조합·선택 실패 fallback 부재·deadline/취소/body·정상/강제 drain·잔여 DB/slot/자원 부재 |
| BL-A07 | 실제 consumer inventory/브라우저 large total·legacy 차이/계약 sync·성능/부하·배포 key/Member·DB/ID/backup restore·단일 writer 운영 gate |

표는 canonical TR-ACC의 실행 완료를 추가하지 않는다. 문서·정적 검사·격리 SQL·실제 HTTP·운영 수용을 구분한다.
