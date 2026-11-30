-- Existing authority schema only. Fresh installs already declare the column.
-- Apply explicitly before preparing the operation; preserve the caller revision and deny by default.
ALTER TABLE auth_authority_callers ADD COLUMN account_create_allowed BOOLEAN NOT NULL DEFAULT FALSE;
