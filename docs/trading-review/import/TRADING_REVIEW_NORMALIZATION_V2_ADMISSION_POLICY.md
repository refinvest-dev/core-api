# 정규화 결과 V2 신규 접수 정책

**상태**: 채택(2026-12-22, ADR-104). 사용자가 검토한 권장안 세 가지를 명시 채택했다. **채택은 V2를 켠 것이 아니다.**
이 문서는 설정 값을 바꾸지 않으며, 아래 [켜기 조건](#켜기-조건)의 확인 상태는 구현 저장소의 문서에서 본다.

## 배경

[Versioning](../TRADING_VERSIONING.md#normalization-결과-버전-선택과-배포-전환)은 V2 선택을 명시적으로 활성화하도록
허용했지만 초기 신규 접수 정책을 V1/V1로 고정했고,
[ImportSession 검증 접수 정책](TRADING_REVIEW_IMPORT_VALIDATE_POLICY.md)(ADR-099)이 그 값을 따랐다. 분석 입력은 V2
Revision의 보충 입력이 있어야 하며, 보충 입력이 없는 V1 Revision의 분석 접수는 `ANALYTICS_INPUT_UNAVAILABLE`이다.
활성화 조건과 선택 기록을 정하지 않으면 V1 Revision이 계속 늘어난다.

## 결정

1. 신규 접수의 결과 쌍은 접수 서비스의 명시 설정으로 V1/V1 또는 V2/V2 중 하나를 고른다. 기본값은 없다.
   켜기 조건을 확인하기 전의 값은 V1/V1이다.
2. 접수 때 Run에 고정한 쌍이 그 logical request의 선택 기록이다. Versioning의 "저장된 명시적 정책/요청"이 이 쌍이며,
   선택 정책의 버전을 따로 저장하지 않는다.
3. 설정을 바꿔도 기존 Run, 재전송, attempt 재시도, 원 요청 replay의 쌍은 바뀌지 않는다.
4. V1/V1로 되돌리면 이후의 신규 접수만 V1/V1이다. 발행한 V2 Revision과 진행 중인 V2 Run은 그대로 처리한다.
5. 기존 V1 Revision은 자동 변환하지 않는다. 분석하려면 기존 규칙대로 새 V2 Revision을 완성한다. 사용자에게는 원본 파일을 다시 올리도록
   안내한다([ADR-102 보충](../analysis/TRADING_REVIEW_ANALYSIS_ADMISSION_POLICY.md#선행-조건-정규화-결과-v2)).
6. 보충 입력은 Revision 안에서 유일한 `reviewUnitId` 저장 key를 갖는다. `allocationId`의 1:1 대응은 DB 제약 또는,
   발행 전에 저장할 행 전체를 검증하고 검증한 행을 원자 발행하며 이후 UPDATE를 금지하는 방식으로 강제한다.

결과 wire, hash 규격, 오류 code, 고정 vector, `inputSetHash`, Compute OpenAPI는 바꾸지 않는다.

## 켜기 조건

모두 확인한 뒤 신규 접수 설정을 V2/V2로 바꾼다.

1. 접수한 V2 Run을 처리하는 모든 정규화 Worker가 V2를 지원한다.
2. 같은 DB의 이전 Core 정규화 scheduler가 꺼져 있다.
3. 연결된 Compute가 V2를 생성한다.
4. 보충 저장 schema와 서비스 역할 권한이 적용됐다.
5. V2 발행 gate(section hash, 1:1 대응, 근거 참조)와 서비스 E2E를 통과했다.
6. 지원 최대 규모를 측정했고, V1에서 처리하던 ReviewUnit 규모를 V2에서 거절하지 않는다.

Context는 크기 한도의 수치를 정하지 않는다. 6은 구현이 지킬 조건이다. 채택 시점의
[Go 측정 기록](https://github.com/refinvest-dev/trading-review-api/blob/main/engineering/NORMALIZATION_RESULT_SIZE_VERIFICATION.md)에서
ReviewUnit 하나의 allocation 상한은 V1 9,844건, V2 6,512건이었으므로 이 조건은 아직 충족하지 않는다.

## 검토한 대안

- 선택 정책의 버전을 Run에 따로 저장: Run의 쌍과 같은 정보를 두 번 두고 저장 schema를 바꿔야 한다.
- `allocationId` 1:1을 DB 제약으로만 인정: 현재 보충 저장은 ReviewUnit당 한 행이라 Core migration이 먼저 필요하다.
- V2에서 줄어든 ReviewUnit 상한을 지원 범위로 수용: V1에서 처리되던 자료가 V2 전환 뒤 일시 장애 code로 실패한다.

## 후속

구현 저장소의 설계 문서 갱신, 조건 6을 위한 구현과 재측정, 운영에서의 조건 확인, 설정 변경은 후속이다.
