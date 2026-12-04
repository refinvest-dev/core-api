-- Auth owns the function. Install with a trusted search_path resolving auth_member_access
-- at definition time. Grant EXECUTE only to the selected Go runtime role.
CREATE FUNCTION lock_trading_import_upload_member(target_member_id bigint, approved_revision bigint)
RETURNS boolean
LANGUAGE SQL VOLATILE SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
RETURN (
    SELECT CASE
        WHEN NOT access.allowed THEN FALSE
        WHEN access.revision = approved_revision THEN TRUE
        ELSE NULL
    END
    FROM auth_member_access AS access
    WHERE access.member_id = target_member_id
      AND target_member_id > 0
      AND approved_revision > 0
      AND NOT pg_is_in_recovery()
    FOR SHARE OF access
);

REVOKE ALL ON FUNCTION lock_trading_import_upload_member(bigint, bigint) FROM PUBLIC;
