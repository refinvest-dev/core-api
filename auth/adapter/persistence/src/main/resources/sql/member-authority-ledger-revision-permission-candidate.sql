-- Explicit preparation for an existing authority schema. Existing callers default to deny.
-- One independent column per LedgerRevision read: granting one never grants the other.
ALTER TABLE auth_authority_callers
    ADD COLUMN ledger_revision_read_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN ledger_revisions_list_allowed BOOLEAN NOT NULL DEFAULT FALSE;
