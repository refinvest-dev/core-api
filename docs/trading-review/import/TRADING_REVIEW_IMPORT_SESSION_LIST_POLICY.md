# Book의 ImportSession 목록 이관 정책

**ADR-093 채택.** 공개 `GET /trading-books/{tradingBookId}/imports` 한 개를 대상으로 한다.
[공개 OpenAPI](../../../openapi/core-api.yaml)와 [내부 Import OpenAPI](../../../openapi/drafts/trading-review-import.yaml)의
목록 operation과 [Member authority OpenAPI](../../../openapi/drafts/trading-review-member-authority.yaml)에 이 정책의 wire를 반영했다.
이 정책은 Go 목록 Query·저장 설계의 기준이다. HTTP 활성화에는 응답 예산, 실제 권위·중계·소비자 검증이 필요하다.

## 목록 전용 위임

| 경계 | 정책 |
|---|---|
| 공개 route | `GET /trading-books/{tradingBookId}/imports` · `listTradingImports` |
| Go 내부 route | `GET /internal/trading-review/v1/books/{bookId}/imports` · `listOwnerTradingImports` |
| audience·scope | `refinvest:trading-review:import:v1` · `trading-review:import:sessions:list` |
| caller 허용 | `core-api`의 목록 operation을 기본 거부에서 명시적으로 허용 |

Core는 검증된 로그인 principal에서 Member ID를 얻고 TLS로 Go 전용 서비스 자격과 별도 RS256 사용자 위임을 전달한다.
`typ`, `sub`, `act.sub`, issuer/kid, TTL 60초, skew 5초, JWT 4,096 bytes는
[단건 GET](TRADING_REVIEW_IMPORT_SESSION_READ_POLICY.md)의 규칙을 적용한다.
Go는 실제 method·route·caller와 audience/scope를 결속한다. 생성·단건·포괄 Import read scope는 목록 권한을 부여하지 않는다.

Go는 조회 DB 트랜잭션 전에 현재 Member·caller·key·jti를 Core authority로 확인한다.
기존 authority 요청과 checkId·token hash·actor·시간·audience/scope 결속을 사용하고, Core authority는 목록 scope에
별도 caller 허용을 적용한다. 허용을 요청 간에 캐시하지 않는다. 요청에 결속된 명시 거절은 `403 MEMBER_ACCESS_DENIED`다.
권위 장애나 미지원·불일치는 `503 AUTHORITY_UNAVAILABLE`이며 이 경우 resource lookup이 발생하지 않는다.
Member 확인은 매 요청의 권위 응답 시점, parent/Session Guard는 이후 PostgreSQL 스냅샷에서 판단한다.

## 페이지 입력과 호환성

- Book ID는 canonical 양수 int64의 십진 경로 문자열이다. alias, percent-escaped ID, 초과 범위는 거절한다.
  대상 method는 GET이다. 요청 본문·압축·trailer는 거절하고 CSRF 토큰과 멱등 키는 요구하지 않는다.
- `page` 미지정은 0, `size` 미지정은 20이다. `page`의 범위는 0~2,147,483,647, `size`는 1~100이다.
  공개 wire와 Core의 기존 `Int` 경계를 맞춘다. offset은 곱셈 전에 int64로 확장한다.
  최대 offset은 214,748,364,700이다.
- `page`와 `size`만 각각 한 번 허용한다. strict UTF-8 URL decode를 한 번 적용한 뒤 canonical ASCII decimal을 확인한다.
  입력 순서와 올바른 percent encoding은 허용한다. 중복·미등록 key, 빈 query marker/값, 부호·공백·선행 0, 잘못된
  percent/UTF-8·범위 초과는 `400 REQUEST_INVALID`다. Core는 성공한 입력을 정규 경로·query로 구성하고 Go도 입력을 검증한다.
- Spring의 기존 `@RequestParam(defaultValue=...)`는 빈 값에도 기본값을 적용할 수 있고, 기존 공개 문서의 `page`에는
  최댓값이 없다. 새 입력 규칙은 opt-in 중계 모드의 이 operation에 한정한다. 로컬 Web과 integration 소스에서
  해당 목록 GET 호출은 확인되지 않았다. 기존 외부 caller의 입력 재고와 파라미터 경계는 전파·전환 수용에서 확인한다.

## 가시성과 페이지 스냅샷

- 현재 사용자가 소유한 ACTIVE Account·Book 아래의 Session을 조회한다. Book 부재와 타인 소유는 모두
  `404 RESOURCE_NOT_FOUND`다. 소유한 Book의 tombstone 또는 판정 가능한 동일 owner 상위 Account·Book의
  비활성·삭제 범위는 `410 RESOURCE_DELETED`다. 삭제 근거 없이 Book이 없으면 404다.
- Session의 삭제 대기나 동일 owner/target의 Session tombstone은 `items`와 `total`에 같은 필터로 반영한다.
  raw-only 삭제와 원본 TTL 만료 뒤에도 접근 가능한 Book의 보존 대상 Session·발행 결과가 목록에 남는다. 원본 접근 가능 여부는 현재 Artifact 상태와
  만료 시각을 사용한다. `canValidate`는 기존 공개 응답 의미를 유지한다.
- 정렬은 `createdAt DESC, id DESC`다. owner·상위 Guard·Session 가시성·페이지·정확한 `total`·Artifact·해당 Session의
  공개 Revision을 PostgreSQL `READ COMMITTED`의 단일 statement snapshot에서 읽는다. 페이지에 포함된 Session의 발행 결과는
  일괄 조회한다. 페이지를 넘기는 사이 생성·삭제가 발생하면 다음 offset에서 항목이 건너뛰거나 다시 나타날 수 있다.
- 응답은 기존 `TradingImportSessionPage` 그대로이며 `items/page/size/total`을 보낸다. `items`는 전체
  `TradingImportSession`이다. 빈 Book이나 끝을 넘은 페이지는 `200`, `items: []`, 필터를 적용한 실제 `total`이다.
  `total`은 음이 아닌 JSON int64이며, 부동소수점으로 변환하지 않는다. 유효 페이지의 항목 수는
  `min(size, max(total - offset, 0))`이다. ACCEPTED에는 해당 Session의 발행 Revision과 quality가 있어야 한다.
  잘못된 저장 자료는 500 무결성 오류이며 페이지에서 누락하거나 빈 결과로 합성하지 않는다.

## 응답 예산과 오류

목록은 최대 100개의 전체 Session DTO를 반환한다. 현재 Go 단건 projection은 quality 원본 1 MiB와
pin JSON 32 KiB를 각각 제한한다. 목록의 송수신 바이트·메모리·시간 예산은 2 MiB 단건 Core 중계 상한과
독립적으로 산정한다. 빈 페이지와 일반 페이지, 큰 quality report를 포함한 최대 요청 페이지를 측정한다.
소비자 decoder와 양쪽 서버의 응답 바이트 상한, 요청/authority timeout, 큰 offset·count의 SQL 실행 비용은
HTTP 활성화 전에 확정·검증한다. 수용 가능한 페이지는 전체 DTO와 기존 `size` 범위를 충족해야 한다.
현재 리소스 예산으로 이 계약을 충족할 수 없으면 활성화 전에 공개 계약을 검토한다.

Go가 자신의 응답 예산 안에서 페이지를 구성할 수 없으면 안전한 `503 TRADING_REVIEW_UNAVAILABLE`을,
Core가 크기·형식·trace·page·Book 관계가 잘못된 Go 응답을 받으면 `502 UPSTREAM_SERVICE_ERROR`를 사용한다.
성공 응답을 보내기 전에 결과의 유효성과 상한을 확인한다. 상한 초과 때문에 행을 잘라 성공 페이지로 반환하는 동작은 금지한다.

| 상태 | 공개 코드 |
|---|---|
| 400 | `REQUEST_INVALID` |
| 401 / 403 | `AUTHENTICATION_REQUIRED` / `MEMBER_ACCESS_DENIED` |
| 404 / 410 | `RESOURCE_NOT_FOUND` / `RESOURCE_DELETED` |
| 500 / 502 | `INTERNAL_ERROR` / `UPSTREAM_SERVICE_ERROR` |
| 503 / 504 | `AUTHORITY_UNAVAILABLE` 또는 `TRADING_REVIEW_UNAVAILABLE` / `REQUEST_DEADLINE_EXCEEDED` |

공개 오류 형식은 `code/message/traceId/retryable`이며 502·503·504에서 retryable은 true다.
Core는 내부 Go 서비스·위임·호출자 거절을 502로 변환한다. 허용된 응답의 상태·media·DTO/오류·trace를 검증한다.
성공 응답은 각 항목의 Book ID와 요청 Book, 응답 page/size와 정규화한 페이지 입력을 대조한 뒤 원문을 전달한다. 공개·내부 응답은 `Cache-Control: no-store`를 사용한다.
전체 요청 예산 만료는 504다. 요청 시간이 남아 있고 권위 확인만 실패하면 503으로 처리한다.
Core와 Go는 독립 기본 비활성이며 전환 시 Go와 권위 지원을 먼저 준비한다. 활성 중계 실패 시 기존 Core 조회로
fallback하지 않는다. 브라우저 취소는 조회·RPC·SQL 요청에 전파한다. 이 GET은 이미 접수된 Import 작업의 상태를 변경하지 않는다.

## 선행 근거와 수용 순서

- 기존 Core의 정렬과 삭제 대기 필터는 목록과 `countQuery`에 같다. 별도 Spring/JPA 조회에서는 같은 스냅샷이 보장되지 않는다.
  Core Use Case는 소유한 비활성 Account·Book에 410을 반환한다. [Core 목록 서비스](https://github.com/refinvest-dev/core-api/blob/0a22373e1781a826f8af462576797a687c3fdac1/tradingreview/application/src/main/kotlin/com/refinvest/core/tradingreview/application/importsession/list/ListTradingImportsService.kt) · [Core 목록 SQL](https://github.com/refinvest-dev/core-api/blob/0a22373e1781a826f8af462576797a687c3fdac1/tradingreview/adapter/persistence/src/main/kotlin/com/refinvest/core/tradingreview/adapter/persistence/TradingImportSessionJpaStore.kt)
- 공개·내부 OpenAPI에는 기존 전체 Session DTO와 네 페이지 필드, 목록 전용 입력 범위와 오류를 적용한다.
  Member authority는 같은 Import audience 아래의 목록 scope를 지원한다. 응답 예산은 측정 대기로 표시한다.
- 첫·마지막·범위 밖 페이지와
  큰 offset의 실행 비용, 경계 입력·타인·상위 삭제·raw-only·발행/삭제 경합을 격리 PostgreSQL에서 검증한다.
- Go 내부 GET, Core 위임 발급·중계·consumer decoder를 연결한 뒤 실제 Core→Go HTTP로 권한 교차 거절·응답 원문·
  바이트/시간 경계 및 취소를 검증한다.
