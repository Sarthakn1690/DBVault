# DBVault

DBVault is a production-oriented Java 21 CLI utility for backing up, verifying, scheduling, and restoring MySQL, PostgreSQL, and MongoDB databases.

## Features (Planned & Implemented)

- **Configuration & Validation (Implemented in Phase 2):** YAML configuration with `${ENV_VAR}` interpolation, semantic validation (`dbvault config validate`), and structured SLF4J/Logback logging.
- **Database Backup Engine (Implemented in Phase 3):** Hardened `SafeProcessRunner`, native backup adapters for MySQL (`mysqldump`), PostgreSQL (`pg_dump` custom & plain SQL), and MongoDB (`mongodump --archive`), plus `DefaultBackupOrchestrator` integrating streaming GZIP compression and SHA-256 hashing.
- **Persistence, Verification & Retention (Implemented in Phase 4):** Embedded H2 schema migrations (`SchemaMigrator`), `H2MetadataRepository`, `H2ExecutionHistoryRepository`, portable JSON manifest/export serialization (`BackupManifestJsonSerializer`), `VerificationService`, `RetentionService`, and `list`/`inspect`/`verify` CLI commands.
- **Storage Providers (Implemented in Phase 5):** `LocalStorageProvider` (path-traversal protection and atomic temp-file publishing) and `S3StorageProvider` (AWS SDK v2 with default/static credential chain, streaming multipart uploads, and abort cleanup), wired into `backup`, `list`, `inspect`, and `verify` CLI commands.
- **Recovery & Automation (Implemented in Phase 6):** Independent `DefaultRestoreOrchestrator` (mandatory pre-restore SHA-256 verification and `--force` overwrite guard), native restore adapters (`mysql`, `pg_restore`/`psql`, `mongorestore`), and persistent Quartz JDBC JobStore scheduling on H2 (`schedule sync/list/pause/resume/delete/start`) with retries and overlap prevention.

## Quick Start

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
mvn clean package
& 'C:\Program Files\Java\jdk-21.0.10\bin\java.exe' -jar target\dbvault.jar --help
& 'C:\Program Files\Java\jdk-21.0.10\bin\java.exe' -jar target\dbvault.jar -c config\dbvault.example.yaml config validate
```

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Development Guide](docs/DEVELOPMENT.md)
- [Progress Tracker](docs/PROGRESS.md)
- [Requirements Specification](DBVault_REQUIREMENTS.md)
