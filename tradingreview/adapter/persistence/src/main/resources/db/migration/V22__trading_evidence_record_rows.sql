-- ADR-101: a Book stores one canonical record row per source evidence, and a Revision member names that row.
-- Publishers hold this lock in shared mode, so a publication that already started commits before the change.
SELECT pg_advisory_xact_lock(hashtext(current_schema()), 28028);

ALTER TABLE trading_ledger_revision_records
    ADD COLUMN source_evidence_snapshot_id TEXT,
    DROP CONSTRAINT trading_ledger_revision_records_trading_book_id_record_id_fkey;

-- Until now a record ID had a single row in its Book, so every member has exactly one evidence to take.
-- The table stays locked until commit, so no other session can update it while the trigger is off.
ALTER TABLE trading_ledger_revision_records DISABLE TRIGGER trading_ledger_revision_records_no_update;
UPDATE trading_ledger_revision_records m SET source_evidence_snapshot_id=r.source_evidence_snapshot_id
    FROM trading_records r WHERE r.trading_book_id=m.trading_book_id AND r.record_id=m.record_id;
ALTER TABLE trading_ledger_revision_records ENABLE TRIGGER trading_ledger_revision_records_no_update;

ALTER TABLE trading_records
    DROP CONSTRAINT trading_records_pkey,
    ADD PRIMARY KEY (trading_book_id, record_id, source_evidence_snapshot_id);
ALTER TABLE trading_ledger_revision_records
    ALTER COLUMN source_evidence_snapshot_id SET NOT NULL,
    ADD CONSTRAINT trading_ledger_revision_records_record_row_fk
        FOREIGN KEY (trading_book_id, record_id, source_evidence_snapshot_id)
        REFERENCES trading_records(trading_book_id, record_id, source_evidence_snapshot_id);
