-- Deleting a member or a review unit makes its FK look for allocations that still name the row.
-- The primary key only narrows that to the Revision, so every deleted row read all allocations of its Revision.
CREATE INDEX trading_ledger_allocations_record_idx
    ON trading_ledger_allocations(revision_id, record_id);
CREATE INDEX trading_ledger_allocations_unit_idx
    ON trading_ledger_allocations(revision_id, review_unit_id);
