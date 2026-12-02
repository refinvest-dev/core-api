-- Review-only installation for an existing Member authority schema.
ALTER TABLE auth_authority_callers ADD COLUMN import_session_list_allowed BOOLEAN NOT NULL DEFAULT FALSE;
