# Account 목록 Boot/Main 조립·검증

> 현재 후속 상태(2026-11-29): [일반 Main16개·snapshot8개 후속 증거](BOOK_LIST_HTTP_REVIEW.md#account-목록의-최신-실제-증거)는 별도 수용했다. 실제 Web UI·전체 AL-A·fleet/성능·운영 인계는 남아 있다. 아래는 당시 component 검증 기록이다.

기준일:2026-11-28. Context ADR-087과 [기존 목록 capability](ACCOUNT_LIST_PROXY_VERIFICATION.md)를 일반 Boot의 명시 선택/수명에 연결한다.
새 wire/JWT·DB DDL·브라우저 인증 규칙은 추가하지 않는다. 기존 metadata-only 설정과 기본 legacy 목록 동작은 보존한다.

## 설정과 고정 snapshot

| 설정 | 의미 |
|---|---|
| `trading-review.owner-query-runtime.enabled=true` | 공통 authority/runtime owner 준비 |
| `trading-review.owner-query-proxy.enabled` | 기존 metadata 선택, 기본 false |
| `trading-review.account-list-proxy.enabled` | 새 목록 선택, 기본 false |
| `server.ssl.enabled=true` | opt-in 공통 runtime의 필수 TLS 조건 |
| `trading-review.owner-query-runtime.snapshot-file` | 기존 보호된 trust/client 파일 |
| `trading-review.owner-query-runtime.preparation-timeout` | 명시 ISO-8601 Duration, 0 초과60초 이하 |
| `trading-review.owner-query-runtime.drain-timeout` | 명시 ISO-8601 Duration, 0 초과60초 이하 |

공통 runtime은 metadata 또는 목록이 선택돼야 한다. 목록만 선택해도 Core authority/caller/controller/security chain은 하나로 준비한다.
목록 flag 없이 metadata를 켜도 목록은 활성화되지 않는다. 목록 flag가 true인데 공통 runtime이 없거나 잘못된 boolean/부분 설정이면 startup을 거절한다.
settings와 파일을 한 번 읽어 immutable snapshot을 공유한다. metadata issuer/client는 선택됐을 때만 만들고 list issuer/client도 같은 snapshot에서 준비한다.
미선택 metadata의 내부 denying stub은 Bean으로 노출하지 않는다. 선택되지 않은 목록 Bean·중복/잘못된 topology는 startup에서 거절한다.

## 요청과 종료 수명

[Runtime configuration](../app/src/main/kotlin/com/refinvest/core/config/ownerquery/OwnerQueryRuntimeConfiguration.kt)은 Controller에 raw proxy가 아닌 Runtime의 guarded proxy를 주입한다.
목록의 principal 위임 발급부터 async body 수신/검증 future 완료까지 공통 in-flight counter에 포함한다. 완료/예외는 counter를 한 번만 해제한다.
shutdown은 새 metadata/list 중단→진행 proxy 대기(기존 authority callback 허용)→authority 중단/대기→각 client 종료 순서다.
모든 client에 단일 남은 shutdown 예산을 분배한다. 종료 예산 소진은 정상 drain 완료로 처리하지 않는다. primary DataSource는 빌려 쓰며 닫지 않는다.
Core는 선택된 transport별 maxInFlight를 유지하므로 둘 다 선택하면 합계 최대2N이다. Go의 단일 Gate window와 같은 하나의 Core semaphore로 설명하지 않는다.
논리적인 요청/body/decode deadline과 public container serialization/물리 wire 종료 SLO는 구분한다.

[목록 앞단 filter](../tradingreview/adapter/web/src/main/kotlin/com/refinvest/core/tradingreview/adapter/web/ownerquery/AccountListProxyHeadersFilter.kt)는 선택된 public GET/HEAD의 no-store를 security chain 전에 붙인다.
기존 browser HS256/JWT·CSRF 규칙을 유지한다. proxy 실패 시 legacy DB fallback은 없다. flag를 끄면 기존 legacy 목록이 다시 선택되므로 운영 rollback 완료를 의미하지 않는다.

## 실제 검사

- 대상 App 테스트95개 통과, 실패/오류/skip0. Boot 목록 전용/동시 선택·부분/중복 거절·파일 교체 후 고정 snapshot·401/no-store·POST CSRF403·공통 authority chain과 drain/forced/예외를 포함한다.
- App/Web 전체 회귀·bootJar·모듈 경계 결과는 완료 후 아래 기록을 확정한다. Linux 정확 PR head CI는 PR에 연결한다.
- MockMvc와 실제 proxy/client component 검증이다. 이번 Boot 테스트가 실제 Go binary와 통신한 것은 아니다.
- 환경/사용자 파일20개와 다른 저장소 변경을 보존했다.

## 다음 수용 경계

이번 검사는 각 저장소의 Boot/Main 조립과 component 경로다. 실제 일반 Core Main→Go Main→Core authority→Go Guard/SQL의 목록 왕복은 실행하지 않았다.
Core #158/#159와 Go #133은 main에 병합된 상태를 확인했다. Web #49는 미병합이며, Web 포함 E2E 전 `verify-contract-sync.ps1 -IncludeWeb` 통과가 필요하다.
다음에는 integration에서 AL-A01~12의 실제 ingress·가시성/Member 차단·오류/trace·browser abort·slow body·정상/강제 drain을 검증한다.
기존 metadata 서비스 수용 숫자를 목록 성공에 합산하지 않는다. 실제 key/회원 허용·DB history/FK/ID·Core TR writer 중단·backup restore·fleet/부하·운영 인계는 별도다.
