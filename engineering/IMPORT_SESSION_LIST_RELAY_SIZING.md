# ImportSession 목록 Core 중계 용량 검토

현재 항목별·페이지 전체 토큰 산정과 decoder 검증은 [후속 기록](IMPORT_SESSION_LIST_DECODER_VERIFICATION.md)을 확인한다.

[ADR-093](../docs/trading-review/import/TRADING_REVIEW_IMPORT_SESSION_LIST_POLICY.md)은 한 페이지에 최대 100개의 전체 Session DTO와
검증된 원문 중계를 요구한다. 현재 [Core 단건 transport](../tradingreview/adapter/reviewapi/src/main/kotlin/com/refinvest/core/tradingreview/adapter/reviewapi/OwnerQueryHttpTransport.kt)의
2 MiB 상한을 목록에 적용하면 큰 응답을 처리할 수 없다. 단건은 전체 UTF-8 문자열과 JSON tree를 만들고
한 Session을 검증한다. 목록 측정은 같은 Session 검증을 한 항목씩 실행하고 그 tree를 버리는 방법으로 진행했다.

## 측정 방법

- [Go #154의 측정 fixture](https://github.com/refinvest-dev/trading-review-api/blob/ac5837c02f3eabd053f95f2645972b056598765e/internal/modules/tradingrecord/tests/integration/importcreate/session_list_http_measurement_test.go)를
  동일한 isolated PostgreSQL에서 실행했다. 로컬 Go test overlay로 응답을 버리는 대신 파일에 저장했다.
  빈 페이지, 일반 20건, ACCEPTED 100건을 포착했다. 큰 페이지는 각 Session에 quality issue 5,000개를 포함한다.
- [Core 측정 테스트](../tradingreview/adapter/reviewapi/src/test/kotlin/com/refinvest/core/tradingreview/adapter/reviewapi/ImportSessionListRelaySizingTest.kt)는
  동일 bytes를 loopback TLS에서 재생한다. 메모리 버퍼는 JDK의 bounded `ofByteArray`를,
  임시 파일은 제한된 복사와 한 항목씩 처리하는 UTF-8 decoder를 사용한다. 두 방식 모두 페이지·Book·순서·DTO를
  검증한 다음 원본을 sink로 전달하고 수신본과 sink의 길이·SHA-256을 비교했다.
- JDK 25, 최대 heap 1 GiB, 측정용 cap 128 MiB로 실행했다. 큰 페이지는 방식별로 한 번 예열했다.
  피크 heap은 JVM 기준 대비 약 15ms 간격의 관측이며, 동시 요청 시간은 모든 응답의 검증과 sink 전달을 완료할 때까지다.

## 관측 결과

| 방식 | 페이지 | bytes/건 | 동시 요청 | 완료 시간 | 기준 대비 피크 heap |
|---|---|---:|---:|---:|---:|
| 메모리 | 빈 결과 | 44 | 1 | 18ms | 2 MiB |
| 메모리 | 일반 20건 | 31,883 | 1 | 10ms | 2 MiB |
| 메모리 | 큰 100건 | 98,074,335 | 1 | 2.44초 | 315 MiB |
| 메모리 | 큰 100건 | 98,074,335 | 2 | 2.82초 | 654 MiB |
| 임시 파일 | 빈 결과 | 44 | 1 | 18ms | 2 MiB |
| 임시 파일 | 일반 20건 | 31,883 | 1 | 18ms | 2 MiB |
| 임시 파일 | 큰 100건 | 98,074,335 | 1 | 2.57초 | 215 MiB |
| 임시 파일 | 큰 100건 | 98,074,335 | 2 | 2.83초 | 217 MiB |

큰 단일 페이지의 메모리 방식은 수신 1.41초, 검증 0.93초, sink 전달 0.09초였다.
임시 파일 방식은 각각 1.33초, 1.10초, 0.12초였다. 모든 샘플에서 원문 fingerprint가 일치했다.
임시 파일의 최대 저장량은 관측한 두 요청에서 합계 약 187 MiB다. 실제 Spring write, 브라우저 네트워크,
다중 인스턴스, TLS 지연과 staging volume 장애는 각각 후속 시험에서 계측한다.

## 운영 예산 판정

- 목록은 별도의 바이트·동시성·deadline을 갖는 중계 경로가 필요하다. 현재 Core transport는 논리 결과가 끝나면
  슬롯을 반환한다. 큰 목록은 수신부터 실제 응답 write 또는 취소·정리까지 슬롯과 payload 소유권을 유지해야 한다.
- Core 후보 방향은 전체 페이지 tree를 피하고, 항목별 검증을 통과한 바이트를 원문 중계하는 것이다. 시험한 두 방식 중
  임시 파일이 큰 페이지 두 건에서 heap 사용량을 줄였다. 운영 적용 전에는 보호된 임시 영역,
  `페이지 cap × 활성 슬롯`에 대응하는 총량과 파일 정리, 저장 실패·취소·종료의 동작을 검증한다.
- Go와 Core의 최종 cap은 128 MiB 실험값으로 확정할 수 없다. 같은 100건 fixture에서 quality issue의
  ASCII 필드 80자를 동일 길이의 `&`로 바꾸면 Go의 JSON HTML 이스케이프가 각 문자를 6 bytes로 기록한다.
  전용 test overlay로 실제 Go GET을 다시 실행했다. 384 MiB 시험 cap에서 298,074,335 bytes(약 284 MiB)를 200으로
  받았으며, 같은 데이터에 128 MiB cap을 적용하자 503이 반환됐다. 저장 원본의 크기는 동일했다.
  JSON 직렬화에 의한 크기 확대를 제어하고 최대 DTO의 byte·token 경계를 검증한 뒤 상한을 결정한다.
- timeout과 동시성은 실제 Core→Go 전체 경로, Go 저장 조회·검증, Core decoder와 downstream write를 계측한 뒤 함께 정한다.
  최대 DTO와 현재 `size=100`을 운영 예산에서 충족할 수 없다면 Context에서 공개 계약을 재검토한다.

## 로컬 재실행

Go fixture의 빈 페이지, 일반 페이지, 큰 페이지 응답 원문을 각각 `empty.json`, `ordinary.json`, `large.json`으로
저장한 디렉터리를 `TRADING_REVIEW_IMPORT_LIST_SAMPLES`에 지정하고 다음을 실행한다. 비교 시 테스트 JVM heap 1 GiB를 사용한다.

```sh
./gradlew :tradingreview:adapter:reviewapi:test --tests '*ImportSessionListRelaySizingTest'
```

기본 테스트는 소형의 ACCEPTED Session fixture로 두 TLS 수신 방식을 모두 검증한다.
측정 fixture를 포함한 reviewapi adapter 테스트 46개와 Context 계약 동기화 검사를 통과했다.
