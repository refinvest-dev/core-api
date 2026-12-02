# ImportSession 목록의 Core 임시 저장 중계

[ADR-093](../docs/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)과
[페이지 decoder의 용량 검증](IMPORT_SESSION_LIST_DECODER_VERIFICATION.md)에 맞춰 reviewapi adapter에
[목록 전송](../tradingreview/adapter/reviewapi/src/main/kotlin/com/refinvest/core/tradingreview/adapter/reviewapi/ImportSessionListStagedTransport.kt)을 구현했다.
요청은 고정 내부 HTTPS GET 경로로 보내며 기존 reviewapi의 TLS 검증, 서비스 자격, 사용자 위임과 trace 생성을 사용한다.

## 수신부터 정리까지

1. DB transaction 밖의 요청을 받는다. 처리 슬롯 수는
   `min(maxInFlight, floor(totalStagingBytes / pageBytes))`다. 전체 페이지 예산을 먼저 예약하고 초과 요청은
   Go 호출 전에 `OWNER_QUERY_UNAVAILABLE`로 반환한다.
2. Go 응답의 status, JSON media type, `no-store`, encoding, cookie, redirect와 선언 길이를 검증한다.
   허용된 응답을 최대 64 KiB 단위로 임시 파일에 수신하고 실제 길이를 확인한다. 길이가 없는 응답에도 같은 본문 상한을
   적용한다. 오류 본문에는 추가로 16 KiB 한도를 적용한다.
3. 200 응답은 요청 Book·page·size에 결속한 목록 전체를 검증한다. 오류는 ADR-093의 공개 status/code,
   안전 메시지, retryable, outbound trace 일치 여부를 검증한다. 위임·서비스 호출자의 인증 오류나 형식 오류는
   내부 실패 `UPSTREAM_SERVICE_ERROR`로 반환한다.
4. 검증을 통과한 status와 실제 길이로 downstream을 열고 같은 파일의 원문을 전달한다. 파일은 수신·검증·전달 동안
   같은 열린 채널을 사용한다. 중계 결과는 upstream의 임의 헤더를 포함하지 않는다.
5. 전송 및 파일 정리가 끝날 때까지 슬롯을 유지한다. 취소나 deadline은 헤더 도착 뒤에도 upstream body를 닫는다.
   downstream 시작 이후에는 sink를 중단하고 I/O 실패를 호출자에게 전달한다. sink 구현은 다른 스레드의 `abort`로
   막힌 전송을 깨울 수 있어야 하며 중단 뒤 다시 열리지 않아야 한다.

## 임시 저장소 소유

배포 환경에서 전송 인스턴스 전용 디렉터리를 준비한다. POSIX에서는 권한 0700, 파일 권한 0600을 사용한다.
Windows에서는 파일에도 상속되는 소유자 전용 ACL을 확인한다. 같은 디렉터리를 가리키는 전송 인스턴스는
고정 lock 파일로 배제한다. 비어 있지 않은 디렉터리는 시작을 거절하고 남은 파일을 보존한다.
파일은 요청별로 생성하고 종료 시 삭제한다. 실행 중 삭제 실패가 확인되면 새 요청을 차단한다.
장애 뒤 잔여 파일은 디렉터리 소유자가 점검해야 한다. 한도는 인스턴스별 본문 예약에 적용되므로 실제 volume에는
파일시스템 여유와 같은 volume을 사용하는 인스턴스의 예산도 포함해야 한다.

## 검증

[loopback TLS 테스트](../tradingreview/adapter/reviewapi/src/test/kotlin/com/refinvest/core/tradingreview/adapter/reviewapi/ImportSessionListStagedTransportTest.kt)에서
고정 경로와 위임·trace, 원문과 공개 410 응답 보존, media/trace/DTO 오류, 선언 길이·chunked 길이·토큰 초과를 확인했다.
별도 시험에서 수신 본문이 멈춘 상태의 cancel·deadline·shutdown, 전송이 멈춘 상태의 cancel·deadline,
downstream 종료까지의 슬롯 유지와 정리 뒤 재사용을 확인했다.
Windows/JDK 25에서 reviewapi 60개 테스트, 앱의 Trading Port 경계 6개 테스트, 47개 Gradle 모듈 경계 검사가 통과했다.

Go가 PostgreSQL fixture에서 생성한 100건 페이지 2개를 이 전송 코드로 개별 재생했다. issue 중심 응답은
95,630,035 bytes, count 맵 중심 응답은 89,860,535 bytes다. 둘 다 전체 검증을 마친 뒤 원문 길이와 SHA-256이 일치했고
정상 종료 뒤 임시 페이지 파일이 남지 않았다. 아래 시험은 기본으로 작은 fixture를 사용한다. 동일 대용량 재생은
`TRADING_REVIEW_IMPORT_LIST_TRANSPORT_SAMPLE`에 캡처한 JSON 파일 하나를 지정하고 실행한다.

```sh
./gradlew :tradingreview:adapter:reviewapi:cleanTest :tradingreview:adapter:reviewapi:test --tests '*ImportSessionListStagedTransportTest'
```

## 런타임 연결

다음 단계에서 목록 전용 위임 발급과 Spring 공개 경로의 sink를 연결하고, 실제 HTTP 연결에서 브라우저 중단,
downstream stalled write, 서비스 drain을 검증한다. Go Main을 포함한 E2E와 동시 대용량 요청을 계측한 뒤
운영 timeout, 동시 슬롯, volume 예산을 정한다. 위 결과는 격리 전송의 증거다.
