-- Explicit preparation for an existing authority schema. Existing callers default to deny.
ALTER TABLE auth_authority_callers ADD COLUMN import_retry_allowed BOOLEAN NOT NULL DEFAULT FALSE;
