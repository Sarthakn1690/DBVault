# DBVault Implementation Progress

## Current Status

- **Completed:** Phase 1 (Architecture), Phase 2 (Project Foundation), Phase 3 (Database Backup Engine), Phase 4 (Backup Processing, H2 Persistence & Metadata CLI)
- **Active Milestone:** Phase 4 verified; ready for Phase 5 (Storage Providers: Local & AWS S3)

## Milestone Checklist

### Phase 1 — Architecture (Done)
- [x] Requirements analysis from `DBVault_REQUIREMENTS.md`
- [x] Workspace and toolchain inspection
- [x] Architecture proposal approved with 5 modifications:
  - H2 single metadata persistence + JSON only for manifests/export
  - Quartz JDBC JobStore for persistent scheduling
  - Hardened `SafeProcessRunner` (credentials, concurrent draining, timeouts, process cleanup)
  - Independent backup and restore orchestration
  - Engine-specific database adapter capabilities

### Phase 2 — Foundation (Done)
- [x] Git repository initialization & `.gitignore`
- [x] `pom.xml` configured for Java 21, Picocli, Jackson YAML/JSON, SLF4J + Logback, JUnit 5, Mockito, AssertJ, `maven-shade-plugin`
- [x] `logback.xml` and `logback-test.xml`
- [x] Core domain records & enums (`com.dbvault.core.domain`)
- [x] Typed exception hierarchy (`com.dbvault.core.exception`)
- [x] Core SPI contracts (`DatabaseAdapter`, `StorageProvider`, `CompressionService`, `ChecksumService`, `MetadataRepository`, `ExecutionHistoryRepository`, `BackupOrchestrator`, `RestoreOrchestrator`, `ProcessRunner` / `ProcessSpec`)
- [x] YAML loader, `${VAR}` interpolator, `ConfigValidator`, and `config/dbvault.example.yaml`
- [x] Picocli CLI skeleton (`DbVaultApplication`, `DbVaultCommand`, `ConfigCommand` + subcommand placeholders)
- [x] Unit tests for env interpolation, YAML config loading, validation, domain redaction/invariants, and CLI execution
- [x] Documentation (`README.md`, `docs/ARCHITECTURE.md`, `docs/DEVELOPMENT.md`, `docs/PROGRESS.md`)

### Phase 3 — Database Backup Engine (Done)
- [x] Implement hardened `SafeProcessRunner` and cross-platform process tests
- [x] Implement `MySqlAdapter` (`mysqldump`, `ToolLocator`, unit tests, and Testcontainers `MySqlAdapterIT`)
- [x] Implement `PostgresAdapter` (`pg_dump` custom/plain SQL, unit tests, and Testcontainers `PostgresAdapterIT`)
- [x] Implement `MongoDbAdapter` (`mongodump --archive`, unit tests, and Testcontainers `MongoDbAdapterIT`)
- [x] Implement `DatabaseAdapterRegistry`
- [x] Implement `GzipCompressionService`, `Sha256ChecksumService`, and `DefaultBackupOrchestrator` with unit tests verifying compressed artifacts, SHA-256 checksums, rollback on failure, and overlap prevention

### Phase 4 — Backup Processing, H2 Persistence & Metadata CLI (Done)
- [x] Embedded H2 schema (`V1__init.sql`), `H2DataSourceFactory`, and idempotent `SchemaMigrator`
- [x] `H2MetadataRepository` and `H2ExecutionHistoryRepository`
- [x] `BackupManifestJsonSerializer` for portable `.meta.json` manifests and `--json` export
- [x] `VerificationService` and `RetentionService` with H2 integration & unit tests
- [x] Wired `list`, `inspect`, and `verify` CLI commands (`CliRuntimeSupport`)
- [x] Hardened `DefaultBackupOrchestrator` post-store SHA-256 verification and rollback isolation

### Next: Phase 5 — Storage Providers
- [ ] Implement `LocalStorageProvider` (atomic write, manifest sidecar, delete/exists)
- [ ] Implement `S3StorageProvider` using AWS SDK v2 (streaming upload/download, manifest sidecar, custom endpoint support)
- [ ] Wire `StorageProviderRegistry` into CLI (`backup`, `verify`, retention) and add LocalStack Testcontainers tests
