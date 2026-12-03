-- One-off data repair approved by the maintainer (issue #108 follow-up, 2026-12-03).
--
-- Before the stage cutover, applications created without a status were stored as drafts and the API
-- cleared their application date; the old nightly job then turned them into "Rejected" and later into
-- "Ghosting". They were real applications, registered on the day they were sent, so the creation day
-- is used as the application date and they become open applications waiting on the company.
--
-- Only rows with that exact shape are touched: no application date, no outcome chosen since the
-- cutover, and either "Rejected" with no previous status or "Ghosting" over "Rejected".
-- Missed deadlines (Tarde demais) and other legacy rows are left alone. updated_at is not changed.
-- The previous values are kept in application_date_repair_backup_20261203 for audit and rollback.

CREATE TABLE IF NOT EXISTS application_date_repair_backup_20261203 AS
SELECT id, status, previous_status, stage, outcome, waiting_on, legacy_status, application_date,
       to_send_later, created_at, updated_at, NOW() AS backed_up_at
FROM job_applications
WHERE FALSE;

CREATE TEMPORARY TABLE application_date_repair_targets ON COMMIT DROP AS
SELECT id
FROM job_applications
WHERE application_date IS NULL
  AND outcome IS NULL
  AND (stage IS NULL OR stage = 'DRAFT')
  AND (
        (LOWER(TRIM(status)) IN ('rejected', 'rejeitado') AND previous_status IS NULL)
     OR (LOWER(TRIM(status)) = 'ghosting' AND LOWER(TRIM(previous_status)) IN ('rejected', 'rejeitado'))
  );

INSERT INTO application_date_repair_backup_20261203
SELECT j.id, j.status, j.previous_status, j.stage, j.outcome, j.waiting_on, j.legacy_status, j.application_date,
       j.to_send_later, j.created_at, j.updated_at, NOW()
FROM job_applications j
JOIN application_date_repair_targets t ON t.id = j.id
WHERE NOT EXISTS (SELECT 1 FROM application_date_repair_backup_20261203 b WHERE b.id = j.id);

UPDATE job_applications j
SET application_date = j.created_at::date,
    stage = 'APPLIED',
    outcome = NULL,
    waiting_on = 'COMPANY',
    to_send_later = FALSE,
    legacy_status = j.status
FROM application_date_repair_targets t
WHERE t.id = j.id;
