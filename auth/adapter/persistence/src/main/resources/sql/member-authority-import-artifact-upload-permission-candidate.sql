-- Auth-owned upgrade for the prepared authority schema. Existing callers default to deny.
ALTER TABLE auth_authority_callers ADD COLUMN import_artifact_upload_allowed BOOLEAN NOT NULL DEFAULT FALSE;
