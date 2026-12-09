CREATE TABLE IF NOT EXISTS backups (
    backup_id VARCHAR(64) PRIMARY KEY,
    target_name VARCHAR(255) NOT NULL,
    database_type VARCHAR(32) NOT NULL,
    database_name VARCHAR(255) NOT NULL,
    format VARCHAR(32) NOT NULL,
    compressed BOOLEAN NOT NULL,
    raw_size_bytes BIGINT NOT NULL,
    stored_size_bytes BIGINT NOT NULL,
    sha256_checksum VARCHAR(64) NOT NULL,
    storage_type VARCHAR(32) NOT NULL,
    storage_bucket_or_root VARCHAR(1024) NOT NULL,
    storage_object_key VARCHAR(1024) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE,
    engine_metadata_json CLOB
);

CREATE INDEX IF NOT EXISTS idx_backups_target_created
    ON backups (target_name, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_backups_status
    ON backups (status);

CREATE TABLE IF NOT EXISTS execution_history (
    execution_id VARCHAR(64) PRIMARY KEY,
    execution_type VARCHAR(32) NOT NULL,
    target_name VARCHAR(255) NOT NULL,
    backup_id VARCHAR(64),
    status VARCHAR(32) NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE,
    message VARCHAR(1024),
    error_details CLOB
);

CREATE INDEX IF NOT EXISTS idx_exec_history_target_started
    ON execution_history (target_name, started_at DESC);

CREATE INDEX IF NOT EXISTS idx_exec_history_started
    ON execution_history (started_at DESC);
