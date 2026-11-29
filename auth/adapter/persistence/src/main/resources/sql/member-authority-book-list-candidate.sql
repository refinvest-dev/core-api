-- Existing authority schemas only; explicit operator-controlled candidate, never startup/Flyway DDL.
-- Fresh schemas use member-authority-candidate.sql, which already declares this column.
-- Preserve existing caller revision/global state; do not grant the new operation or backfill permission.
ALTER TABLE auth_authority_callers ADD COLUMN book_list_allowed BOOLEAN NOT NULL DEFAULT FALSE;
