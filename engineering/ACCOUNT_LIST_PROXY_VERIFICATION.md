# Account 목록 Core capability 구현·검증

> 현재 후속 상태(2026-11-29): [일반 Main16개·snapshot8개 후속 증거](BOOK_LIST_HTTP_REVIEW.md#account-목록의-최신-실제-증거)는 별도 수용했다. 실제 Web UI·전체 AL-A·fleet/성능·운영 인계는 남아 있다. 아래는 당시 component 검증 기록이다.

기준일:2026-11-28. Context [ADR-087 wire 계약](https://github.com/refinvest-dev/context/blob/41d68dc735e3912932f56f098dd3dbad48034181/docs/TRADING_REVIEW_ACCOUNT_LIST_WIRE_CONTRACT.md)을 구현한다.
기준은 Core 계약 snapshot PR #158의 `3825593ddd251194d13ef88942c811ec747d3bc5`이며,
[Go #133 구현](https://github.com/refinvest-dev/trading-review-api/blob/76fa54293c14fc54ab1bd2913646263bbe9d7001/engineering/ACCOUNT_LIST_HTTP_VERIFICATION.md)을 소비할 **명시 capability**다.
Core #158에 쌓은 PR로 작성하며 선행 계약이 병합된 뒤 main 대상으로 반영한다. snapshot/OpenAPI 정본을 이 구현에서 수정하지 않았다.
이 기록은 capability 단계다. 후속 [Boot/Main 선택·수명](ACCOUNT_LIST_RUNTIME_VERIFICATION.md)을 연결했으며 여러 서비스 E2E·운영 인계는 미완료다.

## 구현 경계

| 위치 | 변경 결과 |
|---|---|
| auth port/Application | 서버가 고정하는 METADATA/ACCOUNT_LIST profile과 별도 IssueAccountListDelegationUseCase. 기존 principal/time/jti 발급 흐름을 재사용하며 browser가 scope/owner를 고르지 않음 |
| auth security | signer는 payload의 지원 profile scope를 발급. authority verifier는 기존 audience 아래 정확한 두 단일 scope만 지원하고 실제 검증한 scope를 기존 receipt로 전달 |
| tradingreview port/Application | 작은 AccountListQuery/Result·취소 가능한 Call·Reader·Proxy Use Case. 위임 발급 시간을 포함한 전체 budget과 token 만료를 함께 제한. Domain/기존 목록 DB·새 Tx를 호출하지 않음 |
| reviewapi | 목록 client/strict decoder. 기존 metadata client의 네트워크/timeout/slot/취소/close를 generic private transport로 추출해 두 실제 소비자가 재사용. 단건16KiB와 목록2MiB는 호출별 제한 |
| web | 목록 capability가 주입되면 raw query를 검사한 뒤 typed paging을 재구성하고 명시 public page/item DTO·안전한 오류를 반환. 실패 시 legacy로 fallback하지 않음 |
| app | 보호된 기존 snapshot/유한 preparation budget을 쓰는 AccountListPreparation. 명시 호출만 가능하며 Bean/환경/Boot 설정을 자동 생성하지 않음. close 뒤 새 요청은 principal/issuer 전에 거절 |

기존 JWT9개 claim·RS256/typ·TTL60/leeway5·kid/issuer/actor·authority URL/request·DB schema/control 원칙은 유지한다.
Go의 ListAccountsAllowed가 최종 목록 caller 허용이며 ReadAllowed를 상속하지 않는다. Core의 기존 authority caller/Member/key/jti state는 같은 primary snapshot을 유지한다.
공개 enum/Expected struct 자체를 인증 증명으로 사용하지 않는다. HTTP authority는 실제 verifier를 먼저 거친다.

공통 transport는 고정 HTTPS origin·CA/hostname/TLS·credential 재구성·환경 proxy/redirect/cookie 금지·실제 Tx 안 network 거절을 유지한다.
deadline은 body와 decode까지 포함하고, header 거절은 subscription을 직접 취소한다. cancel/close에서 network future·timer·논리 slot을 정리한다.
구현의 논리 slot을 물리 socket/thread/메모리 SLO 수용으로 해석하지 않는다.

## 입력·응답 제한

- 목록 proxy 선택 시 Spring의 Int/default 변환 전에 raw page/size를 한 번 strict UTF-8 decode한다. decoded key 중복·unknown·empty·비정규 decimal·malformed percent/UTF-8을 거절한다.
  page는0~Int.MAX_VALUE, size1~100이며 미지정만0/20이다. ASCII hex만 percent encoding으로 인정한다.
  body/encoding/trailer/path alias·HEAD를 거절하고 URI256/header16KiB의 bounded semantic 입력을 검사한다.
- 기존 metadata proxy만 준비되거나 목록 capability가 없으면 legacy 목록을 유지한다. legacy first-value/빈 값 default와 Spring NumberUtils의 숫자 변환을 보존한다.
  전환 중 목록 method는 raw Servlet 진입점과 기존 typed legacy helper를 분리한다. 기존 두 metadata flag가 새 목록을 선택하지 않는다.
- Go 요청은 `/internal/trading-review/v1/accounts?page=<정규 Int>&size=<정규 Int>`로 재구성하며 owner/외부 위임/역할 header를 복사하지 않는다.
- 응답은 실제 선언·stream2,097,152 bytes, item 원문16,384 bytes·최대100개다. byte-backed parser offset으로 item 안의 공백/escape까지 측정한다.
  JSON depth3·token4096·문자열16KiB·field name64를 고정하고 실제100개 페이지로 검사한다. UTF-8·duplicate/unknown/missing field·raw integer overflow/float/exponent·ID/total·echo/count·안정 정렬/UTC·metadata를 검증한다.
  모델 재직렬화 크기를 실제 수신 byte 한계 대신 사용하지 않는다.
- ID string과 total Long은 Double을 거치지 않는다. public page DTO는 items/page/size/total만 반환한다. Browser의 lossless 처리 지원은 별도 consumer gate다.
- 내부401/caller403·예상하지 않은404/410/잘못된 응답은 public502, Member403·authority/owner503·deadline504는 registry를 따른다.
  목록 error의 code/message/retryable·trace를 정확히 검사하며 raw message/challenge를 중계하지 않는다. Controller 성공/오류에는 no-store를 적용한다.

## 실제 실행

| 실행 | 실제 결과 |
|---|---|
| 대상 auth/Application/reviewapi/web |142개 통과, 실패/skip0. 신규 scope·query/decoder·TLS cap/취소와 단건 회귀 포함 |
| App/모듈 경계·실제 authority PostgreSQL |108개 통과, 실패/skip0. 목록 scope의 실제 서명/receipt와 Member/caller/kid/jti 차단, snapshot 준비/수명 포함 |
| 전체 `cleanTest test verifyAggregateModuleBoundaries :app:bootJar` |726개 중725개 통과·실패1·skip0. 변경하지 않은 ComputeHttpTimeoutTest의 server 생성에서 Windows `Bad address: listen` 실패. 모듈 경계와 bootJar task는 수행 완료 |
| 기존 실패/추가 legacy 선택 회귀 한정 재실행 |11개 assertion 실패/skip0. Gradle task 자체는 test process의 `Bad address: listen`으로 실패해 전체 성공으로 처리하지 않음 |
| 계약/문서 snapshot |Web 제외 integration 계약 sync 통과. Core Context 문서는 경로를 명시해75개 일치. PowerShell 기본 parameter 경로 오류의 첫 실패도 로컬 기록에 보존 |
| Web 포함 계약 sync |Web의 Core API snapshot 불일치로 실패. Web #49 미병합 상태이며 E2E는 실행하지 않음 |

Java25·기존 Gradle wrapper와 loopback integration 전용 DB를 사용했다. JVM IPv4 선호는 이번 검증 process에만 적용했다.
local helper의 최초 전체 report 수집은 기존 fixture junction을 따라가 실패했으며 tracked module의 정확한 report 경로로726개 결과를 다시 수집했다.
이 수집 오류와 실제 Compute 테스트 실패를 구분한다. 전체 회귀의 최종 판정은 PR의 정확 head Linux CI·PostgreSQL report gate로 확인한다.
환경/사용자 파일20개 hash·다른5개 저장소 branch/HEAD/수정 상태, 변경 범위·공백·문서 링크/anchor·고정 source를 검사한다.

실제 primary authority 검증은 고유 schema의 `refinvest_integration`에서 기존 candidate DDL/control을 사용했다.
목록 RSA token→production verifier/Application→실제 PostgreSQL 현재 상태→MockMvc authority receipt를 검사한다.
별도 preparation 검증은 실제 TLS Go **protocol fixture**로 서명된 목록 요청을 전송하며, fixture에서 Core verifier로 서명/실제 scope를 재검증한다.
이는 실제 Go binary/Go Guard DB에 연결한 Core↔Go 서비스 수용이 아니다.

## AL-A 적용과 남은 수용

| 범위 | 이번 증거 | 남은 경로 |
|---|---|---|
| AL-A01~04 | 실제 Kotlin 목록 issuer·정확한 두 scope/거절 mutation·Member/caller/kid/jti primary 차단 후 inactive/receipt, 기존 metadata/browser 회귀 | 같은 목록 token의 실제 Go verifier/authority 왕복·fleet/긴급 철회 |
| AL-A05 | strict raw query·decoded alias/중복·숫자/encoding 경계와 canonical Go query 재구성·Controller400 | 실제 public ingress/container와 Go HTTP의 동일 입력 matrix |
| AL-A08/09 | 큰 ID/Long.MAX_VALUE total·엄격한 JSON/관계·원문 item16KiB·본문2MiB 경계·100개 페이지·declared/stream cap+1·header의 실제 peer 취소/slot 재사용 | 실제 Go 최대 페이지와 browser lossless consumer·운영 heap/물리 연결 SLO |
| AL-A10/11 | body 대기 cancel/timeout·logical admission·close·legacy fallback 금지·MockMvc DTO/안전 오류·기존 metadata 물리 취소 회귀 | 목록 Main의 실제 browser abort/security/CSRF/no-store 앞단·정상/강제 drain/fleet |
| AL-A06/07/12 | 기존 Go #133의 가시성/SQL component 증거와 이 Core capability 연결 준비 | 실제 Main 목록 선택·Go Guard/SQL과 같은 서비스 실행·전체 writer/삭제 경합·정리/운영 수용 |

AL-A 전체를 완료 처리하지 않는다. 일반 Main의 metadata flag·readiness·authority 준비가 목록 활성화의 근거가 아니다.
새 목록 proxy는 Application/Controller가 명시 capability를 받을 때만 선택된다. 후속 [Boot 검증](ACCOUNT_LIST_RUNTIME_VERIFICATION.md)에서 설정/중복 구성/앞단 헤더와 process 소유 drain을 연결했다.
운영 key/회원 허용·DB history/ID·Core TR writer 중단·backup restore·부하와 배포/rollback은 기존 NO_GO gate를 유지한다.

## 다음 순서

1. Core #158/#159·Go #133의 main 병합을 확인했다. Web #49는 미병합이며 Context 문서/OpenAPI sync를 재확인한다.
2. [Core/Go 목록 Boot/Main 선택·수명](ACCOUNT_LIST_RUNTIME_VERIFICATION.md)은 연결했다. 실제 서비스 실행과 구분한다.
3. integration `verify-contract-sync.ps1 -IncludeWeb` 통과 뒤 실제 목록 서비스 AL-A01~12를 검증한다. 기존 metadata 수용 숫자를 새 목록 성공에 합산하지 않는다.
