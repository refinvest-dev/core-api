# Import Artifact 업로드 위임과 등록 정책

**ADR-095 채택.** Core가 Go로 위임하는 공개 `POST /trading-import-sessions/{importSessionId}/artifacts`와 내부
`POST /internal/trading-review/v1/import-sessions/{sessionId}/artifacts`에 적용한다. 업로드는 검증된
Artifact를 동기 등록한다. 등록 후 Validation은 별도 요청으로 접수한다.
[공개 OpenAPI](../../../openapi/core-api.yaml), [내부 Import OpenAPI](../../../openapi/drafts/trading-review-import.yaml),
[Member Authority](../../../openapi/drafts/trading-review-member-authority.yaml)에 반영했다. 소비자와 서비스의 실제
검증 및 활성화는 후속이다.

## 위임, 현재 권한과 등록

1. Core가 브라우저 JWT Cookie와 CSRF를 확인하고 인증 principal의 Member로 위임을 발급한다. Go는 전용
   서비스 credential과 RS256 위임을 모두 확인한다. `typ=refinvest-user-delegation+jwt`,
   `aud=refinvest:trading-review:import:v1`, `scope=trading-review:import:upload`를 정확히 비교한다.
   `sub`는 canonical 양수 int64 문자열이며 `act.sub`는 인증된 Core caller와 일치해야 한다. JWT의
   4,096 bytes, 최대 TTL 60초, `nbf=iat`, clock skew 5초와 등록된 키 규칙은
   [ADR-091의 위임 profile](TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md#위임과-중계)을 따른다.
2. Go ingress와 Core Member Authority에서 `uploadOwnerTradingImportArtifact` 호출 허용을 각각 명시하고,
   기본 거부한다. Core→Go credential과 Go→Core 권위 credential을 분리한다. Go는 파일 처리 전에 Core
   authority로 현재 Member·caller·issuer/kid/jti를 확인하고 응답을 원 위임에 바인딩한다. 권위 승인은 이
   요청에만 유효하다. 요청 시작에서 위임 만료를 검사하고, 시작을 통과한 스트림에는 별도의 유한 요청 기한을
   적용한다. 요청 중 위임을 재발급하거나 원래 검사를 자동 재시도하지 않는다. caller/key/jti 확인의 보장
   시점은 authority 응답이고 Member의 최종 효력은 등록 Tx에서 판단한다.
3. Go는 경로의 Session ID와 위임된 owner로 현재 Session과 상위 Book 관계를 확인한다. Core가 전달하는
   별도 owner 또는 Book 입력으로 이를 결정하지 않는다. 파일을 읽기 전 짧은 preflight에서 소유권과 현재
   Guard, ACTIVE Account·Book, `RECEIVED` Session과 세대를 확인하고 Tx를 끝낸다.
4. 파일 검증을 마친 뒤 등록·replay를 결정하는 Tx에서 같은 PostgreSQL primary의 Auth Member 현재 행을
   공유 잠금으로 읽고 쓰기 허용·승인 revision을 확인한다. Member 차단이 먼저 커밋되면
   `403 MEMBER_ACCESS_DENIED`다. 등록이 먼저 Member 행을 잠그면 차단 쓰기는 Tx 종료까지 기다린다.
   권위를 확인할 수 없거나 허용 상태의 revision이 달라졌으면 `503 AUTHORITY_UNAVAILABLE`이다.
   후보의 채택 가능성, 현재 owner·Guard, Account·Book·Session 상태와 Session 세대, 원 멱등 매핑을
   같은 Tx에서 재검증한다. 등록·삭제·Validation·후보 복구에 공통인 SQL 잠금 순서와 실패 시 rollback은
   구현 전에 기존 writer와 대조한다. 권위 RPC와 파일·키 공급자 I/O는 Tx 밖에서 실행한다.

## Multipart와 데이터 수명

- `application/json`인 `metadata`와 `file` part를 각각 하나씩 받으며 두 순서를 모두 허용한다. 중복·미등록 part, 잘못된
  boundary, 마지막 boundary 앞의 잘린 본문, 중복 필드와 알 수 없는 metadata 필드는 거절한다. metadata
  상한은 8,192 bytes이며 파일의 선언 크기는 1~52,428,800 bytes, 실제 크기의 상한도 52,428,800 bytes다.
  전체 요청 크기, part 헤더, 동시 처리량과 요청 기한에도 유한한 상한이 필요하다. 선언된 길이에 의존하지 않고
  실제 읽기를 제한한다. 크기 상한을 넘으면 `413 FILE_TOO_LARGE`, 허용 범위 안의 실제 크기·SHA 불일치는
  `422 CHECKSUM_MISMATCH`다.
- metadata의 `role`, `filename`, `contentType`, `byteSize`, `sha256`, `dialectCandidate`를 받는다.
  요청 filename의 필수·non-null을 유지한다. 표시용 basename에 한해 기존 Core의 빈 이름·제어 문자
  금지와 255 UTF-16 code unit 한도를 보존한다. filename 생략·null 허용은 IC-P01의 미채택 후보로
  남는다. filename과 file part 이름으로 저장 경로나 identity를 정하지 않으며, 응답 filename은 nullable다.
- file media type은 `text/csv` 또는 `application/vnd.ms-excel`이며 metadata와 일치해야 한다.
  원본 bytes의 크기와 lowercase SHA-256을 검증하고 role별 dialect 허용값을 적용한다.
- Core는 multipart 원문을 유한한 스트림으로 전달한다. Go에서 file이 먼저 오면 크기 한도 안에서 임시
  보관한 뒤 metadata와 대조한다. 디스크에 두는 경우에는 첫 바이트부터 private 암호화 staging을 사용하고,
  프로세스가 중단돼도 재시작 후 정리할 수 있어야 한다. 메모리만 사용하면 재버퍼링과 암호화 검증을 포함한
  요청당 최대 사용량을 동시 처리 예산에 반영한다. 임시 평문 파일을 만들지 않는다.
- 완전한 multipart 검증과 암호화 Object 쓰기·재읽기 검증을 마쳐야 `UPLOADED` 등록이 가능하다.
  중단된 업로드의 읽기·파일 핸들은 정리하고, 미채택이 확인된 후보는 폐기한다. 커밋 결과가 불명확하면
  영속 후보와 파일을 보존해 원 키 조회 또는 복구 Worker가 DB 참조를 확인한 후 결정한다. 요청 deadline,
  미채택 후보의 회수 기한, 등록된 raw 보존 기한은 각각 독립이다. 파일 원문·거래 값·filename·전체 checksum·
  Object locator·자격 정보는 로그나 trace에 기록하지 않는다.

## 신규 등록, 재호출, 오류

- `uploadTradingImportArtifact` namespace와 기존 Core UTF-8 길이·NUL framing fingerprint를 유지한다. 입력은 Session ID, role,
  검증된 raw SHA-256과 byte size, content type, dialect candidate다. Client가 제공한 해시만으로 replay를
  단축하지 않는다. 최초 등록에서는 Artifact, Session row version, 완료된 원 키 매핑이 함께 커밋된다.
- 신규 등록은 `201`, 같은 키·같은 검증 입력의 현재 접근 가능한 Artifact 반환은 `200`이다. 다른 키라도
  같은 Session·role·hash의 ACTIVE Artifact에는 새 키를 매핑하고 기존 Artifact를 `200`으로 반환한다.
  세션이 `RECEIVED`를 벗어나면 기존과 같이 replay 앞에서 `409 RESOURCE_STATE_CONFLICT`로 거절한다.
  `RECEIVED`인 Session의 허용된 원 키 replay는 raw가 이미 삭제됐어도 현재 metadata와
  `rawReparseAvailable=false`를 반환할 수 있다. 원 매핑의 Artifact row까지 삭제됐다면 `410 RESOURCE_DELETED`다.
  새 키가 삭제된 raw slot을 다시 만들 수는 없으며, 기존 슬롯과 같은 hash라도 retention 상태가
  `ACTIVE`가 아니면 `410 SOURCE_ARTIFACT_DELETED`다.
- 커밋 응답 유실을 확인한 Go는 `503 UPLOAD_IMPORT_ARTIFACT_OUTCOME_UNKNOWN`을 반환한다. 요청 기한과
  겹쳐도 확인된 커밋 불명확의 의미가 우선한다. 클라이언트는 새 유효 인증으로 같은 키와 같은 파일·metadata를
  제출한다. 키 매핑은 같은 primary의 원 요청 fence에서 확인하며 한 번의 조회 miss를 rollback으로 확정하지
  않는다. 전송이 끊겨도 이미 커밋된 Artifact와 매핑은 유지된다.
- Core는 단일 `Idempotency-Key`를 그대로 넘기고 외부 Authorization·위임·owner 헤더와 baggage를
  제거한 뒤 내부 자격과 trace를 구성한다. Go 응답의 status·media type·DTO/오류·trace와 성공 응답의
  Session ID를 검증한 뒤 바이트와 status를 보존한다. 응답에는 `Cache-Control: no-store`를 적용한다.
  위임이 선택된 요청을 자동 재전송하거나 Core 기존 writer로 다시 실행하지 않는다.

| 공개 상태 | 코드 |
|---|---|
| 400 | `REQUEST_INVALID`, `IDEMPOTENCY_KEY_INVALID` |
| 401·403 | `AUTHENTICATION_REQUIRED`, `CSRF_VALIDATION_FAILED`, `MEMBER_ACCESS_DENIED` |
| 404 | 타인 소유·부재 `RESOURCE_NOT_FOUND` |
| 409 | `IDEMPOTENCY_PAYLOAD_CONFLICT`, `ARTIFACT_ROLE_CONFLICT`, `RESOURCE_STATE_CONFLICT` |
| 410 | 소유한 비활성·삭제 범위 또는 삭제된 원 매핑 대상의 `RESOURCE_DELETED`, 같은 hash지만 비활성인 raw slot에 대한 새 키의 `SOURCE_ARTIFACT_DELETED` |
| 413·415·422 | `FILE_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE`, `CHECKSUM_MISMATCH` |
| 500·502 | `INTERNAL_ERROR`, 내부 위임·caller 거절 또는 검증 불가 upstream 응답의 `UPSTREAM_SERVICE_ERROR` |
| 503·504 | `AUTHORITY_UNAVAILABLE`, `TRADING_REVIEW_UNAVAILABLE`, `UPLOAD_IMPORT_ARTIFACT_OUTCOME_UNKNOWN`, `REQUEST_DEADLINE_EXCEEDED` |

공개 오류 필드는 `code`, `message`, `traceId`, `retryable`이다. 502·503·504의 `retryable`은 true다.
`UPLOAD_IMPORT_ARTIFACT_OUTCOME_UNKNOWN`의 문구는 `Artifact 업로드 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.`로 고정한다.

## 공개·내부 계약과 소비자

- 공개 route의 기존 operation ID·multipart 형식·필수 metadata·`TradingSourceArtifact` DTO를 유지한다.
  내부 route는 공개 요청 스키마와 성공 응답을 참조한다. `filename`의 생략과 null은 요청에서 거절하며,
  응답에서는 null을 허용한다. 두 part 순서와 8 KiB metadata 상한은 operation의 `x-stream-contract`에 둔다.
- 내부 인증·위임의 401과 호출자 허용 목록의 403은 Core에서 공개 `502 UPSTREAM_SERVICE_ERROR`로 변환한다.
  현재 Member 거절은 공개 `403 MEMBER_ACCESS_DENIED`를 보존한다. 위임 스트림의 운영 기한·동시 처리량과
  전체 본문·part 헤더 상한은 실제 소비자·중계 검증에서 확인한다.
- Web은 현재 인증 경로에서 JWT Cookie·CSRF와 단일 키를 사용하고, 성공 시 기존 Artifact DTO를 읽는다.
  응답 유실과 502·503·504 뒤 같은 키와 파일·metadata를 유지할 수 있어야 한다. 브라우저 요청을 취소해도
  확인된 등록 결과는 유지된다. 활성화 전까지 공개 경로의 실제 동작은 기존 Core 구현을 따른다.
- Import와 Member Authority의 정적 검사는 공개·내부 schema, symbolic multipart 예제, 오류 registry,
  업로드와 Create·단건 GET·목록 GET 간 권한 교차 거절을 확인한다. 실제 multipart bytes, JWT 검증, PostgreSQL 경합,
  취소와 재시작, Core·Go·Web 중계는 아래 수용 기준으로 확인한다.

## 구현 수용과 전환

| 경계 | 필요한 실행 증거 |
|---|---|
| 권위 | 정확한 scope 교차 거절, 업로드 중 Member 차단·재허용 revision 경합, authority 장애, 두 커밋 순서 |
| Guard | 업로드와 Book·Session·raw-only 삭제 및 Validation 경합, 오래된 후보 복구와 등록 경합, 전체 writer 잠금 순서 |
| 스트림 | 두 part 순서, 50 MiB 경계, 실제·선언 크기 불일치, checksum 오류, 중복·잘림, 느린 입력과 disconnect, 평문 임시 파일 부재, 보호된 staging 회수, 동시 최대 메모리 |
| 재호출 | 새 등록·같은 키·같은 slot의 다른 키, 409 두 충돌, 진행된 Session과 raw-only 삭제 후 결과, 커밋 응답 유실과 재확인 |
| 중계·전환 | 원문과 trace 보존, 독립 기능 설정·기본 비활성, 선택된 공개 POST의 Go 단일 writer, 실제 Core→Go 스트리밍·소비자 검증 |

기한·동시성의 운영 숫자는 최대 크기와 느린 입력의 실제 서비스 측정에 근거해 정한다. 기존 저장소를 인계할
때는 [Go Worker 복구 모드](https://github.com/refinvest-dev/trading-review-api/blob/fa57528b8a98cc02c427b126bc737288b6b2bcf4/docs/architecture/16-runtime-foundation.md#raw-upload-recovery-worker)의
DDL·role·root와 운영 키·mount·기존 raw 파일 정리 책임을 확인한다.
