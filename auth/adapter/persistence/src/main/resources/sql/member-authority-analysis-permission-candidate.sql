-- Explicit preparation for an existing authority schema. Existing callers default to deny.
-- One independent column per analysis operation: granting one never grants another.
ALTER TABLE auth_authority_callers
    ADD COLUMN analysis_admit_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN analysis_run_read_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN analysis_runs_list_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN analysis_review_read_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN analysis_metric_read_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN analysis_metric_pairs_list_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN analysis_review_units_list_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN analysis_review_unit_read_allowed BOOLEAN NOT NULL DEFAULT FALSE;
