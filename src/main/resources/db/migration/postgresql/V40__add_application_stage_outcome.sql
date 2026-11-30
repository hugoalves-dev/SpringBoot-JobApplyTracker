ALTER TABLE job_applications
    ADD COLUMN stage VARCHAR(32) NULL,
    ADD COLUMN outcome VARCHAR(32) NULL,
    ADD COLUMN waiting_on VARCHAR(16) NULL,
    ADD COLUMN legacy_status VARCHAR(100) NULL,
    ADD COLUMN status_migration VARCHAR(16) NULL;

CREATE INDEX idx_app_status_migration ON job_applications (status_migration);
