# Book 목록 Core consumer 착수 검토

적용일:2026-11-29. [Context ADR-088 정본](https://github.com/refinvest-dev/context/blob/b507b163c22e445bb3c0160b87e3f50db3d4408d/docs/TRADING_REVIEW_BOOK_LIST_POLICY.md)은 채택됐고 [wire/consumer 상세](https://github.com/refinvest-dev/context/blob/b507b163c22e445bb3c0160b87e3f50db3d4408d/docs/TRADING_REVIEW_BOOK_LIST_WIRE_CONTRACT.md)는 정적으로 반영됐다. ADR-083 metadata 의미는 유지한다. 현재 [Core Book 목록 capability](BOOK_LIST_PROXY_VERIFICATION.md)의 issuer/current authority/proxy·선택적 Controller/명시 preparation은 격리 구현했다. [Book Boot/Main 연결](BOOK_LIST_RUNTIME_VERIFICATION.md)까지 구현했다. 전체 BL-A·운영 수용은 남아 있다.

## 현재 경로와 변경 후보

| 현재 source | 다음 검토/구현 경계 |
|---|---|
| [AccountBook Controller](../tradingreview/adapter/web/src/main/kotlin/com/refinvest/core/tradingreview/adapter/web/book/TradingAccountBookController.kt) | public GET은 명시 Book proxy가 주입되면 raw 입력을 검증하고 중계. Book이 미선택이면 기존 legacy ListTradingBooksUseCase를 사용한다. 같은 Controller의 POST 생성은 변경하지 않음 |
| [List service](../tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/book/list/ListTradingBooksService.kt) | owner/parent 후 별도 목록 조회. Go parent/items/count 동일 statement·ADR-083 archived child·tombstone과 차이 있음 |
| [BookResponse](../tradingreview/adapter/web/src/main/kotlin/com/refinvest/core/tradingreview/adapter/web/book/TradingBookResponse.kt) |9필드 유지 권고. displayName·조회하지 않은 latest pointer를 추가/가짜 null로 채우지 않음 |
| [Account 목록 capability](ACCOUNT_LIST_PROXY_VERIFICATION.md)·[Main 조립](ACCOUNT_LIST_RUNTIME_VERIFICATION.md) | 작은 capability·strict raw input/bounded decoder·독립 선택·공통 authority/drain의 선례. Book 전용 scope/operation·parent404/410은 별도 |

BL-P01~04와 public/internal/authority wire·operation 전용 schema/오류 registry는 확정/정적 반영됐다. snapshot 전파 뒤 [Core capability](BOOK_LIST_PROXY_VERIFICATION.md)를 격리 구현했고, Boot/Main 연결은 완료됐으며 전체 서비스 수용은 후속이다.
기존 audience에 Book 목록 전용 exact scope/별도 caller allow를 사용하며 단건 readAllowed·Account list allowed를 상속하지 않는다.
authority 현재 Member/caller/kid/jti snapshot과 reply binding·no positive cache는 유지한다. operation 미지정은 deny다.

public path와 page/size raw 검증은 Spring 변환 전 처리하고 verified Member만 위임한다.
Book 목록은 parent404/410을 허용하는 registry가 필요하다. Account 목록의404/410→502 규칙을 공통 코드로 무조건 올리지 않는다.
9필드 item·parent 일치·count/offset/정렬·ID string/total Long·16 KiB/2 MiB 상한를 검증한다. Book9필드100개2011 tokens를 독립 계산해 depth3/token4096·array100을 고정했다. Kotlin decoder/stream의 component 검증은 완료했으며 실제 Main 서비스/consumer 수용은 후속이다.
선택된 proxy 실패의 legacy fallback은 금지하며 미선택 legacy/rollback과 운영 writer 인계를 구분한다.
Core outbound 대기 중 DB Tx/lock·authority slot을 유지하지 않고 body/decode 포함 요청 deadline·client cancel·정상/강제 drain·no-store/trace를 보존한다.

## Account 목록의 최신 실제 증거

- [일반 Main16개](https://github.com/refinvest-dev/integration/blob/a86ac04b28e64fa4b6c304642778b4c85a54ccc2/docs/account-list-service-e2e.md)·[JSON](https://github.com/refinvest-dev/integration/blob/a86ac04b28e64fa4b6c304642778b4c85a54ccc2/evidence/account-list-service/2026-11-29-main.json): production Core→Go→Core primary authority→Go PG, 실제 JWT/CSRF·독립 선택·철회·오류·body/취소/drain.
- [snapshot8개](https://github.com/refinvest-dev/integration/blob/48f072e05b2d44f65a98ae0aa229fd0ddf321400/docs/account-list-snapshot-e2e.md)·[JSON](https://github.com/refinvest-dev/integration/blob/48f072e05b2d44f65a98ae0aa229fd0ddf321400/evidence/account-list-service/2026-11-29-snapshot.json): fixture SQL gate/직접 writer로 insert/삭제 commit 전후 snapshot·Member 거절/재허용. 실제 삭제 Use Case/전체 writer 검증은 아님.

각각 별도 실행이며 성공 건수를 합산하지 않는다. source/실패 이력·cleanup은 고정 기록을 따른다.
일반 ConnectionError와 snapshot 재허용502의 원인은 미확정이다. 이전 실패를 최종 성공으로 지우거나 네트워크 수정을 주장하지 않는다.
Web snapshot sync·native JS precision probe는 실제 UI 수용이 아니다. 전체 AL-A·fleet/성능·실제 key/회원·DB/ID/backup restore·단일 writer 운영 인계는 남아 있다.

Book 목록 구현 뒤 Context BL-A01~07의 실제 ingress·parent/child archive·404/410/빈 목록·snapshot 경합·취소/drain을 별도 실행한다.
Account 목록 증거로 Book 목록 성공·업무 구현 전환·운영 활성화를 선언하지 않는다.
