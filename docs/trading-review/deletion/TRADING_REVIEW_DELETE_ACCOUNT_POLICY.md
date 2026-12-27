# Account 삭제의 접수와 하위 Book 정리 정책

[ADR-096](../../DECISIONS.md#adr-096--account-deletion-admission-and-book-coverage)의 적용 범위는
Go가 소유하는 `DeleteTradingAccount`와 해당 Account 아래 기존 Book 삭제의 정리 권한이다.
[데이터 수명주기](../TRADING_DATA_LIFECYCLE.md#6-사용자-삭제-의미)의 Account subtree 범위와
[기존 공개 API](../TRADING_REVIEW_API.md)의 Account DELETE·삭제 상태 GET을 사용한다.

## 접수와 차단

검증된 owner는 `ACTIVE` 또는 `ARCHIVED` Account에 삭제를 요청할 수 있다. 기존
`deleteTradingAccount` namespace·fingerprint 및 원 요청의 ID·count를 보존한다. 같은 키와 같은
Account의 원 요청은 Account 행을 정리한 뒤에도 현재 허용된 상태로 반환한다. 새 키로 이미 차단된
소유 Account를 요청하면 기존 삭제 가시성 규칙을 적용한다. Owner 정보와 상위 관계는 서버의 저장 근거로 확인한다.

* 접수는 Account의 접근 차단, 새 Account 삭제 generation·tombstone, 원 DeletionRequest·멱등 매핑,
  요청 시점 count·하위 관계·복구 가능한 정리 범위, 해당 모듈의 정리 의도를 같은 실제 Tx에 확정한다.
  commit 이후 Account의 정상 접근과 하위 Book의 새 접수·발행·grant 발급을 막는다.
* count는 같은 Tx에서 확인한 일곱 논리 리소스의 요청 시점 membership을 센다. 삭제 중이라도 논리 행이
  남은 Book은 한 번 세고, 정리된 Book의 과거 count를 더하지 않는다. Session이 없는 Book도 포함한다.
  이미 행이 사라진 Book의 잔여 정리 의무는 count와 별도로 보존한다.
* owner와 현재 scope를 확인하고도 과거 정리 범위 일부를 복원할 수 없으면, 그 불확실성을 복구 대상으로
  기록한 뒤 접근을 차단할 수 있다. 현재 inventory와 필수 저장의 정합성을 확인할 수 없거나 저장이 실패하면
  접수 전체를 rollback한다. 영속 관계가 불명확한 대상을 임의의 Account에 편입해 삭제할 권한은 없다.

## Account와 Book 요청의 겹침

| 같은 Account 아래의 Book | Account 요청의 처리 |
|---|---|
| 독립 Book 삭제가 접수된 적 없는 Book | 원 Account 요청의 내부 정리 항목으로 묶는다. 사용자 Book DELETE 요청·공개 키를 새로 발급하지 않는다. |
| Book 삭제 요청이 진행 중 | 기존 Book 요청과 남은 범위를 연결한다. Book Worker는 자기 원 요청·generation·계획·현재 lease로 계속 진행한다. |
| Book 행은 제거됐고 외부 정리 또는 증거 확인이 남음 | 보존된 owner·Account·Book·요청 관계로 의존성을 유지한다. Session 작업 행이 없어도 관계를 확인할 수 있어야 한다. |
| 독립 Book 삭제가 이미 `COMPLETED` | 같은 대상 incarnation·generation에 필요한 범위의 부재 증거와 재생성 차단이 확인되는 경우에만 Account의 의무를 충족한 것으로 본다. |
| 독립 Book 삭제가 `FAILED` | 원 `FAILED`를 보존하고 기존 운영 remediation의 정확한 원본 관계·scope/generation·부재 증거를 확인한다. Terminal 요청을 자동으로 재개하지 않는다. |

Account 접수가 먼저 commit되면 해당 Account 아래 새 독립 Book 삭제를 접수하지 않는다.
Book 접수가 먼저 commit되면 Account 접수에 기존 요청의 정리 의존성을 반영한다.
동시 진행의 순서는 Account 범위를 공유하는 지속 가능한 제어 권위로 정한다.
서로 다른 scope의 generation 숫자는 비교하거나 덮어쓰지 않는다.
Raw-only와 Session 삭제의 부분 증거는 각 책임 범위에만 사용한다.

Book의 기존 정리가 참조하는 권위는 원 owner·Account·Book 관계와 원 요청의 범위·generation·현재
lease/version이다. 검증된 Book 정리는 상위 Account의 차단이나 terminal 실패 이후에도 각자의 계약에 따라
계속할 수 있다. Account는 Book 부재에 의존하되 Book은 Account의 정상 접근이나 종료를 기다리지 않는다.
Account 요청 자체에 속한 작업이 terminal 실패에 도달하면 운영 remediation으로 재개한다.
다른 요청의 lease로 Book 결과를 저장하거나 요청 간 checkpoint를 복사할 수 없다.

## Account 완료와 기한

모든 Book 정리 범위와 Account 행 아래의 live 데이터가 제거됐고, 실제 DB·Object·키 접근·Compute runtime·
파생 결과·임시 사본 부재를 검증한 경우에만 Account의 `PURGING_PRIMARY`에서 Account 행을 제거한다.
같은 Tx에서 행의 부재와 `PRIMARY_DATA`를 확정한다. 요청과 tombstone은 남겨 두고 현재 제어 권한으로 재개할 수 있게 한다.
`PURGING_OBJECTS`의 최종 Tx에서 Account 행 부재와 전체 체크리스트를 다시 확인해 `COMPLETED`와
lease 반환을 저장한다. 정리 대상에는 Session이 없는 Book과 이미 Root가 제거된 하위 요청의 잔여 범위도 포함된다.
Analysis·재처리 Run이 있는 Book의 부재 증거가 미확인이라면 Account 완료도 보류한다.

의존성이 남은 정상 대기는 자체 실행 실패 횟수를 소모하지 않는다. Account와 Book의 원 SLA·요청 시각·
재시도 횟수는 독립적이다. 원 기한 또는 실패 예산이 끝나면 해당 요청만 `FAILED`로 닫으며 차단과 잔여
계획을 유지한다. 백업 예정일은 live 완료와 함께 기록하고, 물리 만료와 복원 절차는
[기존 SLA](../TRADING_DATA_LIFECYCLE.md#8-삭제-sla와-backuprestore)를 따른다.

## 수용과 후속 범위

기존 [TR-ACC-DELETE-007](../TRADING_REVIEW_ACCEPTANCE.md#tr-acc-delete-007--delete-tradingaccount)을
다음 경우로 검증한다.

* Account 접수와 Book DELETE 또는 하위 쓰기가 두 커밋 순서로 경합해도 차단과 count가 일치한다.
* Book이 아직 남은 경우, Session이 없는 경우, Book 행 제거 후 외부 정리가 남은 경우를 모두 포착한다.
* 만료 lease·다른 요청·다른 owner의 증거로는 완료할 수 없다. 독립 Book 실패의 검증된 remediation만
  해당 범위를 충족하고 원 실패 이력은 보존한다.
* 미확인 Analysis·재처리·공유 자원 또는 불명 legacy 관계가 있으면 성공을 보류한다.
* Account 행과 `PRIMARY_DATA`를 처리한 뒤 중단돼도 보존된 요청으로 재개하며, 전체 증거가 있는 경우에만 완료한다.
* 모든 실제 부재가 확인되면 Account가 완료되고 다른 Account와 Member는 유지된다.

공유 잠금의 물리 구현, 기존 관계의 인계·격리와 운영 전환은 후속 검증 범위다.
[내부 위임·wire 후보](drafts/TRADING_REVIEW_DELETE_ACCOUNT_WIRE_DRAFT.md)는 전용 scope, Member 잠금과 격리 수용 범위를 정의한다.
