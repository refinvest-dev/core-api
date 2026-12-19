-- Deleting a trading_records row makes its FK look for members that still name the row.
-- The primary key starts with revision_id, so without this index every deleted row reads the whole table.
CREATE INDEX trading_ledger_revision_records_record_row_idx
    ON trading_ledger_revision_records(trading_book_id, record_id, source_evidence_snapshot_id);
