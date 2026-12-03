-- Ghosting over a closing status without an application date was left unconverted by mistake.
-- Clearing the marker makes the startup backfill attempt these rows again; rows that still
-- cannot be converted get their legacy value back. Converted rows are untouched.
UPDATE job_applications
SET legacy_status = NULL
WHERE stage IS NULL
  AND legacy_status IS NOT NULL;
