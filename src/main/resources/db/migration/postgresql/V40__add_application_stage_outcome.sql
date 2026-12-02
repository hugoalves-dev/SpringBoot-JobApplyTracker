ALTER TABLE job_applications
    ADD COLUMN stage VARCHAR(32) NULL,
    ADD COLUMN outcome VARCHAR(32) NULL,
    ADD COLUMN waiting_on VARCHAR(16) NULL,
    ADD COLUMN legacy_status VARCHAR(100) NULL;

CREATE INDEX idx_app_stage ON job_applications (stage);
CREATE INDEX idx_app_outcome ON job_applications (outcome);
