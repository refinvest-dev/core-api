# Core의 ImportSession 목록 decoder 검증

[ADR-093](../docs/trading-review/import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)에 따라 Go 목록의 전체 DTO를 검증하는
[페이지 decoder](../tradingreview/adapter/reviewapi/src/main/kotlin/com/refinvest/core/tradingreview/adapter/reviewapi/ImportSessionListPageDecoder.kt)를 연결했다.
TLS 재생 시험에서 검증을 완료한 본문을 다시 열어 원문으로 전달한다.

## 바이트와 토큰 한도

[Go projection의 저장 상한과 기존 계측](https://github.com/refinvest-dev/trading-review-api/blob/2386691f87ba9ef415eb0f3d1ff0a8ff9d465394/engineering/IMPORT_SESSION_LIST_JSON_SIZE_VERIFICATION.md)을 기준으로 한다.
Session의 quality 1 MiB에 SQL이 합치는 capability key와 구분자 32 bytes를 더하고, pin 32 KiB를 합산한다.
JSON compaction 뒤 동적 자료에서 가장 짧은 맵 쌍의 예인 `"":0,`은 5 bytes에 토큰 2개다.
고정 필드명이 있는 issue 객체, capability 문자열, pin 맵의 문자열 값은 토큰당 더 많은 바이트를 사용한다.
마지막 쉼표가 없는 항목과 컨테이너, Session·Artifact·quality·pin의 고정 구조에는 512개를 더한다.

| 범위 | 시험값 |
|---|---:|
| 페이지 본문 | 128 MiB |
| Session 한 건 | `ceil((1 MiB + 32 bytes + 32 KiB) × 2/5) + 512` = 433,063 토큰 |
| 페이지 전체 | `11 + size × 433,063` 토큰, size 100에서 43,306,311 |

[예산 구현](../tradingreview/adapter/reviewapi/src/main/kotlin/com/refinvest/core/tradingreview/adapter/reviewapi/ImportSessionListReadBudget.kt)은 본문을 읽으면서 바이트를 제한한다.
Jackson이 토큰을 읽을 때 페이지 전체와 현재 Session의 개수를 검사한다. Session 한 건의 tree를 검증한 뒤 버린다.
이 계산은 현재 Go projection의 저장 상한과 DTO 구조에 의존한다. 필드나 저장 상한이 바뀌면 계산과 최대 페이지 시험을 갱신한다.

## 검증 경계

- 요청 Book, page, size에 결속하고 total은 int64로 읽는다. 항목 개수, 중복 ID, 내림차순 정렬, 공유 Session DTO 구조를 확인한다.
  엄격한 UTF-8과 중복 필드·추가 JSON 검사도 적용한다.
- 현재 Go가 허용하고 공개 스키마가 허용하는 빈 reconstruction terms 맵을 공유 validator에서 수용한다.
  quality count 맵의 동적 키는 현 Go 저장 byte 범위를 기준으로 파싱한다.
- [경계 테스트](../tradingreview/adapter/reviewapi/src/test/kotlin/com/refinvest/core/tradingreview/adapter/reviewapi/ImportSessionListPageDecoderTest.kt)는 byte·Session 토큰·전체 토큰의 정확한 한도와
  1 초과, item 파싱 도중의 중단·취소, 잘못된 Book·중복·정렬 및 int64를 검증한다.
  [재생 테스트](../tradingreview/adapter/reviewapi/src/test/kotlin/com/refinvest/core/tradingreview/adapter/reviewapi/ImportSessionListRelaySizingTest.kt)는 잘못된 Book이나 token 초과 결과에서
  본문 전달을 위한 두 번째 읽기가 시작되지 않는지 검사한다.

## 실제 100개 페이지 재생

Go가 PostgreSQL fixture에서 생성한 두 응답을 둘 다 loopback TLS로 재생했다. 각 경우 메모리 버퍼와 임시 파일 방식에서
단일·동시 두 요청을 실행했고, 전체 DTO 검증과 원문 길이·SHA-256 비교를 통과했다.
기준 대비 피크 heap은 JDK 25, 최대 heap 1 GiB인 테스트 프로세스에서 약 15ms 간격으로 관측했다.

| Session당 입력 | 본문 bytes/건 | 토큰/건 | 두 요청 완료 시간, 버퍼 / 임시 파일 | 두 요청 피크 heap, 버퍼 / 임시 파일 |
|---|---:|---:|---:|---:|
| 짧은 issue 15,150개 | 95,630,035 | 12,131,611 | 11.53초 / 11.11초 | 674 MiB / 322 MiB |
| quality count 88,000쌍과 pin terms 1,000쌍 | 89,860,535 | 17,811,411 | 9.73초 / 9.86초 | 619 MiB / 429 MiB |

첫 응답은 기존의 1,200만 토큰 한도에서 거절됐던 동일 자료다. 두 번째는 로컬 Go test overlay에서
`ignoredNonTradingRowCounts`에 짧은 키 88,000개, 빈 issue 배열, pin에 terms 1,000개를 넣어 얻었다.
Go의 맵 페이지 포착은 한 번의 로컬 실행에서 약 37.7초가 걸렸다. 이 값과 표의 Core 시간은 서로 다른 실행에서 측정한 값이다.

Core의 일반 reviewapi 테스트 53개, 47개 모듈 경계 검사와 앱의 Trading Port 경계 테스트를 통과했다.
재생용 `empty.json`, `ordinary.json`, `large.json` 디렉터리를 `TRADING_REVIEW_IMPORT_LIST_SAMPLES`로 지정하고 실행한다.
`large.json`에는 검증할 100개 페이지를 넣는다.

```sh
./gradlew :tradingreview:adapter:reviewapi:cleanTest :tradingreview:adapter:reviewapi:test --tests '*ImportSessionListRelaySizingTest'
```

## 활성화에 필요한 후속

수치는 격리 decoder의 입력 한도다. [임시 저장 전송 검증](IMPORT_SESSION_LIST_STAGED_TRANSPORT_VERIFICATION.md)에서
디렉터리 권한과 슬롯·정리 수명, 본문 취소를 확인했다. 운영 예산은 Core→Go의 실제 요청·응답 수명과 함께 검증한다.
