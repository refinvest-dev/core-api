-- Existing authority schema only. Fresh installs already declare the column.
ALTER TABLE auth_authority_callers ADD COLUMN book_delete_allowed BOOLEAN NOT NULL DEFAULT FALSE;
