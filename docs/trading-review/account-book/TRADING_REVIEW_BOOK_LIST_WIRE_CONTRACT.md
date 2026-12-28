# Book 목록 wire·consumer 계약

기준일:2026-11-29. [ADR-088/BL-P01~04](TRADING_REVIEW_BOOK_LIST_POLICY.md)는 채택됐다.
public operation 전용 schema·internal GET·authority 허용 scope·오류 예제를 정적으로 반영했다.
YAML의 runtime false는 새 Go 중계 활성화 미완료를 나타낸다. 기존 Core legacy route가 없다는 뜻이 아니다.

## 정본과 경계

| 경계 | 정본/대상 | 상태 |
|---|---|---|
| browser→Core | [core-api.yaml](../../../openapi/core-api.yaml) `GET /trading-accounts/{tradingAccountId}/books`·listTradingBooks | 기존 operation에 전용 입력/item/page/error 적용. POST와 공유 schema는 유지 |
| Core→Go | [Owner Query](../../../openapi/drafts/trading-review-owner-query.yaml) `GET /internal/trading-review/v1/accounts/{accountId}/books`·listOwnerTradingBooks | 기존 두 단건/Account 목록과 별도 profile·명시 caller operation |
| Go→Core authority | [Member Authority](../../../openapi/drafts/trading-review-member-authority.yaml)의 기존 POST | URL/request/9개 claim 유지, active reply scope enum에 정확한 세 단일 문자열 허용 |
| 넓은 CRUD DRAFT | [Account/Book](../../../openapi/drafts/trading-review-account-book.yaml)의 같은 GET | read scope 후보를 실행 근거로 사용하지 않음. 해당 GET은 Owner Query/ADR-088이 우선이며 x-superseded-by로 연결 |

새 scope는 `trading-review:owner:books:list`, 기존 audience는 `refinvest:trading-review:owner-query:v1`이다.
read/Account 목록/Book 목록 scope와 caller operation은 각각 독립이다. authority schema가 세 scope를 허용해도 token/route binding 비교를 생략하지 않는다.
단건 두 GET·Account 목록 response/query/schema·공유 TradingBook/TradingBookPage·기존 synthetic fixture·Compute 계약·ID/hash/key는 유지한다.

## raw 입력과 identity

public parent는 TradingBookListAccountIdParam, query는 TradingBookListPageParam/SizeParam을 사용한다. 공유 PageParam/SizeParam/TradingAccountId를 바꾸지 않는다.
path ID는 한 번 strict UTF-8 decode 후 `[1-9][0-9]{0,18}`과 실제 int64 상한을 모두 확인한다. encoded ASCII digits는 허용하지만 encoded slash·이중 encoding·선행0·부호·공백·overflow·alias/extra path는 거절한다.
page/size 미지정만0/20이며 page0~2147483647·size1~100이다. 빈/중복(decoded key 포함)/unknown·비정규 숫자·malformed percent/UTF-8는400이다.
Core는 Spring Long/Int 변환 전에 raw path/query를 검증하고 정규 표현으로 Go 요청을 구성한다. Go도 독립 검증한다.
offset은 int64/Long으로 먼저 확장하며 최대214748364700이다. body·transfer/content encoding·trailer·암묵 HEAD는 허용하지 않는다.
브라우저 인증 principal에서 위임한 sub만 owner의 근거로 사용한다. 검증되지 않은 owner/member header나 query를 추가하지 않는다.
Go의 검증 profile→현재 authority→resource Guard 순서와 정확 checkId/token hash/sub/actor/iss/aud/scope/jti/exp 비교를 유지한다. authority I/O는 resource Tx 밖이다.

## 성공 projection과 수치

TradingBookListPage는 정확히 items/page/size/total, TradingBookListItem은 정확히 다음9개다.
`id`, `tradingAccountId`, `venue`, `productFamily`, `positionMode`, `settlementAsset`, `reviewTimezone`, `status`, `createdAt`.
public/internal 모두 같은 projection이며 Core는 검증 후 명시 DTO로 중계한다. 내부 displayName·조회하지 않은 latest pointer를 추가하거나 null/빈 값으로 채우지 않는다.
legacy metadata에 새 생성 validation을 재적용해 조용히 제외하지 않는다. 현재 MVP enum·유효 UTF-8/control·필수 값·관계/수명 무결성을 검증한다.

두 ID는 canonical positive int64 string이고 item.tradingAccountId는 요청 parent와 일치한다. total은0~9223372036854775807의 JSON integer다.
Go/Core에서 float64/Double을 경유하지 않는다. raw numeric fraction/exponent/-0·overflow·중복/unknown/missing/null 필드는 거절한다.
page/size는 요청과 같고 item 수는 `min(size,max(0,total-page*size))`다. createdAt DESC/id DESC·중복 Book ID 금지·유효 UTC Z 시각을 검증한다.
parent·parent tombstone·동일 owner의 ACTIVE/ARCHIVED child·Book tombstone 제외·items/count는 같은 READ COMMITTED statement snapshot이다.
허용 parent의 빈/범위 밖만200·[]·실제 total이며 parent absent/foreign404·owned 삭제410과 구분한다. Raw-only는 metadata 접근을 전체 차단하지 않는다.
여러 page 요청의 일관 snapshot이나 이미 시작된 조회/응답의 소급 회수를 보장하지 않는다.

## byte·decoder 제한

| 항목 | 고정 상세 |
|---|---|
| 전체 실제 body |2,097,152 bytes 이하. 공백/escape를 포함한 실제 수신 bytes 기준 |
| encoded item |16,384 bytes 이하, 최대100개. 실제 encoder와 수신 검증에서 적용 |
| container depth |3: root object→items array→item object. scalar는 container depth를 늘리지 않음 |
| JSON token |4,096. object/array 시작·끝, field name, scalar 각각1개 |
| 문자열 |decoded 최대16,384 Unicode code points와 유효 UTF-8·field별 규칙·item/body byte 상한을 모두 적용. 고정 field/ID/enum은 자체 더 좁은 규칙 유지 |
| parser 정책 |중복/unknown/missing field·추가 JSON·비정상 숫자·압축/redirect/예상 밖 status/header 거절 |

Book9필드 항목 하나는 object 시작/끝2+field name9+scalar9=20 tokens다.100개2000+root/envelope/array11=**2011 tokens**로4096 이내다.
이 계산은 Account5필드 예산을 복사한 것이 아니다. 크기/escape·최대100개 유효 입력은 reference로 검사했으며 실제 Go/Core parser 적용과 bounded allocation은 구현 검증 대상이다.
string maxLength/code points·실제 UTF-8 bytes·JSON escaped bytes를 혼동하지 않는다. Go는 성공 header 전에 bounded 조립, Core는 선언/stream 길이를 따로 검사하고 거절 시 실제 body subscription을 취소한다.
전체 heap·동시성·large offset/count·SLO는 이 유한 상한만으로 입증되지 않는다.
strict unknown field는 이 service response profile의 검증 규칙이다. 향후 additive 변경도 decoder/schema의 배포 호환성 계획을 먼저 마련하며 전역 Web parser에 일괄 강제하지 않는다.

## 오류 registry와 요청 수명

| Go status/code | 고정 message | Core public | retryable |
|---|---|---|---|
|400 INVALID_REQUEST |Invalid request |동일 |false |
|404 RESOURCE_NOT_FOUND |Resource not found |동일 |false |
|410 RESOURCE_DELETED |Resource deleted |동일 |false |
|401 SERVICE_AUTHENTICATION_FAILED / USER_DELEGATION_INVALID |Internal authentication failed |502 UPSTREAM_SERVICE_ERROR / Upstream service error |false |
|403 CALLER_NOT_ALLOWED |Access denied |502 UPSTREAM_SERVICE_ERROR / Upstream service error |false |
|403 MEMBER_ACCESS_DENIED |Access denied |동일 |false |
|503 AUTHORITY_UNAVAILABLE / OWNER_QUERY_UNAVAILABLE |Service unavailable |동일 |true |
|504 REQUEST_DEADLINE_EXCEEDED |Request deadline exceeded |동일 |true |
|malformed/unknown/oversized upstream |원문 미전달 |502 UPSTREAM_SERVICE_ERROR / Upstream service error |false |

새 code를 추가하지 않고 code/message/traceId/retryable의 strict envelope·각 status별 예제를 schema에 고정했다. 내부401/403을 browser 로그인401로 중계하지 않는다.
Book의 parent404/410은 정상 업무 오류다. Account 목록의 예상 밖404/410→502 규칙을 Book에 공통 적용하지 않는다.
Core 자체 admission/drain은503 OWNER_QUERY_UNAVAILABLE, 전체 budget 만료는504다. browser 로그인401·CSRF는 기존 Core 경계이며 operation401은 기존 envelope를 유지한다.
성공/오류 모두 no-store, 검증 trace의 child만 Core→Go→authority에 전파하고 baggage/raw token/사용자 정보는 전달하지 않는다.
body/decode까지 요청 deadline·cancel·bounded in-flight·normal/forced drain에 포함한다. 논리 Future 완료와 물리 body/connection 종료는 별도 관측한다.
브라우저 취소는 이 조회의 HTTP/SQL 취소이며 장기 작업 취소·Run/receipt/job/ACK·업무 멱등 row를 만들지 않는다.
기본 비활성·독립 선택·준비 실패 시 미공개·선택된 proxy 실패의 legacy fallback 금지를 유지한다. 구체 설정/시간/동시성 수치는 구현/측정으로 정하며 운영 활성화 승인으로 해석하지 않는다.

## consumer와 실제 수용

| 소유자 | 후속 구현 | 수용 추적 |
|---|---|---|
| Go |Book exact profile/caller permission·authority binding·raw input→기존 ListBooks Query/Reader·bounded DTO·module 조립 |BL-A01~06·기존 단건/Account 목록 회귀 |
| Core auth |Book scope issuer와 현재 authority의 operation별 allow/deny/revoke·실제 scope reply |BL-A01·키/Member·기존 HS256/CSRF 회귀 |
| Core proxy/Main |raw input·strict9필드 decoder·parent404/410 registry·독립 선택·공통 수명 |BL-A02/05/06·body/slot/DB·fallback 부재 |
| Web/외부 client |실제 Book 목록 사용 inventory·9필드/optional pointer 미제공·오류/abort·큰 total의 lossless decode 또는 명시 미지원 |BL-A07. 일반 Response.json() 숫자 반올림을 성공으로 취급하지 않음 |
| integration |Context snapshot sync 후 실제 Core Main→Go→authority→PG·삭제/insert snapshot·취소/drain |BL-A01~07. 기존 Account16개/8개를 Book 결과로 합산하지 않음 |

구체 mutation/lexical/reference 검사는 [book_list_contract.py](../../../scripts/book_list_contract.py)를 기존 [Owner Query entrypoint](../../../scripts/verify-trading-review-owner-query-draft.py)에서 실행한다.
기존 Account/단건 검사·authority synthetic fixture를 유지하고 세 scope의 schema-valid cross binding6개를 검사한다.
reference JSON 검사는 signed JWT·실제 raw ingress/Go·Kotlin encoder/parser·physical stream·DB snapshot·브라우저 검증이 아니다.
새 Book BL-A는 전부 미실행이다. 실제 운영 key/회원·DB history/ID/FK·단일 writer/backup restore·부하/운영 gate는 별도다.
전파는 Context→Core OpenAPI/docs·Web public snapshot이며 integration read-only plan으로 확인한다. snapshot apply/자동 PR merge는 이 작업에 포함하지 않는다.
E2E 전 verify-contract-sync.ps1, Web 포함이면 -IncludeWeb을 수행한다. 현재 정적 검사를 계약 sync/E2E 성공으로 확대하지 않는다.
