# ImportSession 단건 조회 이관 정책

**ADR-092 채택.** 공개 `GET /trading-import-sessions/{importSessionId}` 하나에 적용한다.
[공개 OpenAPI](../../../openapi/core-api.yaml)·[내부 Import OpenAPI](../../../openapi/drafts/trading-review-import.yaml)·
[Member authority OpenAPI](../../../openapi/drafts/trading-review-member-authority.yaml)에 계약을 반영했다.
Go 내부 Query 이후의 HTTP/Main 조립·Core 중계·운영 활성화는 각각 실제 수용 결과로 확인한다.

## Core 위임과 현재 Member

- 내부 `GET /internal/trading-review/v1/import-sessions/{sessionId}`와 operationId
  `getOwnerTradingImportSession`을 사용한다. 요청은 canonical 양수 int64 십진 문자열의 Session ID 하나를 받는다.
  query와 body는 `400 REQUEST_INVALID`로 거절한다. 조회·위임에는 command key를 사용하지 않는다.
- Core는 현재 브라우저 인증을 유지하고 principal에서 Member ID를 얻는다. GET은 CSRF 토큰을 요구하지 않는다. 브라우저가 건넨 내부 인증,
  owner, delegation 및 baggage는 전달 경계에서 제외한다. 내부 호출에는 검증된 trace와 TLS, Go 전용 서비스
  credential과 별도 RS256 사용자 위임을 사용한다.
- 위임 audience는 `refinvest:trading-review:import:v1`, scope는 단건 전용
  `trading-review:import:session:read`를 사용한다. Go는 실제 method/route, audience/scope, 호출자를 operation에
  결속해 검사하며 생성과 포괄 read scope를 거절한다. Core authority는 별도 caller credential을 확인하고 원 위임의
  정확한 audience/scope를 단건 GET 권한에 매핑한다. 기존 authority 요청에 외부 operation 필드를 추가하지 않는다.
  `typ`, `sub`, `act.sub`, issuer/kid, JWT 4,096 bytes·TTL 60초·skew 5초는
  [ADR-091](TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md)과 같은 검증 규칙을 재사용한다.
- Go는 권위 RPC를 업무 DB Tx 밖에서 호출한다. 현재 Member·caller·issuer/kid/jti 상태와 응답의 checkId, token hash,
  subject/actor, 발급자, audience/scope, jti 및 시간 결속을 확인한다. Core authority wire/registry에 이 GET pair를
  명시적으로 등록한다. 요청과 결속이 검증된 `active=false`는 `403 MEMBER_ACCESS_DENIED`다. 미지원·불일치·권위
  장애는 `503 AUTHORITY_UNAVAILABLE`이며 어느 경우든 조회를 시작하지 않는다. 허용 결과는 매 요청의 검사 시점에 한하며 캐시하지 않는다.
  이후 DB 스냅샷에서 Record가 owner·Scope Guard를 확인한다. 두 시스템의 시점 차이 동안 Member가 철회될 수 있으며
  진행 중인 응답의 철회는 별도 정책이 필요하다. [ADR-086](../access/TRADING_REVIEW_OWNER_QUERY_AUTH_POLICY.md)의
  metadata read 모델과 같은 경계다. ADR-091의 생성 커밋/응답을 위한 Member SQL lock 권한은 생성 operation에 한정한다.
- Core와 Go는 유한한 요청 budget을 사용하며 권위 검사에는 남은 예산 내의 timeout을 적용한다.
  전체 요청 기한이 만료되면 `504 REQUEST_DEADLINE_EXCEEDED`를 사용한다. 요청 시간이 남아 있고 권위 검사만
  실패하면 `503 AUTHORITY_UNAVAILABLE`다. 브라우저 취소는 진행 중인 조회의 취소를 요청한다.
  이미 접수된 작업 상태는 조회와 독립적으로 유지한다.

## 소유권과 200 응답

Go에서 검증된 Member와 Session ID로 Book을 확인하고 한 스냅샷에서 Session, Account·Book 상태,
owner 범위의 tombstone, 아티팩트 metadata, 해당 Session이 발행한 Revision을 읽는다.
부재와 타인 소유는 동일한 `404`를, 소유한 Session의 삭제·tombstone과 현재 Core가 차단하는 비활성 상위
Account·Book은 `410`을 사용한다. Book metadata의 ARCHIVED 열람 범위와 ImportSession의 기존 접근 규칙은 독립적이다.
raw-only 삭제 후에는 보존 대상 metadata·발행 결과를 응답하고 삭제된 raw에 대한 접근 가능성은 false로 반환한다.

`200`은 기존 `TradingImportSession`이다. 다섯 상태와 nullable/revision 규칙을 유지하고 ACCEPTED는 그 Session의
실제 발행 Revision 및 검증된 quality가 필요하다. 저장 projection을 조립할 수 없으면 안전한 내부 오류로 처리한다.
보조 role 필드와 `canValidate`는 현재 응답 의미를 보존한다. [ADR-076 후보](drafts/TRADING_REVIEW_IMPORT_RESPONSE_DRAFT.md)의
TTL에 따른 `canValidate` 변경과 coverage 확대는 별도 검토 대상이다.
기존 Session의 공개 VersionSet·실패·결과를 현재 pin으로 바꾸거나 다른 Session의 발행 결과로 채우는 동작은 금지한다.

## 오류와 Core 중계

| 상태 | 공개 코드 |
|---|---|
| 400 | `REQUEST_INVALID` |
| 401 / 403 | `AUTHENTICATION_REQUIRED` / `MEMBER_ACCESS_DENIED` |
| 404 / 410 | `RESOURCE_NOT_FOUND` / `RESOURCE_DELETED` |
| 500 / 502 | `INTERNAL_ERROR` / `UPSTREAM_SERVICE_ERROR` |
| 503 / 504 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE` / `REQUEST_DEADLINE_EXCEEDED` |

Core는 status·media type·오류 코드/trace 또는 성공 DTO와 요청 Session ID 일치를 확인한 뒤 검증된 status와
본문 바이트를 보존한다. Go ingress의 내부 서비스·위임·caller 거절 및 사용할 수 없는 응답만 `502`로 변환한다.
공개 오류는 `code`, `message`, `traceId`, `retryable`을 사용한다. `retryable`은 502·503·504에서 true다.
공개·내부 응답과 Core 자체 인증 거절에도 `Cache-Control: no-store`를 적용한다.
Go GET과 Core proxy는 각각 기본 비활성으로 두고, 전환할 때 Go의 route와 권위 지원을 먼저 준비한다.
중계 활성 모드의 장애에서는 기존 Core 조회로 fallback하지 않는다.
전환 전 기존 데이터 재고·최대 DTO로 response cap과 시간 예산을 검증하며 큰 응답을 잘라 성공으로 보내지 않는다.

## 구현 및 수용 순서

1. 세 OpenAPI의 operation, scope-pair, 오류 선언을 함께 적용한다. Go의 격리 Query와 기존 생성 응답 projection을 연결해
   소유권·Session 응답을 검증한다. 응답에서 기존 공개 필드와 해당 상태의 nullable 규칙을 유지한다.
2. 실제 HTTP에서 POST/GET profile 교차 거절과 미지원 authority binding을 확인한다.
   현재 Member가 거절되거나 검사에 실패하면 resource lookup이 발생하지 않아야 한다.
3. 생성→조회와 상태 변경, owner/foreign/부재/삭제, raw-only, publication 누락·경합과 기존 소비자 응답을
   실제 PostgreSQL 및 Core→Go 경로로 확인한다. 이관 전 legacy pin/quality/role 필드를 실제 저장 자료와 대조한다.
