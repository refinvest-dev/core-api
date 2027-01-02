# Trading Evidence Record Rows Rollout

ADR-101의 record 저장 key를 Core V22와 Core·Go 코드에 적용하는 전환 절차다. 정본은 Context의
[ADR-101](../docs/DECISIONS.md#adr-101--canonical-record-rows-per-source-evidence)과
[저장 규칙](../docs/trading-review/TRADING_REVIEW_PERSISTENCE.md)이다. 공개·내부 wire, OpenAPI, hash 규격과 Compute는 바뀌지 않는다.

## Behavior

- `trading_records`의 PK는 `(trading_book_id, record_id, source_evidence_snapshot_id)`다. 같은 Book의 두 Session에 같은
  거래가 있으면 `record_id`는 같고 행은 Session마다 하나씩이다.
- `trading_ledger_revision_records`는 `source_evidence_snapshot_id`로 자기 행을 가리킨다. `(revision_id, record_id)` PK는 그대로다.
- 같은 key에 다른 content가 오면 계속 `RESULT_ITEM_CONFLICT`다.
- Analytics 입력 Reader와 Session 삭제도 evidence ID를 함께 비교한다.

## Migration

V22는 Flyway의 한 transaction에서 실행된다.

1. 전환 잠금(`pg_advisory_xact_lock(hashtext(current_schema()), 28028)`)을 배타로 얻는다. 이미 시작한 발행은 먼저 commit한다.
2. membership에 열을 추가하고, UPDATE를 거절하는 trigger를 끈 뒤 연결된 `trading_records`의 값으로 채우고 다시 켠다.
   표가 commit까지 잠겨 있어 다른 연결은 trigger가 꺼진 상태에서 쓸 수 없다. 실패하면 trigger 상태까지 함께 rollback된다.
3. `trading_records`의 PK를 바꾸고 membership 열에 NOT NULL과 새 FK를 적용한다.

지금까지는 Book 안의 `record_id`마다 행이 하나였으므로 채울 값은 항상 하나로 정해진다. 연결할 행이 없으면 NOT NULL에서
멈춘다. membership 전체를 다시 쓰고 index와 FK를 만드는 동안 두 표의 조회와 발행이 기다린다. 운영 크기의 소요 시간은
측정하지 않았으므로 복사본에서 먼저 잰다. Flyway 실행 role은 두 표의 owner여야 한다.

## Compatibility

| 조합 | 결과 |
|---|---|
| 옛 Core·Go Writer + V22 | 새 NOT NULL 열을 채우지 못해 발행 transaction이 rollback된다. `TEMPORARY_DEPENDENCY_FAILURE`로 재시도하다 예산을 다 쓰면 Session이 `PROCESSING_FAILED`가 된다 |
| 옛 Analytics Reader + V22 | 겹치는 Session이 발행되기 전에는 같다. 발행된 뒤에는 `record_id`만으로 join해 record를 중복 조회한다 |
| 옛 Session 삭제 + V22 | 겹치는 Session이 발행되기 전에는 같다. 발행된 뒤에는 record 행이 남아 evidence FK 오류로 삭제가 실패한다 |
| 새 Core·Go + V21 | 열이 없어 발행·조회·삭제가 실패한다. 새 Core는 기동할 때 V22를 먼저 적용하지만 Go Worker는 migration을 실행하지 않는다 |

따라서 발행을 멈춘 상태에서 V22를 적용하고 모든 Writer와 Reader를 바꾼 뒤에만 발행을 재개한다.

## Deployment

1. Context ADR-101과 Core·Go 변경의 commit을 확정한다. 두 변경을 한 배포 묶음으로 다루고 한쪽만 배포하지 않는다.
2. [Normalization joint cutover](../operations/NORMALIZATION_CUTOVER.md)의 절차로 `PAUSE`를 commit한다. 접수와 새 발행이 멈추고,
   성공한 결과는 `RESULT_READY`로 남아 재시도 예산을 쓰지 않는다. 원본 보존 기한은 계속 흐르므로 오래 멈추지 않는다.
   PAUSE를 확인하지 않는 옛 process가 있으면 먼저 종료한다.
3. 새 Core 한 대를 기동해 V22를 적용한다. `flyway_schema_history`의 V22 성공, 아래 첫 조회의 0건과 두 번째 조회의 `O`를 확인한다.

   ```sql
   SELECT count(*) FROM trading_ledger_revision_records m
     LEFT JOIN trading_records r ON r.trading_book_id=m.trading_book_id AND r.record_id=m.record_id
       AND r.source_evidence_snapshot_id=m.source_evidence_snapshot_id
     WHERE r.record_id IS NULL;
   SELECT tgenabled FROM pg_trigger WHERE tgrelid='trading_ledger_revision_records'::regclass
     AND tgname='trading_ledger_revision_records_no_update';
   ```

4. 나머지 Core instance를 모두 새 버전으로 바꾼다. 발행, Analytics 입력 조회와 삭제 Worker가 같은 process에 있으므로
   옛 Core가 하나도 남지 않아야 한다.
5. Go `normalization` Worker를 쓰는 환경이면 모두 새 버전으로 바꾼다. 쓰지 않으면 Go 배포는 재개를 막지 않지만,
   V22가 적용된 DB에서 옛 Go Worker를 켜서는 안 된다.
6. 배포 인벤토리로 옛 Core·Go process가 0인지 확인한 뒤 `VERIFY`와 `RESUME`을 실행한다.

Go의 Book·Account 삭제 Worker는 Book 전체의 행을 지우고 `record_id`로 join하지 않아 옛 버전도 V22에서 동작한다.

## Member Index (V23)

`trading_records` 행을 지우면 FK가 그 행을 가리키는 member가 남았는지 행마다 확인한다. membership의 PK는 `revision_id`로
시작해 이 조회에 쓸 수 없어, V22까지는 지우는 행마다 membership 전체를 읽었다. V23은 FK와 같은 열 순서의
`trading_ledger_revision_records_record_row_idx`를 추가한다. 행과 제약은 바꾸지 않으며 옛 Core·Go와도 호환된다.

- 일반 `CREATE INDEX`다. 만드는 동안 membership 조회는 계속되지만 발행의 INSERT와 삭제의 DELETE는 기다린다.
  이미 쓰고 있는 transaction이 있으면 그 commit을 기다린 뒤 시작한다. 실패하면 index 없이 rollback된다.
- V22와 함께 배포하면 같은 `PAUSE` 안에서 적용된다. V22가 이미 적용된 큰 DB라면 행 수를 확인하고 복사본에서 시간을 잰 뒤,
  발행과 삭제가 적은 때에 새 Core를 기동한다.
- 격리한 PostgreSQL 17의 합성 member 1,020,000행에서 생성은 3.6~4.7초, index 크기는 146 MB였다. 운영 DB의 값은 아니다.

## Allocation Indexes (V24)

`trading_ledger_revision_records`나 `trading_ledger_review_units` 행을 지우면 FK가 그 행을 가리키는 allocation이 남았는지 행마다
확인한다. `trading_ledger_allocations`의 index는 PK `(revision_id, allocation_id)`뿐이라, V23까지는 지우는 행마다 그 Revision의
allocation 전체를 읽었다. 비용이 두 수의 곱으로 커져 Go 삭제 Worker의 기본 tick 20초를 넘은
[측정](https://github.com/refinvest-dev/trading-review-api/blob/7bba579/engineering/LEDGER_DELETION_SIZE_VERIFICATION.md)이 있다.
V24는 두 FK와 같은 열의 `trading_ledger_allocations_record_idx`와 `trading_ledger_allocations_unit_idx`를 추가한다.
행과 제약은 바꾸지 않으며 옛 Core·Go와도 호환된다.

- **Go 삭제 Worker를 켜기 전에 적용한다.**
- 일반 `CREATE INDEX`이며 잠금과 실패 시 동작은 V23과 같다. 만드는 동안 allocation의 조회는 계속되고 발행과 삭제는 기다린다.
- 운영 표의 크기는 확인하지 않았다. 적용 전에 행 수를 확인하고 복사본에서 시간을 잰 뒤, 발행과 삭제가 적은 때에 새 Core를 기동한다.

격리한 PostgreSQL 17의 합성 allocation 1,000,000행에서 잰 값이다. 운영 DB의 값은 아니다.

| 항목 | V23 | V24 |
|---|---|---|
| 한 Revision의 기록 12,000행 삭제(allocation 12,000행을 먼저 지운 뒤) | 7.4초 | 0.1초 |
| 같은 Revision의 unit 12,000행 삭제 | 7.3초 | 0.2초 |
| allocation 50,000행 INSERT(FK 확인 제외) | 0.5초 | 0.9~1.0초 |

index 생성은 두 개를 합해 3.0~3.1초, 크기는 각각 74 MB(표 206 MB)였다.

## Rollback

- 재개 전에 문제가 생기면 PAUSE를 유지하고 수정한 새 버전으로 다시 배포한다. 옛 binary는 V22에서 발행할 수 없다.
- 겹치는 Session이 하나라도 발행되면 옛 PK로 되돌릴 수 없다. 행·Revision·Flyway 이력을 지워 되돌리지 않는다.

## Verification

| 확인 | 테스트 |
|---|---|
| 실제 Flyway로 V21 데이터에 V22 적용. 두 Book의 같은 `record_id`가 섞이지 않고 다른 원장 행은 그대로이며, trigger·NOT NULL·FK·PK가 동작 | `TradingReviewFlywayMigrationTest` |
| 겹치는 두 번째 Session 발행, Revision별 record·evidence 조회, 같은 key의 다른 content는 `RESULT_ITEM_CONFLICT`, 첫 Session 삭제 뒤 두 번째 Revision 보존 | `PostgresTradingReviewStoreTest` |
| V23 뒤 record 삭제의 FK 확인이 새 index만 쓰고 membership 전체를 읽지 않음. member가 남은 record의 삭제는 계속 거절 | `TradingReviewFlywayMigrationTest` |
| V24 뒤 기록과 unit 삭제의 FK 확인이 각각 새 index만 쓰고 PK나 allocation 전체를 읽지 않음. allocation이 남은 기록과 unit의 삭제는 계속 거절 | `TradingReviewFlywayMigrationTest` |
| 다른 모듈의 행·index·sequence 보존 | `CoreSchemaMigrationTest` |

`ledgerContentHash`를 저장 행으로 다시 계산하는 검사와 수수료만 다른 거래는 Go 발행 테스트가 Compute 출력으로 확인한다.
옛 방식의 발행 SQL이 진행 중일 때 V22를 실행하면 발행 commit을 기다린 뒤 그 행까지 채우는 것은 격리 DB에서 psql 두
연결로 한 번 확인했고 자동 테스트는 없다. 서비스 E2E와 운영 크기의 migration 시간은 확인하지 않았다.
