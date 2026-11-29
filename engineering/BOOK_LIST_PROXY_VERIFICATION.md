# Book 목록 Core capability 구현·검증

기준일:2026-11-29. Context [ADR-088 정책](https://github.com/refinvest-dev/context/blob/02752398ec14de3b57daacf973c03dd392335d90/docs/TRADING_REVIEW_BOOK_LIST_POLICY.md)과
[wire/consumer 계약](https://github.com/refinvest-dev/context/blob/02752398ec14de3b57daacf973c03dd392335d90/docs/TRADING_REVIEW_BOOK_LIST_WIRE_CONTRACT.md)을 구현한다.
Core 기준 main은 `206dd35659d59963c87c43ec569bfe628707b92e`이며,
[Go #137의 구현](https://github.com/refinvest-dev/trading-review-api/blob/6be6f8aa89fcfd5c9743851556c10a35c0f09315/engineering/BOOK_LIST_HTTP_VERIFICATION.md)은 병합·PR head CI 성공을 확인했다.
이번 범위는 명시 capability·선택적 Controller까지다. Book 목록 Boot flag/Bean·일반 Main 연결은 추가하지 않았다.

## 구현 경계

| 위치 | 결과 |
|---|---|
| auth port/Application | BOOK_LIST exact scope와 IssueBookListDelegationUseCase. 인증 principal/time/jti 발급을 재사용하고 호출자가 scope/subject를 고르지 않음 |
| auth security/authority | 기존 audience·9 claim·RS256·TTL60/leeway5 그대로 세 profile을 검증. Book scope의 primary caller operation 허용을 별도로 확인하고 실제 scope를 receipt에 포함 |
| tradingreview port/Application | BookListQuery/Result·취소 가능한 Call·Reader·Proxy. 원 parent Long과 typed paging을 보존하며 서명 시간/토큰 만료를 전체 budget에서 차감. legacy business/DB/Tx 호출 없음 |
| reviewapi | BookListHttpClient/ResponseDecoder. 기존 공통 transport의 TLS·service credential·body deadline·slot·취소/close를 재사용하고 Book9필드/parent404·410을 독립 검증 |
| web | 선택적 proxy가 있으면 raw URI/query를 먼저 검사하고 명시 page/item DTO로 응답. 실패 시 legacy fallback 금지. 미선택 시 기존 parent/first-value/default 변환 유지 |
| app | BookListPreparation만 명시 호출 가능. 기존 보호 snapshot을 읽고 Book 전용 issuer/client/proxy와 cleanup을 소유. close 뒤 principal/서명 전에 새 요청 거절 |

DTO와 Call은 inbound proxy와 outbound Reader가 실제 공유하므로 `port/common/ownerquery` 소유로 한정했다.
아키텍처 검사의 exact allowlist에 두 파일만 추가했으며 방향/Domain 노출 검사를 완화하지 않았다.
일반 Main이 이 capability를 Bean으로 등록하거나 Book route를 선택하지 않으므로 기존 서버의 새 목록 활성화는 발생하지 않는다.

## 현재 operation 권한과 저장 준비

기존 Core authority caller는 공통 ingress/authority/enabled만 가지고 있었다. Book enum을 추가하는 것만으로는
현재 상태에서 Book operation 허용·회수를 분리할 수 없으므로 caller의 `book_list_allowed`를 기본 FALSE로 추가했다.
Go caller의 독립 ListBooksAllowed 검사도 유지한다. Core의 current authority와 Go의 route 허용 중 하나가 다른 것을 대체하지 않는다.

- [fresh candidate SQL](../auth/adapter/persistence/src/main/resources/sql/member-authority-candidate.sql)은 기존 caller 컬럼 뒤에 기본 거부 필드를 선언한다.
  기존 schema에는 별도 [upgrade candidate](../auth/adapter/persistence/src/main/resources/sql/member-authority-book-list-candidate.sql)를 명시 적용해야 한다.
  둘은 대안이며 fresh 생성 뒤 upgrade를 다시 적용하지 않는다. Flyway/startup 자동 DDL·운영 적용·기존 caller 자동 허용/backfill은 없다.
- [작은 control Port](../auth/port/src/main/kotlin/com/refinvest/core/auth/port/outbound/authority/BookListAuthorityControlStore.kt)는
  기존 primary control adapter가 구현한다. 호출자가 권한/감사를 책임지고 실제 primary write Tx 안에서 caller revision CAS로 허용·회수한다.
  stale revision/rollback은 반영되지 않는다. 전체 caller enabled 변경은 이 operation flag를 덮어쓰지 않는다. 새 관리 HTTP endpoint는 없다.
- [현재 상태 Reader](../auth/adapter/persistence/src/main/kotlin/com/refinvest/core/auth/adapter/out/persistence/JdbcMemberAuthorityReader.kt)는
  Book profile에만 새 컬럼 조건을 사용한다. Member/caller/Go caller/kid/jti/시간을 같은 READ COMMITTED statement에서 확인하며 positive cache는 없다.
  FALSE는 inactive, 컬럼 없는 구 schema는 Book authority unavailable로 닫힌다. 기존 metadata/Account profile은 원 SQL을 사용한다.
  기존 schema 검증에서 두 profile 유지·Book503·명시 upgrade 후 기본 deny/허용 전이를 실제 PostgreSQL로 확인했다.

운영 schema/history·DDL 배포/복구·제어 consumer/허용 감사·실제 회원 등록/키·TR 단일 writer 인계는 여전히 별도다.

## 입력·응답·수명

- raw parent는 Spring Long 변환 전에 한 번 strict UTF-8 decode하고 양수 canonical int64로 검증한다.
  encoded digit은 허용하지만 선행0/부호/overflow/잘못된 UTF-8/encoded slash/이중 decode를 허용하지 않는다.
  page0~Int.MAX_VALUE·size1~100·미지정0/20, decoded key 중복/unknown/empty/비정규 decimal은400이다.
- 내부 요청은 `/internal/trading-review/v1/accounts/{accountId}/books?page={page}&size={size}`로 재구성한다.
  principal만 서명하며 외부 identity/위임/역할 header를 복사하지 않는다. 기존 strict percent decoder만 재사용한다.
- item은 id/tradingAccountId/venue/productFamily/positionMode/settlementAsset/reviewTimezone/status/createdAt의9필드다.
  parent 일치·중복/정렬·UTC·enum·page/size echo·offset/count·ID string/total Long을 검증한다. displayName/latest pointer는 추가하지 않는다.
  기존 읽기 metadata를 신규 생성 정책으로 재해석하지 않는다.
- item 원문16,384 bytes·body2,097,152 bytes·최대100개, JSON depth3/token4096/name64/string16384를 제한한다.
  Book100개는2011 tokens이며 실제 큰 페이지/경계/원문 공백/escape로 검증했다. UTF-8/duplicate/unknown/missing/null/
  surrogate/추가 JSON/정수 overflow·float·exponent·`-0`은502다. Double을 경유하지 않는다.
- Book parent404/410과 Member403은 보존하고, 내부 인증/caller 거절·잘못된 응답은502로 정제한다.
  registry의 code/message/retryable/trace를 확인하고 성공·오류에 no-store를 적용한다. raw challenge/message는 노출하지 않는다.
- 외부 I/O는 DB Tx 밖에서 수행한다. body/decode 포함 deadline, header 거절 시 peer 취소, 논리 slot 반환,
  pending cancel/close와 닫힌 capability 거절을 검증한다. 물리 자원/메모리/서비스 종료 SLO 전체를 수용했다는 뜻은 아니다.

## 실제 검증과 실패 이력

| 실행 | 결과 |
|---|---|
| 최초 compile·모듈 경계 | 성공 |
| 계층별 대상 test |165개 통과·실패/skip0. 이후 보강은 최종 전체 회귀에 포함 |
| App 대상·실제 primary PostgreSQL |119개 중118개 통과·실패1. 신규 공통 DTO/Call의 boundary 등록 누락을 발견해 두 파일만 명시 등록 |
| 전체 회귀 첫 시작 | 테스트0개. Windows Gradle daemon의 `Bad address: listen`으로 기동 실패. 실패 기록 보존 |
| 전체 `cleanTest test verifyAggregateModuleBoundaries :app:bootJar` |724개 중718개 통과·실패6·skip0. boundary·bootJar 성공. 명시 SQL upgrade 포함 authority17개 통과. Windows listen5건·기존 Backtest DB 연결1건 실패이며 여러 test task도 listen 기동오류로 미완료 |
| 실패 경로/미기동 Application 한정 재실행 |184개·실패0·skip0, task exit 0. Compute/Backtest·Book peer 취소와 App authority/preparation/boundary를 포함 |
| 계약/문서 snapshot |`verify-contract-sync.ps1 -IncludeWeb` 통과. Core Context 문서78개 일치 |

Java25·기존 Gradle wrapper·loopback `refinvest_integration`의 고유 schema를 사용했다. DB 자격은 출력/커밋하지 않았다.
IPv4 선호는 검증 JVM에만 적용했고 전역 인증/환경 설정을 바꾸지 않았다. 환경/사용자 파일20개 hash를 보존했다.
정확 PR head Linux CI는 별도로 확인하며 문서/로컬 component 결과로 CI 성공을 추측하지 않는다.

[PostgresMemberAuthorityTest](../app/src/test/kotlin/com/refinvest/PostgresMemberAuthorityTest.kt)의4개 Book 시나리오는
default deny·primary Tx/CAS/rollback·commit 전후 operation revoke·구 schema/명시 upgrade·Member/caller/kid/jti 차단과 HTTP receipt를 확인했다.
[명시 preparation TLS test](../app/src/test/kotlin/com/refinvest/core/config/ownerquery/OwnerQueryPreparationTest.kt)는
실제 Kotlin issuer의 token을 Core verifier로 다시 검사하는 Go protocol fixture다. 실제 Go binary/Main/Guard DB 왕복은 아니다.

## 남은 수용과 다음 순서

BL-A01~07 전체를 닫지 않는다. 이번 증거는 Core issuer/current authority·raw parser/decoder·TLS transport·선택적 Controller의 component 범위다.
parent/child 가시성·실제 count/snapshot·삭제 경합은 Go component 증거와 구분하며 Core Book 응답 fixture로 증명하지 않는다.

1. 양쪽 Main에 Book 전용 opt-in·기본 OFF·독립 준비/선택·공통 authority와 수명/drain을 연결하고 조합/회귀를 검증한다.
2. integration 계약 sync 후 실제 Core Main→Go→Core authority→Go PG로 BL-A 입력/권한/parent404·410/빈 목록/보관/삭제를 검증한다.
3. snapshot 경합·취소/정상·강제 drain·실제 Web consumer/큰 total을 별도 수용한다.
4. 실제 key/Member·DB history/권한·전체 TR writer 중단·backup restore·운영 부하/배포는 [운영 NO_GO gate](OWNER_QUERY_ACTIVATION_READINESS.md)를 따른다.

기존 Account 목록16개/8개 성공이나 이번 CI를 Book Main/E2E·전체 BL-A·운영 활성화 성공으로 합산하지 않는다.
