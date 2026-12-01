-- Review-only installation for an existing Member authority schema.
-- The GET-specific permission is disabled until the Core caller is explicitly granted access.
ALTER TABLE auth_authority_callers ADD COLUMN import_session_get_allowed BOOLEAN NOT NULL DEFAULT FALSE;
