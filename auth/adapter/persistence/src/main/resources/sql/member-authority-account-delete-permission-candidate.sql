-- Explicit preparation for an existing authority schema.
ALTER TABLE auth_authority_callers ADD COLUMN account_delete_allowed BOOLEAN NOT NULL DEFAULT FALSE;
