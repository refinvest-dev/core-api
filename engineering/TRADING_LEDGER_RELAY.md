# 장부 Revision 조회 중계(단건·목록)

[ADR-103 장부 Revision 조회](../docs/trading-review/ledger/TRADING_REVIEW_LEDGER_READ_POLICY.md)에 맞춰 공개 조회 2개를 Go의 내부 API에 연결한다.
Core에는 이 조회의 Kotlin 구현이 없으므로 중계만 추가하며, 둘 다 **기본 꺼짐**이다.

| operation | 공개 경로 | 내부 경로(`/internal/trading-review/v1` 아래) | 선택 설정(`trading-review.<이름>.enabled`) |
|---|---|---|---|
| `getLedgerRevision` | `GET /ledger-revisions/{ledgerRevisionId}` | 같음 | `ledger-revision-get-proxy` |
| `listLedgerRevisions` | `GET /trading-books/{tradingBookId}/ledger-revisions` | `/books/{bookId}/ledger-revisions` | `ledger-revision-list-proxy` |

## 선택

- 둘은 따로 켠다. 하나를 켜도 다른 하나나 기존 중계가 켜지지 않는다. 꺼진 경로는 지금과 같이 `404`다.
- 하나라도 켜려면 owner-query runtime, TLS, 보호된 snapshot이 필요하다. 없거나 값이 `true`/`false`가 아니면 부팅을 거절한다.
- 목록은 아래 세 설정을 함께 요구하고, 목록이 꺼져 있을 때 하나라도 있으면 부팅을 거절한다.

| 설정(`trading-review.ledger-revision-list-proxy.` 아래) | 뜻 |
|---|---|
| `staging-directory` | 이 목록만 쓰는 보호된 폴더. ImportSession 목록과 같은 폴더면 부팅이 실패한다 |
| `page-bytes` | 응답 하나의 상한. 1 byte부터 128 MiB |
| `staging-bytes` | 인스턴스 예약 총량. 응답 하나 이상 |

## Member 권위

- 위임은 `IssueLedgerDelegationService`가 발급한다. audience는 `refinvest:trading-review:ledger:v1`이다.

| operation | scope | `auth_authority_callers` 컬럼 |
|---|---|---|
| `getLedgerRevision` | `trading-review:ledger:revision:read` | `ledger_revision_read_allowed` |
| `listLedgerRevisions` | `trading-review:ledger:revisions:list` | `ledger_revisions_list_allowed` |

- 두 컬럼은 `NOT NULL DEFAULT FALSE`다. 기존 schema에는 [권한 컬럼 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-ledger-revision-permission-candidate.sql)를
  검토한 뒤 명시 적용한다. 컬럼이 없으면 이 두 scope만 "권위 확인 불가"로 실패하고 다른 scope는 그대로다.
- 이 변경은 SQL을 운영·공유 DB에 적용하지 않았다.

## 요청

- JWT 쿠키가 필요하다. 인증 실패를 포함한 모든 응답이 `Cache-Control: no-store`다.
- Revision ID는 소문자 `8-4-4-4-12` UUID만 받는다. 단건은 query(빈 `?` 포함)와 본문을 받지 않는다.
- Book ID는 canonical 양의 int64다. 목록은 `page`(0..2147483647, 기본 0)와 `size`(1..100, 기본 20)를 한 번씩만 받는다.
- 벗어나면 Go에 보내지 않고 `400 REQUEST_INVALID`다. 호출은 한 번이며 Core의 기존 조회로 대신하지 않는다.

## 응답

- 성공은 계약의 모양과 요청한 자원에 맞는지 검사한 뒤 원문을 그대로 돌려준다. 검사가 끝나기 전에는 한 byte도 보내지 않으며 자르지 않는다.
- 단건은 요청한 ID인지 본다. 목록은 요청한 Book·`page`·`size`인지, `revisionNumber`가 큰 것부터이고 ID가 겹치지 않는지,
  `items` 수가 `total`로 계산한 수와 같은지 본다.
- 정책이 보내지 않는다고 정한 필드(`baseAsset`·`quoteAsset`·`quantityUnit`·`priceUnit`)와 모르는 필드는 계약 위반이다. **Go가 필드를 추가하기 전에 Core를 먼저 배포해야 한다.**
  `parentLedgerRevisionIds`는 빈 배열, `lineage`는 `null`만 받는다. 재처리를 채택하면 함께 바꾼다.
- `dataPolicyVersion`과 `lineage`는 계약의 필수 필드가 아니므로 없어도 받는다. Go는 항상 보낸다.

| Go 응답 | 공개 결과 |
|---|---|
| `400 REQUEST_INVALID`, `403 MEMBER_ACCESS_DENIED`, `404 RESOURCE_NOT_FOUND`, `410 RESOURCE_DELETED`, `500 INTERNAL_ERROR`, `503 AUTHORITY_UNAVAILABLE`·`TRADING_REVIEW_UNAVAILABLE`, `504 REQUEST_DEADLINE_EXCEEDED` | 원문 전달 |
| 내부 `401`, `403 CALLER_NOT_ALLOWED`, 표에 없는 status·코드·메시지·`retryable`, 잘못된 모양·다른 자원·header 위반·상한 초과, 연결 실패 | `502 UPSTREAM_SERVICE_ERROR` |
| 예산 초과 | `504 REQUEST_DEADLINE_EXCEEDED` |

## 크기와 메모리

- 단건은 메모리에서 검사하며 상한은 2 MiB다. Go는 품질 보고가 1 MiB를 넘는 Revision을 `503`으로 거절하고, 나머지 필드는 수 KB다.
- 목록은 [ImportSession 목록](IMPORT_SESSION_LIST_STAGED_TRANSPORT_VERIFICATION.md)과 같은 임시 저장 전송을 쓴다. 암호화하지 않은 임시 파일에 받아 항목마다 검사하고,
  통과하면 파일에서 보낸 뒤 지운다. 응답 전체를 메모리에 두지 않는다. 항목 하나의 JSON token 수를 2 MiB에서 나올 수 있는 최댓값으로 제한한다.
- 동시에 받을 수 있는 목록 수는 `staging-bytes ÷ page-bytes`와 snapshot의 `maxInFlight` 가운데 작은 쪽이다. 자리가 없으면 `503`이다.

### 한도와 timeout 제안

확정한 값이 아니다. 운영에서 켜기 전에 정한다.

| 설정 | 제안 | 까닭 |
|---|---|---|
| Go `ledgerRevisionListResponseBytes`, Core `page-bytes` | 128 MiB | 품질 보고가 Go 한도(1 MiB)까지 찬 Revision 100개가 약 95 MB다. 잘라 보내지 않으므로 이보다 작으면 그런 page는 `503`이 된다 |
| Core `staging-bytes` | 256 MiB | 두 건을 동시에 받는다. 셋째는 `503`이다 |
| 요청 timeout | Go 29초, Core 30초 | 아래 측정. Go가 먼저 끝나야 Core가 Go의 `504`를 전달할 수 있다 |

로컬 서비스 시험에서 한 번씩 잰 값이다(2026-12-29, Core→Go 실제 HTTPS, 약 95 MB인 page).

| 요청 | 첫 byte | 전체 |
|---|---:|---:|
| 단건(948 KB) | 0.33초 | 0.36초 |
| 100개 한 요청 | 14.86초 | 17.62초 |
| 100개 두 요청 동시 | 14.53초 | 16.84초 |

- 네 번 실행한 범위는 한 요청 15.4~20.2초, 두 요청 동시 16.8~25.8초다. 가장 느린 값은 다른 작업이 함께 돌던 실행에서 나왔다. 30초의 여유는 크지 않다.
- snapshot의 `requestTimeout`은 모든 중계가 함께 쓴다. 30초로 올리면 다른 중계의 대기 상한도 늘어난다. 원하지 않으면 이 목록만의 timeout 설정을 따로 만들어야 한다.
- 실제 heap은 재지 않았다.

## 검증

2026-12-29, Windows에서 실행했다. CI(Linux)는 아직 실행하지 않았다.

- 전체: `verifyAggregateModuleBoundaries`·`test`·`:app:bootJar` 통과. `scripts/verify-test-results.py --require-postgres` 결과는 시험 990개, 실패 0, 건너뜀 0, PostgreSQL 시험 214개다.
  그 뒤 `OwnerQueryPreparationTest`에 임시 폴더 반납 검사를 더했고 그 클래스만 다시 실행해 통과했다.
- 이 PC의 소켓 오류(`WinError 10014`)를 피하려고 [분석 중계](TRADING_ANALYSIS_RELAY.md#검증)와 같이 재시도하는 JVM 설정을 저장소 밖에 두었다.
- 응답 검사(`LedgerRevisionGetHttpClientTest`, `LedgerRevisionPageDecoderTest`, `LedgerRevisionListHttpClientTest`), 경로와 입력(`LedgerRevisionProxyControllerTest`),
  위임(`IssueLedgerDelegationServiceTest`), 선택·서명·임시 폴더(`OwnerQueryBootTest`, `OwnerQueryPreparationTest`, `OwnerQueryRuntimeTest`), 권한 컬럼(`PostgresMemberAuthorityTest`).
- 코드에 결함 15개를 하나씩 넣었다. 14개는 처음부터 시험에서 실패했고, 목록 client를 닫지 않는 하나는 위의 검사를 더한 뒤 실패했다.
- 서비스 시험: integration의 `-CoreMode ledger-revision` 시나리오 14개가 이 중계와 실제 Go Main으로 통과했다. 업로드한 거래에서 발행된 Revision의 비교, page, 권한,
  약 95 MB인 목록, 회원 차단·Book 삭제와 겹친 조회를 확인한다.

## 켜기 전에 남은 일

이 변경은 격리 구현이며 실제 서비스 수용이나 운영 인계가 아니다.

- Auth DDL 적용과 권한 부여, 운영 설정, 임시 저장 폴더의 배치.
- 위 한도와 timeout의 확정. 운영과 비슷한 환경에서 다시 재야 한다.
- 운영 DB의 기존 Revision이 모두 ADR-103의 출처로 만들어지는지 확인하는 일.
- 일부 인스턴스만 켠 혼합 배포는 부팅에서 막을 수 없다. 운영 조건으로 남긴다.
