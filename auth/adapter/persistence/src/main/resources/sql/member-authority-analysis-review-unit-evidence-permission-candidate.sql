-- Explicit preparation for an existing authority schema. Existing callers default to deny.
ALTER TABLE auth_authority_callers ADD COLUMN analysis_review_unit_evidence_read_allowed BOOLEAN NOT NULL DEFAULT FALSE;
